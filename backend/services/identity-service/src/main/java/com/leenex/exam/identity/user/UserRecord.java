package com.leenex.exam.identity.user;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** A row of {@code app_user} with its roles. */
public record UserRecord(
        UUID id,
        String googleSubject,
        String appleSubject,
        String passwordHash,
        String email,
        String displayName,
        String photoUrl,
        String status,
        String preferencesJson,
        List<String> roles,
        OffsetDateTime createdAt,
        OffsetDateTime lastLoginAt,
        int version) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }

    /** Administrators and reviewers: accounts that can change what students see. */
    public boolean isStaff() {
        return roles.contains("ADMIN") || roles.contains("REVIEWER");
    }

    /** GOOGLE, APPLE, PASSWORD: how this person can sign in. */
    public List<String> signInMethods() {
        List<String> methods = new java.util.ArrayList<>();
        if (googleSubject != null) {
            methods.add("GOOGLE");
        }
        if (appleSubject != null) {
            methods.add("APPLE");
        }
        if (passwordHash != null) {
            methods.add("PASSWORD");
        }
        return List.copyOf(methods);
    }

    public boolean isAdmin() {
        return roles.contains("ADMIN");
    }
}
