package com.leenex.exam.content.support;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** URL-safe names: lower-case letters and digits joined by single hyphens, at most 80 characters. */
public final class Slugs {

    public static final String PATTERN = "^[a-z0-9]+(-[a-z0-9]+)*$";
    private static final Pattern VALID = Pattern.compile(PATTERN);
    private static final int MAX = 80;

    private Slugs() {
    }

    public static boolean valid(String slug) {
        return slug != null && slug.length() <= MAX && VALID.matcher(slug).matches();
    }

    /** A slug made from a title; "item" when the title has no letters or digits (for example only symbols). */
    public static String from(String title) {
        String plain = Normalizer.normalize(title == null ? "" : title, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (plain.length() > MAX) {
            plain = plain.substring(0, MAX).replaceAll("-+$", "");
        }
        return plain.isEmpty() ? "item" : plain;
    }

    /** {@code base} with "-n" added, kept within the length limit. */
    public static String numbered(String base, int n) {
        String suffix = "-" + n;
        String head = base.length() + suffix.length() > MAX ? base.substring(0, MAX - suffix.length()) : base;
        return head.replaceAll("-+$", "") + suffix;
    }
}
