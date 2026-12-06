package com.leenex.exam.knowledge.packages;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * The files of an uploaded knowledge package, read from a zip with limits (DESIGN §5.1): at most {@link #MAX_ENTRIES}
 * entries, {@link #MAX_FILE} per file and {@link #MAX_TOTAL} in all once expanded, no absolute paths, no "..", no
 * backslashes. Nothing is written to disk. Paths are relative to the package root: the folder that holds
 * {@code GLOBAL_KNOWLEDGE/GLOBAL_KNOWLEDGE_REGISTRY.json} (the handover zip wraps everything in one folder).
 */
public record PackageArchive(String rootFolder, Map<String, byte[]> files) {

    public static final int MAX_ENTRIES = 500;
    public static final long MAX_FILE = 20L * 1024 * 1024;
    public static final long MAX_TOTAL = 100L * 1024 * 1024;
    public static final String REGISTRY = "GLOBAL_KNOWLEDGE/GLOBAL_KNOWLEDGE_REGISTRY.json";

    /** The zip can't be read safely or isn't a knowledge package; the message is for the admin. */
    public static final class Unreadable extends RuntimeException {
        public Unreadable(String message) {
            super(message);
        }
    }

    public static PackageArchive read(byte[] zip) {
        Map<String, byte[]> all = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                String name = entry.getName();
                if (all.size() >= MAX_ENTRIES) {
                    throw new Unreadable("The zip has more than " + MAX_ENTRIES + " files.");
                }
                if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains("\0")
                        || List.of(name.split("/")).contains("..") || name.matches("^[A-Za-z]:.*")) {
                    throw new Unreadable("The zip contains an unsafe path: " + printable(name));
                }
                if (entry.isDirectory() || name.startsWith("__MACOSX/") || name.endsWith("/.DS_Store")
                        || name.equals(".DS_Store")) {
                    continue;
                }
                byte[] bytes = readLimited(in, name);
                total += bytes.length;
                if (total > MAX_TOTAL) {
                    throw new Unreadable("The zip expands to more than " + MAX_TOTAL / (1024 * 1024) + " MB.");
                }
                if (all.put(name, bytes) != null) {
                    throw new Unreadable("The zip contains the same path twice: " + printable(name));
                }
            }
        } catch (ZipException e) {
            throw new Unreadable("This isn't a readable zip file.");
        } catch (IOException e) {
            throw new Unreadable("The zip couldn't be read.");
        }
        List<String> registries = all.keySet().stream().filter(p -> p.equals(REGISTRY) || p.endsWith("/" + REGISTRY))
                .toList();
        if (registries.size() != 1) {
            throw new Unreadable(registries.isEmpty()
                    ? "This doesn't look like a knowledge package: " + REGISTRY + " is missing."
                    : "The zip holds more than one package (" + registries.size() + " registries).");
        }
        String prefix = registries.getFirst().substring(0, registries.getFirst().length() - REGISTRY.length());
        Map<String, byte[]> files = new LinkedHashMap<>();
        all.forEach((path, bytes) -> {
            if (path.startsWith(prefix)) {
                files.put(path.substring(prefix.length()), bytes);
            }
        });
        String root = prefix.isEmpty() ? "" : prefix.substring(0, prefix.length() - 1);
        return new PackageArchive(root, files);
    }

    public Optional<byte[]> bytes(String path) {
        return Optional.ofNullable(files.get(path));
    }

    public Optional<String> text(String path) {
        return bytes(path).map(b -> new String(b, StandardCharsets.UTF_8));
    }

    private static byte[] readLimited(InputStream in, String name) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64 * 1024];
        long size = 0;
        int n;
        while ((n = in.read(buffer)) > 0) {
            size += n;
            if (size > MAX_FILE) {
                throw new Unreadable(printable(name) + " is larger than " + MAX_FILE / (1024 * 1024) + " MB.");
            }
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static String printable(String name) {
        String clean = name.replaceAll("[\\p{Cntrl}]", "?");
        return clean.length() > 120 ? clean.substring(0, 120) + "…" : clean;
    }
}
