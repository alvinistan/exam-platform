package com.leenex.exam.identity.auth;

/** Who Google or Apple says this is, after every check on the ID token. The email is always one they verified. */
public record ExternalIdentity(Provider provider, String subject, String email, String name, String picture) {

    public enum Provider { GOOGLE, APPLE }
}
