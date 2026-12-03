package com.leenex.exam.knowledge.documents;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * OCR with the Tesseract program, run as a separate process for each page (no native library inside the JVM, so a
 * crash or a hang can't take the service down: a page that takes too long is stopped and counted as unread).
 *
 * <p>Tesseract is optional. When it's turned off or not installed, scanned pages are reported as unread instead.
 */
@Component
public class TesseractOcr {

    private static final Logger log = LoggerFactory.getLogger(TesseractOcr.class);

    private final DocumentProperties.Ocr settings;
    private volatile Boolean available;

    public TesseractOcr(DocumentProperties properties) {
        this.settings = properties.ocr();
    }

    /** True when OCR is turned on and the tesseract program answers. Checked once. */
    public boolean available() {
        Boolean a = available;
        if (a == null) {
            a = settings.enabled() && probe();
            available = a;
            if (settings.enabled() && !a) {
                log.warn("OCR is turned on but '{}' couldn't be run; scanned pages will be reported as unread",
                        settings.command());
            }
        }
        return a;
    }

    public int dpi() {
        return settings.dpi();
    }

    public int maxPages() {
        return settings.maxPages();
    }

    /** The text Tesseract reads from the image, or empty when it failed or timed out. */
    public Optional<String> read(BufferedImage image) {
        if (!available()) {
            return Optional.empty();
        }
        Path png = null;
        try {
            png = Files.createTempFile("ocr-", ".png");
            ImageIO.write(image, "png", png.toFile());
            return run(png);
        } catch (IOException e) {
            log.warn("OCR of a page failed: {}", e.toString());
            return Optional.empty();
        } finally {
            if (png != null) {
                try {
                    Files.deleteIfExists(png);
                } catch (IOException ignored) {
                    // a leftover temporary file only costs disk space
                }
            }
        }
    }

    /** OCR of an image file as uploaded (PNG, JPEG, WebP is converted by the caller). */
    public Optional<String> read(Path imageFile) {
        if (!available()) {
            return Optional.empty();
        }
        return run(imageFile);
    }

    private Optional<String> run(Path image) {
        List<String> cmd = new ArrayList<>(List.of(settings.command(), image.toString(), "stdout", "-l",
                String.join("+", settings.languages()), "--psm", "3"));
        Process p = null;
        Path out = null;
        try {
            // Output goes to a file, so waiting with a timeout works even if the program hangs without writing.
            out = Files.createTempFile("ocr-", ".txt");
            p = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectOutput(out.toFile()).start();
            if (!p.waitFor(settings.timeout().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("OCR of a page took longer than {}; stopped", settings.timeout());
                return Optional.empty();
            }
            if (p.exitValue() != 0) {
                return Optional.empty();
            }
            byte[] text;
            try (InputStream in = Files.newInputStream(out)) {
                text = in.readNBytes(Text.MAX_PAGE_CHARS * 4);
            }
            return Optional.of(Text.clean(new String(text, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            log.warn("OCR couldn't run: {}", e.toString());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } finally {
            if (p != null && p.isAlive()) {
                p.destroyForcibly();
            }
            if (out != null) {
                try {
                    Files.deleteIfExists(out);
                } catch (IOException ignored) {
                    // see read(BufferedImage)
                }
            }
        }
    }

    private boolean probe() {
        try {
            Process p = new ProcessBuilder(settings.command(), "--version").redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
