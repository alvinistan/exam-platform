package com.leenex.exam.knowledge.graph;

import java.util.Locale;
import java.util.regex.Pattern;

/** Node names and the key that makes the same topic from two books one node. */
public final class Names {

    /** "Chapter 3", "Unit 2:", "Topic 4 -", "Section B", "3.1", "1)", "A." at the start of a heading. */
    private static final Pattern NUMBERING = Pattern.compile(
            "^(?:(?:chapter|unit|topic|section|part|module|lesson)\\s+[0-9ivxlc]+[a-z]?|[0-9]+(?:\\.[0-9]+)*+|[a-z])"
                    + "[\\s.:)\\-–—]+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    private Names() {
    }

    /** A name on one line, at most 200 characters. */
    public static String clean(String raw) {
        String s = raw == null ? "" : raw.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").strip();
        return s.length() > 200 ? s.substring(0, 200).strip() : s;
    }

    /** The name without its numbering, for showing ("Chapter 3 Enzymes" → "Enzymes"). Unchanged if nothing is left. */
    public static String withoutNumbering(String name) {
        String s = clean(name);
        String stripped = NUMBERING.matcher(s).replaceFirst("").strip();
        return stripped.isEmpty() ? s : stripped;
    }

    /** Lower case, numbering and punctuation removed: "2.1 Enzymes" and "ENZYMES" give the same key. */
    public static String key(String name) {
        String k = NOT_WORD.matcher(withoutNumbering(name).toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
        if (k.isEmpty()) {
            k = NOT_WORD.matcher(clean(name).toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
        }
        return k.length() > 200 ? k.substring(0, 200).strip() : k;
    }
}
