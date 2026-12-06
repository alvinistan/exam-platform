package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** Learning Phase 5: each chapter's page layout, Scroll or Accordion (DESIGN §3.4). */
class DisplayTests extends ContentTestSupport {

    @Test
    void aChapterFollowsTheCategoryUntilItsOwnLayoutIsSaved() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID molecules = node(c, biology, "Biological molecules");

        MockHttpServletResponse before = getAs(display(cells), ADMIN, 200);
        assertThat((Object) read(before, "$.stored")).isNull();
        assertThat(this.<Integer>read(before, "$.configVersion")).isZero();
        assertThat(this.<String>read(before, "$.effective.mode")).isEqualTo("SCROLL");
        assertThat(this.<Integer>read(getAs(settings(c), ADMIN, 200), "$.inheritingChapters")).isEqualTo(2);

        String learn = sectionId(c, "learn");
        MockHttpServletResponse saved = save(cells, "ACCORDION", true, learn, 0, 200);
        assertThat(this.<Integer>read(saved, "$.configVersion")).isEqualTo(1);
        assertThat(this.<String>read(saved, "$.effective.mode")).isEqualTo("ACCORDION");
        assertThat(this.<Boolean>read(saved, "$.effective.accordionSingleOpen")).isTrue();
        assertThat(this.<String>read(saved, "$.effective.defaultExpandedSectionId")).isEqualTo(learn);
        save(cells, "ACCORDION", true, learn, 0, 409); // stale version
        assertThat(this.<Integer>read(getAs(settings(c), ADMIN, 200), "$.inheritingChapters")).isEqualTo(1);

        // changing the category default reaches only the chapter that follows it
        changeDefault(c, "ACCORDION");
        assertThat(this.<String>read(getAs(display(molecules), ADMIN, 200), "$.effective.mode")).isEqualTo("ACCORDION");
        save(cells, "SCROLL", null, null, 1, 200);
        changeDefault(c, "SCROLL");
        assertThat(this.<String>read(getAs(display(cells), ADMIN, 200), "$.effective.mode")).isEqualTo("SCROLL");
        assertThat(this.<String>read(getAs(display(molecules), ADMIN, 200), "$.effective.mode")).isEqualTo("SCROLL");

        // "Use category default" stores null and follows the category again
        MockHttpServletResponse inherit = save(cells, null, null, null, 2, 200);
        assertThat(this.<String>read(inherit, "$.stored.mode")).isNull();
        changeDefault(c, "ACCORDION");
        assertThat(this.<String>read(getAs(display(cells), ADMIN, 200), "$.effective.mode")).isEqualTo("ACCORDION");

        // reset removes the row
        MockHttpServletResponse reset = deleteAs(display(cells), ADMIN, 200);
        assertThat((Object) read(reset, "$.stored")).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM display_setting", Integer.class)).isZero();
    }

    @Test
    void layoutChoicesAreChecked() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID microscopes = node(c, cells, "Microscopes");
        String learn = sectionId(c, "learn");
        getAs(display(biology), ADMIN, 400); // only chapters have a layout
        getAs(display(microscopes), ADMIN, 400);
        getAs(display(UUID.randomUUID()), ADMIN, 404);
        save(cells, "GRID", null, null, 0, 400);
        save(cells, "SCROLL", null, learn, 0, 400); // an open section is for Accordion
        UUID other = category("chapter", "subject", "chapter", "subtopic");
        save(cells, "ACCORDION", null, UUID.fromString(sectionId(other, "learn")), 0, 400);

        // a section hidden in the chapter can't be the one open at first, and stops being it once hidden
        String memory = sectionId(c, "memory-booster");
        save(cells, "ACCORDION", false, memory, 0, 200);
        call(put("/api/admin/lessons/nodes/" + cells + "/section-overrides"), ADMIN, Map.of("overrides",
                List.of(Map.of("sectionId", memory, "enabled", false))), 200);
        save(cells, "ACCORDION", false, memory, 1, 400);
        getAs(display(cells), STUDENT, 403);
    }

    @Test
    void theLayoutTableLinksOnlyToItsChapterAndSection() {
        // presentation only: saving a layout can't reach documents, prompts, knowledge or versions (DESIGN §3.4)
        assertThat(jdbc.queryForList("""
                SELECT DISTINCT confrelid::regclass::text FROM pg_constraint
                 WHERE conrelid = 'display_setting'::regclass AND contype = 'f' ORDER BY 1""", String.class))
                .containsExactly("learning_node", "section_definition");
    }

    // ---- helpers

    private static String display(UUID nodeId) {
        return "/api/admin/lessons/nodes/" + nodeId + "/display";
    }

    private static String settings(UUID categoryId) {
        return "/api/admin/lessons/categories/" + categoryId + "/settings";
    }

    private String sectionId(UUID categoryId, String key) {
        return jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = ?",
                String.class, categoryId, key);
    }

    private MockHttpServletResponse save(UUID nodeId, String mode, Boolean single, Object open, int version,
                                         int expected) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("mode", mode);
        body.put("accordionSingleOpen", single);
        body.put("defaultExpandedSectionId", open == null ? null : open.toString());
        body.put("configVersion", version);
        return call(put(display(nodeId)), ADMIN, body, expected);
    }

    private void changeDefault(UUID categoryId, String mode) throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM category_learning WHERE category_id = ?", Integer.class,
                categoryId);
        call(put(settings(categoryId)), ADMIN, Map.of("enabled", true, "freeChapterCount", 1, "defaultDisplayMode", mode,
                "defaultAccordionSingleOpen", false, "version", version), 200);
    }
}
