package com.leenex.exam.knowledge.generation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Automatic checks on what the writing model returns, before anything is kept. These are rules, not AI: a question
 * that breaks one is dropped (and counted); a question that passes with a doubt keeps a warning for the reviewer.
 * The independent AI check of the answer comes later (Phase 8).
 */
public final class Checks {

    record Outcome(GenerationStore.NewQuestion question, String droppedBecause) {
    }

    private static final Pattern BANNED = Pattern.compile(
            "\\b(all of the above|none of the above|both (a|b|c|d) and (a|b|c|d)|all of these|none of these)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FIGURE = Pattern.compile("\\b(diagram|figure|graph|picture|shown (below|above))\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> STOP = Set.of("the", "and", "for", "are", "with", "that", "this", "from", "which",
            "what", "into", "its", "has", "have", "was", "were", "not", "but", "they", "their", "them", "than", "then", "when",
            "will", "can", "all", "any", "one", "two", "use", "used", "also", "each", "such", "more", "most", "very");

    private Checks() {
    }

    /** The questions in a model reply, or none if it isn't JSON in the expected shape. */
    static List<JsonNode> parse(JsonMapper json, String reply) {
        List<JsonNode> out = new ArrayList<>();
        try {
            String t = reply == null ? "" : reply.strip();
            if (t.startsWith("```")) {
                t = t.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "");
            }
            json.readTree(t).path("questions").forEach(out::add);
        } catch (JacksonException e) {
            // not JSON: nothing kept
        }
        return out;
    }

    static Outcome check(JsonNode q, Map<String, GenerationStore.Piece> evidence, Map<String, GenerationStore.Evidence> refs,
            String requestedDifficulty, GenerationStore.Seed seed) {
        String question = text(q.path("question"));
        String explanation = text(q.path("explanation"));
        List<String> options = new ArrayList<>();
        q.path("options").forEach(o -> options.add(text(o)));
        String correct = text(q.path("correct")).toUpperCase(Locale.ROOT);
        if (question.isEmpty() || question.length() > 5000) {
            return dropped("no question text");
        }
        if (options.size() != 4 || options.stream().anyMatch(o -> o.isEmpty() || o.length() > 2000)) {
            return dropped("not 4 filled options");
        }
        Set<String> distinct = new HashSet<>();
        for (String o : options) {
            if (!distinct.add(squash(o))) {
                return dropped("two options are the same");
            }
        }
        if (correct.length() != 1 || "ABCD".indexOf(correct.charAt(0)) < 0) {
            return dropped("no valid correct letter");
        }
        if (explanation.isEmpty() || explanation.length() > 3000) {
            return dropped("no explanation");
        }
        if (BANNED.matcher(question + " " + String.join(" ", options)).find()) {
            return dropped("uses “all/none of the above”");
        }
        if (FIGURE.matcher(question).find()) {
            return dropped("needs a picture");
        }
        List<GenerationStore.Evidence> cited = new ArrayList<>();
        StringBuilder citedText = new StringBuilder();
        for (JsonNode e : q.path("evidence")) {
            String id = text(e);
            if (refs.containsKey(id) && cited.stream().noneMatch(c -> c.id().equals(id))) {
                cited.add(refs.get(id));
                citedText.append(evidence.get(id).text()).append('\n');
            }
        }
        if (cited.isEmpty()) {
            return dropped("cites no evidence it was given");
        }
        if (seed != null && squash(question).equals(squash(seed.question()))) {
            return dropped("copies the seed question");
        }
        List<String> warnings = new ArrayList<>();
        String answer = options.get(correct.charAt(0) - 'A');
        if (!grounded(answer, citedText.toString())) {
            warnings.add("Some words of the answer aren't in the cited evidence. Check the answer against the material.");
        }
        String difficulty = text(q.path("difficulty")).toUpperCase(Locale.ROOT);
        if (!List.of("SIMPLE", "MEDIUM", "HARD").contains(difficulty)) {
            difficulty = "MIXED".equals(requestedDifficulty) ? "MEDIUM" : requestedDifficulty;
        } else if (!"MIXED".equals(requestedDifficulty) && !difficulty.equals(requestedDifficulty)) {
            warnings.add("Written as " + difficulty.toLowerCase(Locale.ROOT) + " although "
                    + requestedDifficulty.toLowerCase(Locale.ROOT) + " was asked for.");
        }
        List<String> keyPoints = new ArrayList<>();
        for (JsonNode k : q.path("keyPoints")) {
            String s = text(k);
            if (!s.isEmpty() && keyPoints.size() < 10) {
                keyPoints.add(s.length() > 300 ? s.substring(0, 300) : s);
            }
        }
        return new Outcome(new GenerationStore.NewQuestion(question, options, correct, explanation, keyPoints, difficulty,
                cited, warnings, hash(question)), null);
    }

    private static Outcome dropped(String why) {
        return new Outcome(null, why);
    }

    private static String text(JsonNode n) {
        return n.isString() ? n.asString().replaceAll("[\\t ]+", " ").strip() : "";
    }

    /** Most content words of the answer (3+ letters, or any number) appear in the evidence. */
    static boolean grounded(String answer, String evidence) {
        String ev = " " + evidence.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}.]+", " ") + " ";
        List<String> words = new ArrayList<>();
        for (String w : answer.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}.]+")) {
            w = w.replaceAll("^\\.+|\\.+$", "");
            if ((w.length() >= 3 && !STOP.contains(w)) || w.matches("\\d+(\\.\\d+)?")) {
                words.add(w);
            }
        }
        if (words.isEmpty()) {
            return true;
        }
        long found = words.stream().filter(w -> ev.contains(" " + w + " ") || ev.contains(" " + stem(w))).count();
        return found * 2 >= words.size();
    }

    private static String stem(String w) {
        return w.length() > 5 ? w.substring(0, w.length() - 2) : w;
    }

    static String squash(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    public static String hash(String question) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(squash(question).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
