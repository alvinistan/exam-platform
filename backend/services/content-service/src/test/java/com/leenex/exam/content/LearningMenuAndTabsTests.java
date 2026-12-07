package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Owner request, 7 Dec 2026: the navbar's Learning menu lists each section of a category, and a chapter's pages can show
 * one section at a time from tabs (the TABS layout, the default from V7).
 */
class LearningMenuAndTabsTests extends ContentTestSupport {

    private String sectionId(UUID category, String key) {
        return jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = ?",
                String.class, category, key);
    }

    @Test
    void theCategoryListCarriesTheSectionsStudentsSeeInOrder() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        state(node(c, null, "Biology"), "PUBLISHED", 200);
        String calc = sectionId(c, "calculation-master");
        // an admins-only section stays out of the menu
        call(put("/api/admin/lessons/sections/" + calc), ADMIN, Map.of("name", "Calculation Master", "iconKey",
                "calculator", "studentVisible", false, "version", 0), 200);

        MockHttpServletResponse r = getAs("/api/lessons/categories", null, 200);
        List<String> keys = read(r, "$[?(@.categoryId == '" + c + "')].sections[*].key");
        assertThat(keys).startsWith("learn", "memory-booster", "dont-confuse", "image-challenge")
                .doesNotContain("calculation-master").hasSize(8);
        assertThat(this.<List<String>>read(r, "$[?(@.categoryId == '" + c + "')].sections[0].name"))
                .containsExactly("Learn");
    }

    @Test
    void aChapterCanShowOneSectionAtATimeWithTheChosenTabFirst() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID subject = node(c, null, "Biology");
        UUID cells = node(c, subject, "Cell structure");
        UUID page = node(c, cells, "Microscopes");
        for (UUID n : List.of(subject, cells, page)) {
            state(n, "PUBLISHED", 200);
        }
        String memory = sectionId(c, "memory-booster");
        call(put("/api/admin/lessons/nodes/" + cells + "/display"), ADMIN, Map.of("mode", "TABS",
                "accordionSingleOpen", false, "defaultExpandedSectionId", memory, "configVersion", 0), 200);

        MockHttpServletResponse r = getAs("/api/lessons/subtopics/" + page, STUDENT, 200);
        assertThat(this.<String>read(r, "$.display.mode")).isEqualTo("TABS");
        assertThat(this.<String>read(r, "$.display.defaultExpandedSectionId")).isEqualTo(memory);

        // Scroll shows every section, so it has no section open at first
        MockHttpServletResponse refused = call(put("/api/admin/lessons/nodes/" + cells + "/display"), ADMIN,
                Map.of("mode", "SCROLL", "accordionSingleOpen", false, "defaultExpandedSectionId", memory,
                        "configVersion", 1), 400);
        assertThat(refused.getContentAsString()).contains("Accordion and Tabs only");
        // an unknown layout is refused
        call(put("/api/admin/lessons/nodes/" + cells + "/display"), ADMIN, Map.of("mode", "CAROUSEL",
                "accordionSingleOpen", false, "configVersion", 1), 400);
    }

    @Test
    void tabsIsTheDefaultLayoutForNewCategories() throws Exception {
        String columnDefault = jdbc.queryForObject("""
                SELECT column_default FROM information_schema.columns
                 WHERE table_name = 'category_learning' AND column_name = 'default_display_mode'""", String.class);
        assertThat(columnDefault).contains("TABS");
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        call(put("/api/admin/lessons/categories/" + c + "/settings"), ADMIN, Map.of("enabled", true,
                "freeChapterCount", 1, "defaultDisplayMode", "TABS", "defaultAccordionSingleOpen", false, "version", 0),
                200);
        assertThat(jdbc.queryForObject("SELECT default_display_mode FROM category_learning WHERE category_id = ?",
                String.class, c)).isEqualTo("TABS");
    }
}
