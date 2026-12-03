package com.leenex.exam.knowledge.validation;

import com.leenex.exam.knowledge.generation.GenerationStore;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a checker's reply into a status by fixed rules. The AI never decides the status, and never says whether it
 * agrees: agreement is worked out here by comparing the two answers.
 *
 * <ol>
 * <li>A serious problem (more than one correct option, no correct option, a factual error) → FAIL.</li>
 * <li>No answer from the checker → INSUFFICIENT_EVIDENCE.</li>
 * <li>A different answer → NEEDS_REVIEW (a person decides).</li>
 * <li>Same answer, but the checker says the evidence doesn't prove it → INSUFFICIENT_EVIDENCE.</li>
 * <li>Same answer with a remark (proof not found in the pages, low confidence, a minor problem, or a warning from the
 * writing checks) → PASS_WITH_WARNINGS.</li>
 * <li>Otherwise → PASS.</li>
 * </ol>
 */
final class Verdict {

    /** What the checker said, after parsing and cleaning. */
    record Reply(String answer, Boolean supported, String quote, String confidence, List<GenerationStore.Issue> issues) {
    }

    record Result(String status, boolean agrees, boolean quoteFound, List<String> reasons) {
    }

    private Verdict() {
    }

    /** The checker's reply, or null if it isn't JSON in the expected shape. */
    static Reply parse(JsonMapper json, String text, int optionCount) {
        JsonNode n;
        try {
            String t = text == null ? "" : text.strip();
            if (t.startsWith("```")) {
                t = t.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "");
            }
            n = json.readTree(t);
        } catch (JacksonException e) {
            return null;
        }
        if (n == null || !n.isObject() || !n.has("answer")) {
            return null;
        }
        String answer = null;
        if (n.path("answer").isString()) {
            String a = n.path("answer").asString().strip().toUpperCase(Locale.ROOT).replaceAll("[^A-E]", "");
            if (a.length() == 1 && a.charAt(0) - 'A' < optionCount) {
                answer = a;
            }
        }
        Boolean supported = n.path("supported").isBoolean() ? n.path("supported").asBoolean() : null;
        String quote = n.path("quote").isString() ? n.path("quote").asString().strip() : null;
        if (quote != null && (quote.isEmpty() || quote.length() > 1000)) {
            quote = quote.isEmpty() ? null : quote.substring(0, 1000);
        }
        String c = n.path("confidence").isString() ? n.path("confidence").asString().strip().toUpperCase(Locale.ROOT) : "";
        String confidence = Set.of("LOW", "MEDIUM", "HIGH").contains(c) ? c : null;
        List<GenerationStore.Issue> issues = new ArrayList<>();
        for (JsonNode i : n.path("issues")) {
            String code = i.path("code").asString("").strip().toUpperCase(Locale.ROOT);
            String note = i.path("note").asString("").strip();
            if (!CheckPrompts.CODES.contains(code)) {
                code = "OTHER";
            }
            issues.add(new GenerationStore.Issue(code, note.length() > 500 ? note.substring(0, 500) : note));
            if (issues.size() == 10) {
                break;
            }
        }
        return new Reply(answer, supported, quote, confidence, issues);
    }

    /**
     * @param proposed the writer's answer (or the admin's, if decided)
     * @param evidence the cited pages' text, joined
     * @param writerWarnings warnings left by the writing checks
     */
    static Result decide(String proposed, Reply r, String evidence, List<String> writerWarnings) {
        boolean agrees = r.answer() != null && r.answer().equals(proposed);
        boolean quoteFound = found(r.quote(), evidence);
        Set<String> serious = new LinkedHashSet<>();
        Set<String> minor = new LinkedHashSet<>();
        for (GenerationStore.Issue i : r.issues()) {
            (CheckPrompts.SERIOUS.contains(i.code()) ? serious : minor).add(i.code());
        }
        List<String> reasons = new ArrayList<>();
        if (!serious.isEmpty()) {
            serious.forEach(code -> reasons.add(label(code)));
            return new Result("FAIL", agrees, quoteFound, reasons);
        }
        if (r.answer() == null) {
            reasons.add("The checker couldn't answer from the cited pages.");
            return new Result("INSUFFICIENT_EVIDENCE", false, quoteFound, reasons);
        }
        if (!agrees) {
            reasons.add("The checker chose " + r.answer() + "; the question says " + proposed + ".");
            return new Result("NEEDS_REVIEW", false, quoteFound, reasons);
        }
        if (Boolean.FALSE.equals(r.supported()) || minor.contains("NOT_IN_EVIDENCE")) {
            reasons.add("The checker agrees, but says the cited pages don't prove the answer.");
            return new Result("INSUFFICIENT_EVIDENCE", true, quoteFound, reasons);
        }
        if (!quoteFound) {
            reasons.add(r.quote() == null ? "The checker gave no words from the pages as proof."
                    : "The checker's proof isn't word for word in the cited pages.");
        }
        if ("LOW".equals(r.confidence())) {
            reasons.add("The checker wasn't sure.");
        }
        minor.forEach(code -> reasons.add(label(code)));
        if (!writerWarnings.isEmpty()) {
            reasons.add("The writing checks left a warning.");
        }
        return new Result(reasons.isEmpty() ? "PASS" : "PASS_WITH_WARNINGS", true, quoteFound, reasons);
    }

    static String label(String code) {
        return switch (code) {
            case "MORE_THAN_ONE_CORRECT" -> "The checker says more than one option is correct.";
            case "NO_CORRECT_OPTION" -> "The checker says no option is correct.";
            case "FACTUAL_ERROR" -> "The checker says something in the question is wrong.";
            case "NOT_IN_EVIDENCE" -> "The checker says the cited pages don't cover this.";
            case "UNCLEAR_WORDING" -> "The checker says the wording is unclear.";
            case "GIVES_AWAY_ANSWER" -> "The checker says the wording gives the answer away.";
            case "WEAK_OPTIONS" -> "The checker says a wrong option is too obviously wrong.";
            case "WRONG_LEVEL" -> "The checker says it doesn't suit the level.";
            default -> "The checker left a remark.";
        };
    }

    /**
     * True when the quote's words appear in the evidence in order, ignoring case, accents, punctuation and spacing. A
     * quote shortened with "…" or "..." must have each part found. Very short quotes (under 3 words) don't count.
     */
    static boolean found(String quote, String evidence) {
        if (quote == null || evidence == null) {
            return false;
        }
        String hay = " " + squash(evidence) + " ";
        int words = 0;
        for (String part : quote.split("\\.\\.\\.|…")) {
            String p = squash(part);
            if (p.isEmpty()) {
                continue;
            }
            if (!hay.contains(" " + p + " ")) {
                return false;
            }
            words += p.split(" ").length;
        }
        return words >= 3;
    }

    private static String squash(String s) {
        String t = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        return t.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }
}
