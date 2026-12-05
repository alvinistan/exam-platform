package com.leenex.exam.knowledge.images;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * The rules for labels on a diagram and the questions made from them (AI extension Phase 12). Plain functions, no AI:
 * the answer of every question is the administrator's own label, so it is certain.
 *
 * <ul>
 *   <li>A marker is a letter (A–Z, each once) at a point given as a share of the width and height (0 to 1), with the
 *       name of the part it shows (up to {@value #MAX_TEXT} characters; may be empty while working).</li>
 *   <li>Questions need at least {@value #MIN_NAMED} named markers with different names: every question has four
 *       options, the right one and three other labels.</li>
 *   <li>Each named marker gives two questions: "which letter shows the …?" (Easy; options are letters) and "what is
 *       the part labelled …?" (Medium; options are names). The other options are the next labels in letter order, so
 *       the same labels always make the same questions. Options are in alphabetical order.</li>
 * </ul>
 */
public final class ImageLabels {

    public static final int MIN_NAMED = 4;
    public static final int MAX_TEXT = 80;
    public static final String PROMPT_VERSION = "label-questions-v1";

    public record Marker(String letter, double x, double y, String text) {

        public boolean named() {
            return text != null && !text.isBlank();
        }
    }

    public enum Kind {
        WHICH_LETTER, WHAT_PART
    }

    /** {@code correct}: letter of the right option (A–D). */
    public record LabelQuestion(UUID id, Kind kind, String letter, String question, List<String> options, String correct,
                                String explanation, List<String> keyPoints, String difficulty) {
    }

    private ImageLabels() {
    }

    /** Problems with the markers, empty when they can be saved. */
    public static List<String> problems(List<Marker> markers) {
        List<String> problems = new ArrayList<>();
        if (markers.size() > 26) {
            problems.add("At most 26 labels (A to Z).");
        }
        Set<String> letters = new HashSet<>();
        for (Marker m : markers) {
            if (m.letter() == null || !m.letter().matches("[A-Z]")) {
                problems.add("Each label needs one letter from A to Z.");
            } else if (!letters.add(m.letter())) {
                problems.add("Letter " + m.letter() + " is used twice.");
            }
            if (!(m.x() >= 0 && m.x() <= 1 && m.y() >= 0 && m.y() <= 1)) {
                problems.add("Label " + m.letter() + " is outside the picture.");
            }
            if (m.text() != null && m.text().strip().length() > MAX_TEXT) {
                problems.add("The name of " + m.letter() + " is longer than " + MAX_TEXT + " characters.");
            }
        }
        return problems;
    }

    /** Why no questions can be made from these labels, or null when they can. */
    public static String questionBlocker(List<Marker> markers) {
        List<Marker> named = named(markers);
        if (named.size() < MIN_NAMED) {
            return "Name at least " + MIN_NAMED + " labelled parts to make questions (" + named.size() + " named).";
        }
        Set<String> seen = new HashSet<>();
        for (Marker m : named) {
            if (!seen.add(key(m.text()))) {
                return "Two labels have the same name (“" + m.text().strip() + "”). Each part needs its own name.";
            }
        }
        return null;
    }

    /** Whether the description gives an answer away: it names a labelled part. */
    public static String altProblem(String alt, List<Marker> markers) {
        String a = key(alt);
        for (Marker m : named(markers)) {
            if (a.contains(key(m.text()))) {
                return "The description names “" + m.text().strip() + "”, which would give the answer away.";
            }
        }
        return null;
    }

    public static List<LabelQuestion> questions(UUID annotationId, int revision, List<Marker> markers) {
        if (questionBlocker(markers) != null) {
            return List.of();
        }
        List<Marker> named = named(markers);
        List<LabelQuestion> out = new ArrayList<>();
        for (int i = 0; i < named.size(); i++) {
            Marker m = named.get(i);
            List<Marker> others = List.of(named.get((i + 1) % named.size()), named.get((i + 2) % named.size()),
                    named.get((i + 3) % named.size()));
            String name = m.text().strip();
            String fact = "In this diagram, " + m.letter() + " shows the " + name + ".";

            List<String> letters = new ArrayList<>(others.stream().map(Marker::letter).toList());
            letters.add(m.letter());
            letters.sort(Comparator.naturalOrder());
            out.add(new LabelQuestion(id(annotationId, revision, Kind.WHICH_LETTER, m.letter()), Kind.WHICH_LETTER,
                    m.letter(), "In the diagram, which letter shows the " + name + "?", letters,
                    String.valueOf((char) ('A' + letters.indexOf(m.letter()))), fact, List.of(fact), "SIMPLE"));

            List<String> names = new ArrayList<>(others.stream().map(o -> cap(o.text().strip())).toList());
            names.add(cap(name));
            names.sort(String.CASE_INSENSITIVE_ORDER);
            out.add(new LabelQuestion(id(annotationId, revision, Kind.WHAT_PART, m.letter()), Kind.WHAT_PART, m.letter(),
                    "In the diagram, what is the part labelled " + m.letter() + "?", names,
                    String.valueOf((char) ('A' + names.indexOf(cap(name)))), fact, List.of(fact), "MEDIUM"));
        }
        return out;
    }

    /** The same labels always give the same id, so sending twice never makes a second question. */
    static UUID id(UUID annotationId, int revision, Kind kind, String letter) {
        return UUID.nameUUIDFromBytes(("label-question:" + annotationId + ":" + revision + ":" + kind + ":" + letter)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static List<Marker> named(List<Marker> markers) {
        return markers.stream().filter(Marker::named).sorted(Comparator.comparing(Marker::letter)).toList();
    }

    private static String key(String s) {
        return s == null ? "" : s.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }
}
