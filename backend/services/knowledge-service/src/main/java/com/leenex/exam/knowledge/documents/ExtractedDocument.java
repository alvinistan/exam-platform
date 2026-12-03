package com.leenex.exam.knowledge.documents;

import java.util.List;

/**
 * What reading a file produced: its pages of text, the structure found (in reading order) and plain warnings for the
 * admin.
 *
 * @param pages       every page, numbered from 1 (Word files: parts of about 3,000 characters)
 * @param sections    chapters (level 1), topics (2) and subtopics (3), in document order
 * @param warnings    short messages, e.g. "12 pages are scans and OCR is turned off"
 * @param ocrPages    pages whose text came from OCR
 * @param unreadPages pages with no usable text at all
 */
public record ExtractedDocument(List<Page> pages, List<Section> sections, List<String> warnings, int ocrPages,
        int unreadPages) {

    public record Page(int pageNo, String text, boolean ocr) {
    }

    /** A heading found in the file. {@code origin} is OUTLINE, HEADING or SLIDE. */
    public record Section(int level, String title, Integer pageFrom, String origin) {
    }

    /** What a reader can check while it works: progress (which also keeps the job alive) and cancellation. */
    public interface Context {
        void progress(int done, int total);

        boolean cancelled();
    }
}
