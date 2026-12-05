package com.leenex.exam.knowledge.documents;

import java.util.regex.Pattern;

/** Small text clean-ups applied to everything read from a file before it is stored. */
final class Text {

    /** PostgreSQL text can't hold NUL; other control characters (except tab and line breaks) are noise. */
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\t\\n\\r]]");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\x0B\\f\\u00A0]+");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");
    static final int MAX_PAGE_CHARS = 200_000;

    private Text() {
    }

    static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String s = CONTROL.matcher(raw.replace("\r\n", "\n").replace('\r', '\n')).replaceAll("");
        s = SPACES.matcher(s).replaceAll(" ");
        s = BLANK_LINES.matcher(s).replaceAll("\n\n").strip();
        return s.length() > MAX_PAGE_CHARS ? s.substring(0, MAX_PAGE_CHARS) : s;
    }

    /** A title on one line, at most 300 characters, or null when nothing is left. */
    static String title(String raw) {
        if (raw == null) {
            return null;
        }
        String s = CONTROL.matcher(raw).replaceAll(" ").replace('\n', ' ').replace('\t', ' ');
        s = SPACES.matcher(s).replaceAll(" ").strip();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > 300 ? s.substring(0, 300).strip() : s;
    }

    /** Letters and digits only, lower case: how two headings are compared ("1.2 Cells" = "1.2  CELLS"). */
    static String key(String title) {
        return title.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }
}
