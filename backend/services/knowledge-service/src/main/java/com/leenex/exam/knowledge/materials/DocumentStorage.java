package com.leenex.exam.knowledge.materials;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Keeps uploaded material files on disk, one file per version, named by a random key (never by the uploaded name).
 *
 * <p>Uploads are streamed: a 150 MB textbook is never held in memory. Each upload is first written to a temporary file
 * while its SHA-256 and size are worked out, checked, and only then moved into place in one atomic step.
 * An object store (S3) can replace this class later without changing its callers.
 */
@Component
public class DocumentStorage {

    private static final Pattern KEY = Pattern.compile("^[a-f0-9]{32}\\.(pdf|docx|pptx|png|jpg|webp)$");

    /** A file that has been received but not yet kept. Closing it removes the temporary copy if it wasn't kept. */
    public record Staged(Path file, long size, String sha256) implements AutoCloseable {
        @Override
        public void close() {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                // a leftover temporary file is harmless; it is overwritten by nothing and costs only disk space
            }
        }
    }

    /** The upload was larger than the configured maximum. */
    public static class TooLarge extends RuntimeException {
        public TooLarge() {
            super("file too large");
        }
    }

    private final Path root;
    private final Path incoming;

    public DocumentStorage(MaterialProperties properties) {
        try {
            this.root = Files.createDirectories(Path.of(properties.dir()).toAbsolutePath().normalize());
            this.incoming = Files.createDirectories(root.resolve(".incoming"));
        } catch (IOException e) {
            throw new UncheckedIOException("Material directory " + properties.dir() + " can't be created", e);
        }
    }

    /** Copies the upload to a temporary file, stopping as soon as it passes {@code maxBytes}. */
    public Staged stage(InputStream upload, long maxBytes) {
        Path temp;
        try {
            temp = Files.createTempFile(incoming, "upload-", ".tmp");
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't create a temporary file for an upload", e);
        }
        MessageDigest sha256 = sha256();
        long size = 0;
        try (InputStream in = new DigestInputStream(upload, sha256); OutputStream out = Files.newOutputStream(temp)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                size += read;
                if (size > maxBytes) {
                    throw new TooLarge();
                }
                out.write(buffer, 0, read);
            }
        } catch (IOException | RuntimeException e) {
            deleteQuietly(temp);
            if (e instanceof RuntimeException r) {
                throw r;
            }
            throw new UncheckedIOException("Couldn't receive the upload", (IOException) e);
        }
        return new Staged(temp, size, HexFormat.of().formatHex(sha256.digest()));
    }

    /** Moves a staged file into place under {@code key}. */
    public void keep(Staged staged, String key) {
        try {
            Files.move(staged.file(), resolve(key), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't store material file " + key, e);
        }
    }

    /** Removes a kept file (used only when saving its database row failed). */
    public void remove(String key) {
        deleteQuietly(resolve(key));
    }

    public Optional<InputStream> open(String key) {
        try {
            return Optional.of(Files.newInputStream(resolve(key)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't read material file " + key, e);
        }
    }

    /** Keys are checked against a strict pattern, so a key can never point outside the material directory. */
    private Path resolve(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid material file key");
        }
        return root.resolve(key);
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // see Staged.close
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
