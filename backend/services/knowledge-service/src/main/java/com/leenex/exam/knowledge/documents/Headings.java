package com.leenex.exam.knowledge.documents;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds chapter and topic headings in page text, for files without a usable outline. Simple rules, on purpose: an
 * admin reviews every result, and wrong guesses are easy to reject or rename.
 *
 * <ul>
 *   <li>Chapter: a line starting "Chapter 3", "Unit 2", "Module IV" or "Section 5", with or without a title.</li>
 *   <li>Topic: a line starting with a two-part number and a capitalised title, e.g. "1.2 Eukaryotic cells".</li>
 *   <li>Subtopic: a three-part number, e.g. "1.2.3 The nucleus".</li>
 * </ul>
 * Contents pages (lines ending in dot leaders or a page number) are skipped, and a heading repeated as a running
 * header on later pages is kept only where it first appears.
 */
final class Headings {

    private static final Pattern CHAPTER = Pattern.compile(
            "^(?i:chapter|unit|module|section|topic)\\s+(\\d{1,3}|[ivxlc]{1,7})\\b[\\s.:\\-–—]*(.{0,150})$");
    private static final Pattern TOPIC = Pattern.compile("^(\\d{1,2}\\.\\d{1,2})\\.?\\s+(\\p{Lu}.{1,120})$");
    private static final Pattern SUBTOPIC = Pattern.compile("^(\\d{1,2}\\.\\d{1,2}\\.\\d{1,2})\\.?\\s+(\\p{Lu}.{1,120})$");
    private static final Pattern CONTENTS_LINE = Pattern.compile("(\\.{3,}|…|\\s{2,})\\s*\\d{1,4}\\s*$");
    /** Only the first lines of a page are looked at for chapters; topics can start anywhere. */
    private static final int CHAPTER_LINES = 8;

    private Headings() {
    }

    static List<ExtractedDocument.Section> find(List<ExtractedDocument.Page> pages) {
        List<ExtractedDocument.Section> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ExtractedDocument.Page page : pages) {
            String[] lines = page.text().split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].strip();
                if (line.length() < 3 || line.length() > 160 || CONTENTS_LINE.matcher(line).find()) {
                    continue;
                }
                ExtractedDocument.Section s = match(line, i < CHAPTER_LINES, page.pageNo());
                if (s != null && seen.add(s.level() + ":" + Text.key(s.title()))) {
                    found.add(s);
                }
            }
        }
        return found;
    }

    private static ExtractedDocument.Section match(String line, boolean nearTop, int pageNo) {
        Matcher m;
        if (nearTop && (m = CHAPTER.matcher(line)).matches()) {
            String title = Text.title(line);
            return title == null ? null : new ExtractedDocument.Section(1, title, pageNo, "HEADING");
        }
        if ((m = SUBTOPIC.matcher(line)).matches()) {
            return new ExtractedDocument.Section(3, Text.title(m.group(1) + " " + m.group(2)), pageNo, "HEADING");
        }
        if ((m = TOPIC.matcher(line)).matches() && !looksLikeNumberedSentence(m.group(2))) {
            return new ExtractedDocument.Section(2, Text.title(m.group(1) + " " + m.group(2)), pageNo, "HEADING");
        }
        return null;
    }

    /** "1.5 Mitochondria release energy from glucose during respiration." is text, not a heading. */
    private static boolean looksLikeNumberedSentence(String rest) {
        return rest.endsWith(".") || rest.split("\\s+").length > 12;
    }
}
