package com.leenex.exam.content.settings;

import java.util.UUID;

/**
 * One level of a category's lesson tree (a {@code node_type} row), top first.
 *
 * @param holdsDisplaySettings the "chapter" level: the free rule and the Scroll / Accordion setting apply here
 * @param holdsSections        the deepest level: learning sections live here (the "subtopic" level)
 */
public record Level(UUID id, int depth, String key, String name, String pluralName, boolean holdsDisplaySettings,
                    boolean holdsSections) {
}
