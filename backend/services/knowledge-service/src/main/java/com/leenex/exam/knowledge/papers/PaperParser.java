package com.leenex.exam.knowledge.papers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads multiple-choice questions from a paper's page text without AI. It looks for questions numbered in order
 * (1, 2, 3 …) and for options marked A–E or (1)–(5), on their own lines or on one line. Numbering that doesn't follow
 * the expected sequence is treated as part of the text, which keeps numbers inside questions ("2 kg") from being taken
 * for new questions.
 */
public final class PaperParser {

    public record Page(int pageNo, String text) {
    }

    /** One question as found: options in order A, B, C …; {@code warnings} in plain words. */
    public record Found(int number, int pageFrom, int pageTo, String question, List<String> options, boolean needsFigure,
            List<String> warnings) {
    }

    /** @param missing question numbers skipped in the sequence (1 … the last found) */
    public record Result(List<Found> questions, List<Integer> missing) {
    }

    /** "12." or "12)" then text; or "12." alone on its line. Never in brackets: "(2)" is an option. */
    private static final Pattern QUESTION = Pattern.compile("^\\s*(?:Q\\s*)?(\\d{1,3})\\s*[.)]\\s*(.*)$");
    private static final Pattern QUESTION_SPACE = Pattern.compile("^\\s*(\\d{1,3})\\s{1,4}(\\p{Lu}.*|\\(.*|\".*)$");
    /** "(A) text", "A) text", "A. text", "(1) text", "1) text" inside a question, and "A text" (letter then space). */
    private static final Pattern OPTION = Pattern.compile("^\\s*\\(?([A-Ea-e]|[1-5])\\s*[.)]\\s*(.*)$");
    private static final Pattern OPTION_BRACKETED = Pattern.compile("^\\s*\\(([A-Ea-e]|[1-5])\\)\\s*(.*)$");
    private static final Pattern OPTION_BARE_LETTER = Pattern.compile("^\\s*([A-E])\\s{1,6}(\\S.*)$");
    /** Several bracketed markers on one line: "(1) 2 cm (2) 4 cm (3) …". */
    private static final Pattern INLINE_MARK = Pattern.compile("\\(([A-Ea-e]|[1-5])\\)");
    private static final Pattern NOISE = Pattern.compile(
            "^\\s*(?:-\\s*\\d+\\s*-|\\[?\\s*see page.*|\\[?\\s*turn over.*|page \\d+( of \\d+)?|\\d{1,3}|\\*+|©.*)\\s*$",
            Pattern.CASE_INSENSITIVE);
    static final Pattern FIGURE = Pattern.compile(
            "\\b(diagram|figure|graph|shown|illustrated|picture|circuit|apparatus|set-?up|table below|table given)\\b",
            Pattern.CASE_INSENSITIVE);

    private PaperParser() {
    }

    private static int optionIndex(String marker) {
        char c = Character.toUpperCase(marker.charAt(0));
        return Character.isDigit(c) ? c - '1' : c - 'A';
    }

    private static final class Builder {
        final int number;
        final int pageFrom;
        int pageTo;
        final StringBuilder question = new StringBuilder();
        final List<StringBuilder> options = new ArrayList<>();
        Character style; // 'L' letters, 'N' numbers

        Builder(int number, int page) {
            this.number = number;
            this.pageFrom = page;
            this.pageTo = page;
        }

        void text(String s) {
            StringBuilder target = options.isEmpty() ? question : options.getLast();
            if (!s.isBlank()) {
                if (!target.isEmpty()) {
                    target.append(options.isEmpty() ? "\n" : " ");
                }
                target.append(s.strip());
            }
        }

        /** Adds the option if it is the next one in order (A after nothing, B after A …). */
        boolean option(String marker, String text) {
            char style = Character.isDigit(marker.charAt(0)) ? 'N' : 'L';
            if (optionIndex(marker) != options.size() || (this.style != null && this.style != style)
                    || options.size() == 5) {
                return false;
            }
            this.style = style;
            options.add(new StringBuilder(text.strip()));
            return true;
        }

        Found build() {
            String q = question.toString().strip();
            List<String> opts = options.stream().map(o -> o.toString().strip()).toList();
            List<String> warnings = new ArrayList<>();
            if (q.isEmpty()) {
                warnings.add("No question text was found; it may be in a picture.");
            }
            if (opts.size() < 4) {
                warnings.add(opts.size() + " options were found; 4 or 5 are needed.");
            }
            if (opts.stream().anyMatch(String::isEmpty)) {
                warnings.add("An option has no text; it may be a picture.");
            }
            boolean figure = q.isEmpty() || opts.stream().anyMatch(String::isEmpty) || FIGURE.matcher(q).find();
            if (figure) {
                warnings.add("Seems to need a figure. Add it by hand after importing.");
            }
            return new Found(number, pageFrom, pageTo, q, opts, figure, warnings);
        }
    }

    public static Result parse(List<Page> pages) {
        List<Found> out = new ArrayList<>();
        Builder current = null;
        int expected = 1;
        for (Page page : pages) {
            for (String raw : page.text().replace("\r", "").split("\n")) {
                String line = raw.replace(' ', ' ').stripTrailing();
                if (line.isBlank() || NOISE.matcher(line).matches()) {
                    continue;
                }
                Integer number = questionNumber(line, expected, current == null || current.options.size() >= 2);
                if (number != null) {
                    if (current != null) {
                        out.add(current.build());
                    }
                    current = new Builder(number, page.pageNo());
                    expected = number + 1;
                    line = questionRest(line);
                    if (line.isBlank()) {
                        continue;
                    }
                    // fall through: the rest of the line may be question text or inline options
                }
                if (current == null) {
                    continue; // instructions before question 1
                }
                current.pageTo = page.pageNo();
                if (!inlineOptions(current, line) && !lineOption(current, line)) {
                    current.text(line);
                }
            }
        }
        if (current != null) {
            out.add(current.build());
        }
        List<Integer> missing = new ArrayList<>();
        int next = 1;
        for (Found f : out) {
            for (int n = next; n < f.number(); n++) {
                missing.add(n);
            }
            next = f.number() + 1;
        }
        return new Result(out, missing);
    }

    /**
     * The question number if this line starts the expected question (or one a few after it, when some are missing).
     * A number without a dot or bracket ("2 The diagram …") only starts a question once the previous one has its
     * options, so a numbered list inside a question ("3 Heat the water.") stays part of it.
     */
    private static Integer questionNumber(String line, int expected, boolean previousDone) {
        if (line.strip().startsWith("(")) {
            return null;
        }
        Matcher m = QUESTION.matcher(line);
        if (!m.matches()) {
            m = QUESTION_SPACE.matcher(line);
            if (!m.matches() || !previousDone) {
                return null;
            }
        }
        int n = Integer.parseInt(m.group(1));
        return n >= expected && n <= expected + 3 ? n : null;
    }

    private static String questionRest(String line) {
        Matcher m = QUESTION.matcher(line);
        if (m.matches()) {
            return m.group(2);
        }
        m = QUESTION_SPACE.matcher(line);
        return m.matches() ? m.group(2) : "";
    }

    /** "(1) 2 cm (2) 4 cm (3) 6 cm (4) 8 cm" on one line: true if two or more options were taken from it. */
    private static boolean inlineOptions(Builder b, String line) {
        Matcher m = INLINE_MARK.matcher(line);
        List<int[]> marks = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        while (m.find()) {
            marks.add(new int[] {m.start(), m.end()});
            labels.add(m.group(1));
        }
        if (marks.size() < 2 || !line.substring(0, marks.getFirst()[0]).isBlank()) {
            return false;
        }
        int before = b.options.size();
        for (int i = 0; i < marks.size(); i++) {
            int end = i + 1 < marks.size() ? marks.get(i + 1)[0] : line.length();
            if (!b.option(labels.get(i), line.substring(marks.get(i)[1], end))) {
                // not in order: undo, keep the line as text
                while (b.options.size() > before) {
                    b.options.removeLast();
                }
                if (before == 0) {
                    b.style = null;
                }
                return false;
            }
        }
        return true;
    }

    private static boolean lineOption(Builder b, String line) {
        for (Pattern p : List.of(OPTION_BRACKETED, OPTION, OPTION_BARE_LETTER)) {
            Matcher m = p.matcher(line);
            if (!m.matches()) {
                continue;
            }
            // "A cell is …" continuing a question is not option A: a bare "A" starts the options only after the
            // question has ended (?, : or .) or when the letter is set apart by two or more spaces.
            if (p == OPTION_BARE_LETTER && b.options.isEmpty()) {
                String q = b.question.toString().strip();
                boolean ended = q.endsWith("?") || q.endsWith(":") || q.endsWith(".");
                if (!ended && !line.strip().matches("^[A-E]\\s{2,}.*")) {
                    continue;
                }
            }
            if (b.option(m.group(1), m.group(2))) {
                return true;
            }
        }
        return false;
    }

    // ---- mark schemes ----

    private static final Pattern ANSWER_PAIR = Pattern.compile(
            "(?<![\\d.])(?:Q\\s*)?(\\d{1,3})\\s*[.):\\-–]?\\s*\\(?([A-E]|[1-5])\\)?(?![\\w.])");

    /**
     * Answers from a mark scheme: pairs like "1 B", "1. B", "1) (3)", "Q12 - D", read in order. Digits 1–5 mean
     * options A–E. A pair is kept only when its number comes after the previous one, which skips headings and dates.
     */
    public static Map<Integer, String> answers(List<Page> pages) {
        Map<Integer, String> out = new LinkedHashMap<>();
        int last = 0;
        for (Page p : pages) {
            Matcher m = ANSWER_PAIR.matcher(p.text().replace(' ', ' '));
            while (m.find()) {
                int n = Integer.parseInt(m.group(1));
                if (n <= last || n > last + 10) {
                    continue;
                }
                String a = m.group(2);
                out.put(n, Character.isDigit(a.charAt(0)) ? String.valueOf((char) ('A' + a.charAt(0) - '1')) : a);
                last = n;
            }
        }
        return out;
    }
}
