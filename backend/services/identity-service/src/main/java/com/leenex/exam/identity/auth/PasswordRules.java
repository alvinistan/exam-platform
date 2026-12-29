package com.leenex.exam.identity.auth;

import com.leenex.exam.identity.support.Fields;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/** Length matters more than symbols: at least 10 characters, and not something everybody tries first. */
final class PasswordRules {

    static final int MIN = 10;
    /** bcrypt reads 72 bytes; a longer password would silently lose its end. */
    static final int MAX_BYTES = 72;

    private static final Set<String> COMMON = Set.of("password", "passw0rd", "qwerty", "qwertyuiop", "1234567890",
            "0123456789", "letmein", "welcome", "iloveyou", "abcdefghij", "abc123", "admin", "edubito", "srilanka", "cricket",
            "sunshine", "princess", "football", "monkey", "dragon", "asdfghjkl", "zxcvbnm");

    private PasswordRules() {
    }

    static void check(String password, String email) {
        if (password == null || password.codePointCount(0, password.length()) < MIN) {
            throw Fields.invalid("password", "Use at least " + MIN + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw Fields.invalid("password", "Use a shorter password (up to about 70 characters).");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        String local = email.substring(0, Math.max(0, email.indexOf('@'))).toLowerCase(Locale.ROOT);
        String letters = lower.replaceAll("[^a-z]+$", "").replaceAll("^[^a-z]+", "");
        if (lower.chars().distinct().count() < 4 || COMMON.contains(lower) || COMMON.contains(letters)
                || lower.equals(email.toLowerCase(Locale.ROOT)) || local.length() >= 4 && letters.equals(local)) {
            throw Fields.invalid("password", "This password is too easy to guess. Try three or four unrelated words.");
        }
    }
}
