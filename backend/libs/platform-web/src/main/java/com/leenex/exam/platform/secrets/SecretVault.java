package com.leenex.exam.platform.secrets;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts secrets an administrator saves (sign-in and payment keys, ADR-024) with AES-256-GCM, the way ADR-023 does for
 * AI provider keys. The encryption key is {@code SETTINGS_SECRET_KEY} (32 bytes, base64) when the server sets it;
 * otherwise one is made once and kept in an owner-only file on the service's own volume, so a copy of the database alone
 * never holds what decrypts it. The secret's name is bound to each ciphertext, so one can't be moved to another place.
 */
public class SecretVault {

    public record Sealed(byte[] ciphertext, byte[] nonce) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final String configured;
    private final Path file;
    private volatile SecretKeySpec key;

    public SecretVault(String configured, Path file) {
        this.configured = configured == null ? "" : configured.strip();
        this.file = file;
    }

    /** The last four characters, to recognise a secret by; nothing for a short one. */
    public static String hint(String secret) {
        return secret.length() < 12 ? "" : secret.substring(secret.length() - 4);
    }

    public Sealed seal(String name, String secret) {
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, nonce));
            c.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            return new Sealed(c.doFinal(secret.getBytes(StandardCharsets.UTF_8)), nonce);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The secret couldn't be encrypted.", e);
        }
    }

    /** Null when it can't be decrypted (the encryption key changed): the stored secret is then treated as missing. */
    public String open(String name, byte[] ciphertext, byte[] nonce) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, nonce));
            c.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            return new String(c.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    private SecretKeySpec key() {
        SecretKeySpec k = key;
        if (k == null) {
            synchronized (this) {
                if (key == null) {
                    key = new SecretKeySpec(load(), "AES");
                }
                k = key;
            }
        }
        return k;
    }

    private byte[] load() {
        if (!configured.isEmpty()) {
            byte[] b = Base64.getDecoder().decode(configured);
            if (b.length != 32) {
                throw new IllegalStateException("SETTINGS_SECRET_KEY must be 32 bytes in base64 (openssl rand -base64 32).");
            }
            return b;
        }
        try {
            if (Files.exists(file)) {
                byte[] b = Base64.getDecoder().decode(Files.readString(file).strip());
                if (b.length != 32) {
                    throw new IllegalStateException(file + " doesn't hold a 32-byte key.");
                }
                return b;
            }
            Files.createDirectories(file.getParent());
            byte[] b = new byte[32];
            RANDOM.nextBytes(b);
            Files.writeString(file, Base64.getEncoder().encodeToString(b), StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE);
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // not a POSIX file system
            }
            return b;
        } catch (IOException e) {
            throw new IllegalStateException("The key store for saved settings can't be opened: " + e.getMessage(), e);
        }
    }
}
