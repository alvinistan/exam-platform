package com.leenex.exam.content.media;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Lesson media files (ADR-012 design), one file per key in the contentmedia volume, written atomically. Keys are random
 * and checked against a strict pattern, so a key can never point outside the directory.
 */
public class LessonMediaStorage {

    static final Pattern KEY = Pattern.compile("^[a-f0-9]{32}\\.(png|jpg|pdf)$");

    private final Path root;

    public LessonMediaStorage(Path root) {
        try {
            this.root = Files.createDirectories(root.toAbsolutePath().normalize());
        } catch (IOException e) {
            throw new UncheckedIOException("Media directory " + root + " can't be created", e);
        }
    }

    public void put(String key, byte[] bytes) {
        Path target = resolve(key);
        try {
            Path temp = Files.createTempFile(root, ".upload-", ".tmp");
            Files.write(temp, bytes);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't store media " + key, e);
        }
    }

    public Optional<byte[]> get(String key) {
        try {
            return Optional.of(Files.readAllBytes(resolve(key)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't read media " + key, e);
        }
    }

    /** Removes the file; nothing happens when it's already gone. */
    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException("Couldn't delete media " + key, e);
        }
    }

    private Path resolve(String key) {
        if (!KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid media key");
        }
        return root.resolve(key);
    }
}
