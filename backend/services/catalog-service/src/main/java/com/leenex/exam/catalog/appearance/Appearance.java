package com.leenex.exam.catalog.appearance;

/**
 * How the site looks. The enum names are the values stored and sent.
 *
 * @param homeColor       the home page's bands, or null to follow the main colour
 * @param homeColorEnd    where the home page's gradient ends, or null for the automatic one
 * @param homeDarkness    per cent of black mixed into the home page's bands
 * @param homeTint        per cent of the same colours behind the rest of the home page
 * @param earlierStudents people taught before the site had accounts; the home page adds them to the accounts
 */
public record Appearance(String primaryColor, ButtonShape buttonShape, PageWidth pageWidth, ChapterLayout chapterLayout,
                         HomeLayout homeLayout, String logoKey, boolean showName, String homeColor, String homeColorEnd,
                         HomeGradient homeGradient, int homeDarkness, int homeTint, int earlierStudents, int version) {

    public enum ButtonShape { SQUARE, ROUNDED, PILL }

    public enum PageWidth { STANDARD, WIDE }

    public enum ChapterLayout { LIST, CARDS }

    public enum HomeLayout { SPLIT, CENTERED }

    public enum HomeGradient { DIAGONAL, DOWN, ACROSS, GLOW }

    /** Button text is white and links sit on a tinted page, so the colour needs a little more than WCAG AA's 4.5:1. */
    static final double MIN_CONTRAST_WITH_WHITE = 5.0;

    /** WCAG 2 contrast of a {@code #rrggbb} colour with white. */
    static double contrastWithWhite(String hex) {
        double luminance = 0.2126 * channel(hex, 1) + 0.7152 * channel(hex, 3) + 0.0722 * channel(hex, 5);
        return 1.05 / (luminance + 0.05);
    }

    private static double channel(String hex, int at) {
        double c = Integer.parseInt(hex.substring(at, at + 2), 16) / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
