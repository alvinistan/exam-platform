package com.leenex.exam.content.sections;

import java.util.List;

/**
 * The fixed lists a section's settings are chosen from. The block types match {@code contracts/lesson-blocks.json}
 * and the database check on {@code section_definition.content_types}; a test keeps all three equal.
 */
public final class SectionCatalog {

    public record Option(String key, String label) {
    }

    public static final List<Option> BLOCK_TYPES = List.of(
            new Option("heading", "Headings"),
            new Option("paragraph", "Paragraphs and text"),
            new Option("list", "Lists"),
            new Option("table", "Tables"),
            new Option("image", "Images"),
            new Option("equation", "Equations"),
            new Option("callout", "Callouts"),
            new Option("summary", "Summary blocks"),
            new Option("divider", "Dividers"),
            new Option("question", "Questions"),
            new Option("download", "Downloads"));

    /** Lucide icon names the web app can draw. */
    public static final List<String> ICONS = List.of("book-open", "brain", "split", "image", "calculator",
            "flask-conical", "repeat", "clipboard-check", "rotate-ccw", "lightbulb", "list-checks", "target",
            "pencil", "star", "file-text", "graduation-cap", "microscope", "puzzle", "messages-square", "video");

    public static final int MAX_SECTIONS = 30;
    public static final int MAX_TOPICS_PER_SECTION = 50;

    private SectionCatalog() {
    }

    public static boolean isBlockType(String key) {
        return BLOCK_TYPES.stream().anyMatch(o -> o.key().equals(key));
    }
}
