package com.leenex.exam.knowledge.documents;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Document reading settings ({@code knowledge.documents.*}).
 *
 * @param maxPages     longest document read; longer ones fail with a clear message
 * @param minTextChars a page with fewer characters than this has no usable text layer (a scan), so OCR is tried
 * @param partChars    Word files have no fixed pages; their text is split into parts of about this many characters
 * @param ocr          OCR (Tesseract) settings
 */
@ConfigurationProperties("knowledge.documents")
public record DocumentProperties(int maxPages, int minTextChars, int partChars, Ocr ocr) {

    /**
     * @param enabled   whether to OCR pages without text (needs the tesseract program)
     * @param command   the tesseract program
     * @param languages Tesseract language codes, e.g. [eng] or [eng, sin]
     * @param dpi       resolution pages are rendered at before OCR
     * @param timeout   longest OCR of one page
     * @param maxPages  most pages OCR'd in one document (OCR is slow)
     */
    public record Ocr(boolean enabled, String command, List<String> languages, int dpi, Duration timeout, int maxPages) {

        public Ocr {
            command = command == null || command.isBlank() ? "tesseract" : command;
            languages = languages == null || languages.isEmpty() ? List.of("eng") : List.copyOf(languages);
            for (String l : languages) {
                if (!l.matches("[a-z_]{3,8}")) {
                    throw new IllegalArgumentException("knowledge.documents.ocr.languages: invalid language " + l);
                }
            }
            dpi = dpi <= 0 ? 300 : dpi;
            timeout = timeout == null ? Duration.ofSeconds(90) : timeout;
            maxPages = maxPages <= 0 ? 500 : maxPages;
        }
    }

    public DocumentProperties {
        maxPages = maxPages <= 0 ? 3000 : maxPages;
        minTextChars = minTextChars <= 0 ? 20 : minTextChars;
        partChars = partChars <= 0 ? 3000 : partChars;
        ocr = ocr == null ? new Ocr(true, null, null, 0, null, 0) : ocr;
    }
}
