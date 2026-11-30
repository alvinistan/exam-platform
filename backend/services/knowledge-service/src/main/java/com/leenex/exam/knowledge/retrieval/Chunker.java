package com.leenex.exam.knowledge.retrieval;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Splits a version's page text into search chunks. A chunk never crosses from one approved chapter or topic into
 * another, so each chunk's evidence names one section. Pages whose deepest section was left out (rejected, such as a
 * chapter's own review questions inside an approved chapter) aren't indexed at all. Chunks are about {@link #TARGET} characters, cut at a paragraph,
 * sentence or word where possible, and overlap by {@link #OVERLAP} so a fact split across a cut is still found.
 */
public final class Chunker {

    public static final int TARGET = 1200;
    public static final int MIN = 800;
    public static final int MAX = 1600;
    public static final int OVERLAP = 200;

    public record Page(int pageNo, String text) {
    }

    /**
     * An approved or rejected section with its pages; {@code pageTo} null means just {@code pageFrom}. A rejected
     * ({@code excluded}) section takes its pages out of the index when it is the deepest section covering them.
     */
    public record Section(UUID id, int level, int pageFrom, Integer pageTo, boolean excluded) {

        public Section(UUID id, int level, int pageFrom, Integer pageTo) {
            this(id, level, pageFrom, pageTo, false);
        }

        boolean covers(int page) {
            return page >= pageFrom && page <= (pageTo == null ? pageFrom : pageTo);
        }
    }

    public record Piece(UUID sectionId, int pageFrom, int pageTo, String text) {
    }

    private Chunker() {
    }

    public static List<Piece> split(List<Page> pages, List<Section> sections) {
        List<Page> ordered = pages.stream().sorted(Comparator.comparingInt(Page::pageNo)).toList();
        List<Piece> out = new ArrayList<>();
        int i = 0;
        while (i < ordered.size()) {
            Section section = deepest(ordered.get(i).pageNo(), sections);
            int j = i;
            while (j + 1 < ordered.size() && deepest(ordered.get(j + 1).pageNo(), sections) == section) {
                j++;
            }
            if (section == null || !section.excluded()) {
                splitSegment(ordered.subList(i, j + 1), section == null ? null : section.id(), out);
            }
            i = j + 1;
        }
        return out;
    }

    /** The deepest approved section covering the page (a subtopic before its topic before its chapter). */
    static UUID sectionOf(int page, List<Section> sections) {
        Section s = deepest(page, sections);
        return s == null || s.excluded() ? null : s.id();
    }

    /** The deepest section covering the page, approved or left out. */
    private static Section deepest(int page, List<Section> sections) {
        return sections.stream().filter(s -> s.covers(page))
                .max(Comparator.comparingInt(Section::level).thenComparingInt(Section::pageFrom))
                .orElse(null);
    }

    private static void splitSegment(List<Page> pages, UUID section, List<Piece> out) {
        StringBuilder all = new StringBuilder();
        int[] pageStart = new int[pages.size()];
        for (int k = 0; k < pages.size(); k++) {
            if (!all.isEmpty()) {
                all.append("\n\n");
            }
            pageStart[k] = all.length();
            all.append(normalise(pages.get(k).text()));
        }
        String text = all.toString();
        int start = skipSpace(text, 0);
        while (start < text.length()) {
            int end = text.length() - start <= MAX ? text.length() : cut(text, start);
            String piece = text.substring(start, end).strip();
            if (piece.replaceAll("\\s", "").length() >= 20) {
                out.add(new Piece(section, pages.get(pageAt(pageStart, start)).pageNo(),
                        pages.get(pageAt(pageStart, Math.max(start, end - 1))).pageNo(), piece));
            }
            if (end >= text.length()) {
                break;
            }
            int next = end - OVERLAP;
            int space = text.indexOf(' ', Math.max(next, start + 1));
            next = space < 0 || space >= end ? end : space + 1;
            start = skipSpace(text, Math.max(next, start + 1));
        }
    }

    /** Where to end a chunk that starts at {@code start}: the best break between MIN and MAX characters. */
    private static int cut(String text, int start) {
        int lo = start + MIN;
        int hi = Math.min(text.length(), start + MAX);
        for (String brk : new String[] {"\n\n", ". ", "? ", "! ", "\n", "; ", " "}) {
            int at = text.lastIndexOf(brk, hi - brk.length());
            if (at >= lo) {
                return at + brk.length();
            }
        }
        return hi;
    }

    private static int pageAt(int[] pageStart, int offset) {
        int k = 0;
        while (k + 1 < pageStart.length && pageStart[k + 1] <= offset) {
            k++;
        }
        return k;
    }

    private static int skipSpace(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    /** Joins broken lines' extra spaces; keeps paragraph breaks. */
    static String normalise(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\r", "").replaceAll("[ \\t\\x0B\\f]+", " ").replaceAll(" *\n *", "\n")
                .replaceAll("\n{3,}", "\n\n").strip();
    }
}
