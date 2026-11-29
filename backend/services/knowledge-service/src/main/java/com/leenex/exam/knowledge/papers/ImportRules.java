package com.leenex.exam.knowledge.papers;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The question import's own rules (catalog-service ImportService), checked here so that every approved question
 * imports without errors. Topic names are checked by the import against the exam itself.
 */
public final class ImportRules {

    static final List<String> COLUMNS = List.of("subject", "module", "topic", "type", "question", "option_a", "option_b",
            "option_c", "option_d", "option_e", "correct", "explanation", "key_points", "definitions", "difficulty",
            "seconds", "tags", "marks");
    static final Pattern TAG = Pattern.compile("^[a-z0-9][a-z0-9 -]{0,40}$");

    private ImportRules() {
    }

    /** Letters as stored: upper case, in order, no repeats, comma-separated; null when empty. */
    public static String normaliseCorrect(String raw) {
        if (raw == null) {
            return null;
        }
        Set<Character> letters = new LinkedHashSet<>();
        for (String part : raw.toUpperCase(Locale.ROOT).split("[,;\\s]+")) {
            if (part.length() == 1 && "ABCDE".indexOf(part.charAt(0)) >= 0) {
                letters.add(part.charAt(0));
            } else if (!part.isEmpty()) {
                throw new IllegalArgumentException(part);
            }
        }
        if (letters.isEmpty()) {
            return null;
        }
        return String.join(",", letters.stream().sorted().map(String::valueOf).toList());
    }

    /** What stops the question from being approved and imported; empty when it is ready. */
    public static List<String> problems(PaperStore.Question q) {
        List<String> p = new ArrayList<>();
        if (q.question() == null || q.question().isBlank()) {
            p.add("Write the question.");
        }
        if (q.options().size() < 4 || q.options().size() > 5) {
            p.add("Give 4 or 5 options (found " + q.options().size() + ").");
        }
        if (q.options().stream().anyMatch(o -> o == null || o.isBlank())) {
            p.add("Fill every option (describe a picture option in words, or remove it).");
        }
        if (q.correct() == null) {
            p.add("Choose the correct answer.");
        } else {
            List<String> letters = List.of(q.correct().split(","));
            if (letters.stream().anyMatch(l -> l.charAt(0) - 'A' >= q.options().size())) {
                p.add("The correct answer isn't one of the options.");
            }
            if ("SINGLE".equals(q.type()) && letters.size() != 1) {
                p.add("A single-answer question needs exactly one correct letter.");
            }
            if ("MULTI".equals(q.type()) && (letters.size() < 2 || letters.size() >= q.options().size())) {
                p.add("A multi-answer question needs two or more correct letters and at least one wrong option.");
            }
        }
        if (q.topic() == null || q.topic().isBlank()) {
            p.add("Choose the topic.");
        }
        return p;
    }

    /** A tag that the import accepts, made from free text ("O/L 2024 Paper I" → "o-l 2024 paper i"). */
    static String tag(String text) {
        String t = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 -]+", "-").replaceAll("\\s+", " ")
                .replaceAll("-{2,}", "-").replaceAll("^[ -]+|[ -]+$", "");
        if (t.length() > 41) {
            t = t.substring(0, 41).strip();
        }
        return TAG.matcher(t).matches() ? t : null;
    }

    /** One import row for an approved question. */
    static List<String> row(PaperStore.Extraction e, PaperStore.Question q) {
        List<String> tags = new ArrayList<>(List.of("past paper"));
        String source = tag(e.sourceLabel());
        if (source != null) {
            tags.add(source);
        }
        tags.add("q" + q.number());
        if (q.needsFigure()) {
            tags.add("needs figure");
        }
        List<String> r = new ArrayList<>();
        r.add(e.subject());
        r.add(e.module());
        r.add(q.topic());
        r.add(q.type());
        r.add(q.question());
        for (int i = 0; i < 5; i++) {
            r.add(i < q.options().size() ? q.options().get(i) : "");
        }
        r.add(q.correct());
        r.add("Source: " + e.sourceLabel() + ", question " + q.number() + ".");
        r.add("");
        r.add("");
        r.add(q.difficulty());
        r.add(String.valueOf(q.seconds()));
        r.add(String.join("|", tags));
        r.add("1");
        return r;
    }
}
