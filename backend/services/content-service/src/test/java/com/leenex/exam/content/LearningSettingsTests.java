package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** Learning Phase 2: per-category settings and the levels of a category's tree, all data, no code per category. */
class LearningSettingsTests extends ContentTestSupport {

    private static final Map<String, Object> SETTINGS = Map.of("enabled", true, "freeChapterCount", 1,
            "defaultDisplayMode", "SCROLL", "defaultAccordionSingleOpen", false);

    @Test
    void learningCanOnlyBeTurnedOnForACategoryTheCatalogueKnows() throws Exception {
        UUID unknown = UUID.randomUUID();
        call(put("/api/admin/lessons/categories/" + unknown + "/settings"), ADMIN, SETTINGS, 404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM category_learning", Integer.class)).isZero();

        UUID known = UUID.randomUUID();
        CATALOG.add(known);
        MockHttpServletResponse saved = call(put("/api/admin/lessons/categories/" + known + "/settings"), ADMIN, SETTINGS,
                200);
        assertThat((Boolean) read(saved, "$.enabled")).isTrue();
        assertThat((Integer) read(saved, "$.freeChapterCount")).isEqualTo(1);
        assertThat((Integer) read(saved, "$.version")).isZero();
    }

    @Test
    void whenTheCatalogueCannotBeAskedNothingIsCreated() throws Exception {
        UUID id = UUID.randomUUID();
        CATALOG.add(id);
        catalogDown = true;
        call(put("/api/admin/lessons/categories/" + id + "/settings"), ADMIN, SETTINGS, 503);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM category_learning", Integer.class)).isZero();
    }

    @Test
    void settingsChangeWithTheCurrentVersionOnly() throws Exception {
        UUID id = category("chapter", "subject", "chapter", "subtopic");
        Map<String, Object> change = Map.of("enabled", false, "freeChapterCount", 2, "defaultDisplayMode", "ACCORDION",
                "defaultAccordionSingleOpen", true, "version", 0);
        MockHttpServletResponse saved = call(put("/api/admin/lessons/categories/" + id + "/settings"), ADMIN, change,
                200);
        assertThat((String) read(saved, "$.defaultDisplayMode")).isEqualTo("ACCORDION");
        assertThat((Integer) read(saved, "$.version")).isEqualTo(1);
        // a second save from the same old screen is refused
        call(put("/api/admin/lessons/categories/" + id + "/settings"), ADMIN, change, 409);
        // and values outside the rules are refused before anything is read
        call(put("/api/admin/lessons/categories/" + id + "/settings"), ADMIN, Map.of("enabled", true,
                "freeChapterCount", 51, "defaultDisplayMode", "SCROLL", "defaultAccordionSingleOpen", false,
                "version", 1), 400);
        call(put("/api/admin/lessons/categories/" + id + "/settings"), ADMIN, Map.of("enabled", true,
                "freeChapterCount", 1, "defaultDisplayMode", "GRID", "defaultAccordionSingleOpen", false,
                "version", 1), 400);
    }

    @Test
    void eachCategoryHasItsOwnLevels() throws Exception {
        UUID cambridge = category("chapter", "subject", "chapter", "subtopic");
        UUID school = category("unit", "grade", "unit");

        MockHttpServletResponse a = getAs("/api/admin/lessons/categories/" + cambridge + "/levels", ADMIN, 200);
        assertThat((List<String>) read(a, "$.levels[*].key")).containsExactly("subject", "chapter", "subtopic");
        assertThat((String) read(a, "$.chapterLevel")).isEqualTo("chapter");
        assertThat((List<Boolean>) read(a, "$.levels[*].holdsSections")).containsExactly(false, false, true);

        MockHttpServletResponse b = getAs("/api/admin/lessons/categories/" + school + "/levels", ADMIN, 200);
        assertThat((List<String>) read(b, "$.levels[*].key")).containsExactly("grade", "unit");
        // the deepest level can also be the chapter level
        assertThat((List<Boolean>) read(b, "$.levels[*].holdsDisplaySettings")).containsExactly(false, true);
        assertThat((List<Boolean>) read(b, "$.levels[*].holdsSections")).containsExactly(false, true);
    }

    @Test
    void levelRulesAreChecked() throws Exception {
        UUID id = category("chapter", "subject", "chapter", "subtopic");
        String path = "/api/admin/lessons/categories/" + id + "/levels";
        // the chapter level must be one of the levels
        call(put(path), ADMIN, Map.of("levels", List.of(level("a"), level("b")), "chapterLevel", "c"), 400);
        // keys are unique
        call(put(path), ADMIN, Map.of("levels", List.of(level("a"), level("a")), "chapterLevel", "a"), 400);
        // keys are web-safe
        call(put(path), ADMIN, Map.of("levels", List.of(level("Big Level")), "chapterLevel", "Big Level"), 400);
        // at most six levels
        call(put(path), ADMIN, Map.of("levels", List.of(level("a"), level("b"), level("c"), level("d"), level("e"),
                level("f"), level("g")), "chapterLevel", "a"), 400);
    }

    @Test
    void onceTheTreeHasItemsOnlyLevelNamesChange() throws Exception {
        UUID id = category("chapter", "subject", "chapter", "subtopic");
        node(id, null, "Biology");
        String path = "/api/admin/lessons/categories/" + id + "/levels";

        MockHttpServletResponse renamed = call(put(path), ADMIN, Map.of("levels", List.of(
                Map.of("key", "subject", "name", "Course", "pluralName", "Courses"),
                Map.of("key", "chapter", "name", "Chapter", "pluralName", "Chapters"),
                Map.of("key", "subtopic", "name", "Lesson", "pluralName", "Lessons")), "chapterLevel", "chapter"), 200);
        assertThat((List<String>) read(renamed, "$.levels[*].name")).containsExactly("Course", "Chapter", "Lesson");
        assertThat((Boolean) read(renamed, "$.inUse")).isTrue();

        // adding, removing or reordering levels, or moving the chapter level, would strand existing items
        call(put(path), ADMIN, Map.of("levels", List.of(level("subject"), level("chapter")), "chapterLevel", "chapter"),
                409);
        call(put(path), ADMIN, Map.of("levels", List.of(level("subject"), level("chapter"), level("subtopic")),
                "chapterLevel", "subject"), 409);
    }

    @Test
    void usageAndPurgeForCategoryDeletion() throws Exception {
        UUID id = category("chapter", "subject", "chapter", "subtopic");
        UUID subject = node(id, null, "Biology");
        node(id, subject, "Cell structure");
        state(subject, "PUBLISHED", 200);

        MockHttpServletResponse usage = getAs("/api/admin/lessons/categories/" + id + "/usage", ADMIN, 200);
        assertThat((Integer) read(usage, "$.nodes")).isEqualTo(2);
        assertThat((Integer) read(usage, "$.publishedNodes")).isEqualTo(1);
        // published lessons stop the category from being deleted
        call(post("/api/admin/lessons/categories/" + id + "/purge"), ADMIN, null, 409);

        state(subject, "HIDDEN", 200);
        MockHttpServletResponse purged = call(post("/api/admin/lessons/categories/" + id + "/purge"), ADMIN, null, 200);
        assertThat((Integer) read(purged, "$.nodes")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM learning_node", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM node_type", Integer.class)).isZero();
        // safe to repeat; the audit log keeps the record
        call(post("/api/admin/lessons/categories/" + id + "/purge"), ADMIN, null, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_event WHERE action = 'LEARNING_CATEGORY_PURGED'"
                + " AND target_id = ?", Integer.class, id.toString())).isEqualTo(1);
    }

    @Test
    void theAdminListShowsCounts() throws Exception {
        UUID id = category("chapter", "subject", "chapter", "subtopic");
        node(id, null, "Biology");
        MockHttpServletResponse list = getAs("/api/admin/lessons/categories", ADMIN, 200);
        assertThat((List<String>) read(list, "$[*].categoryId")).containsExactly(id.toString());
        assertThat((List<Integer>) read(list, "$[*].levels")).containsExactly(3);
        assertThat((List<Integer>) read(list, "$[*].nodes")).containsExactly(1);
    }

    private static Map<String, String> level(String key) {
        return Map.of("key", key, "name", key, "pluralName", key + "s");
    }
}
