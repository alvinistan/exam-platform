package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Learning Phase 5: a subtopic's page for students, and the access rules (DESIGN §4): published only, signed in, the
 * first chapter of each subject free, others by plan, and locked whenever the plan can't be checked.
 */
class SubtopicPageTests extends ContentTestSupport {

    UUID category;
    UUID biology;
    UUID cells;
    UUID molecules;
    UUID microscopes;
    UUID organelles;
    UUID foodTests;

    /** Biology › Cell structure (free) › Microscopes, Organelles; Biology › Molecules (paid) › Food tests. */
    void tree() throws Exception {
        category = category("chapter", "subject", "chapter", "subtopic");
        biology = node(category, null, "Biology");
        cells = node(category, biology, "Cell structure");
        molecules = node(category, biology, "Biological molecules");
        microscopes = node(category, cells, "Microscopes");
        organelles = node(category, cells, "Organelles");
        foodTests = node(category, molecules, "Food tests");
        for (UUID n : List.of(biology, cells, molecules, microscopes, organelles, foodTests)) {
            state(n, "PUBLISHED", 200);
        }
        String learn = sectionId("learn");
        topic(microscopes, learn, "Core Explanation", "How light microscopes work.");
        topic(microscopes, learn, "Key Concepts", null);
        topic(foodTests, learn, "Benedict's test", "Reducing sugars.");
    }

    @Test
    void aFreeChapterOpensForAnySignedInStudentWithoutAskingAboutPlans() throws Exception {
        tree();
        MockHttpServletResponse r = getAs(page(microscopes), STUDENT, 200);
        assertThat(this.<String>read(r, "$.access")).isEqualTo("OPEN");
        assertThat(this.<Boolean>read(r, "$.chapter.free")).isTrue();
        assertThat(this.<List<String>>read(r, "$.path[*].title")).containsExactly("Biology", "Cell structure");
        assertThat(this.<List<String>>read(r, "$.sections[*].name")).hasSize(9).startsWith("Learn", "Memory Booster");
        assertThat(this.<List<String>>read(r, "$.sections[0].topics[*].title")).containsExactly("Core Explanation",
                "Key Concepts");
        assertThat(this.<String>read(r, "$.sections[0].topics[0].description")).isEqualTo("How light microscopes work.");
        assertThat(this.<String>read(r, "$.display.mode")).isEqualTo("SCROLL");
        assertThat((Object) read(r, "$.previous")).isNull();
        assertThat(this.<String>read(r, "$.next.title")).isEqualTo("Organelles");
        assertThat(DECISIONS.get()).isZero();

        // previous / next run across chapters in reading order
        MockHttpServletResponse second = getAs(page(organelles), STUDENT, 200);
        assertThat(this.<String>read(second, "$.next.title")).isEqualTo("Food tests");
        assertThat(this.<String>read(second, "$.next.chapterId")).isEqualTo(molecules.toString());
    }

    @Test
    void aPaidChapterOpensOnlyWithAPlanAndShowsTitlesOnlyWhenLocked() throws Exception {
        tree();
        MockHttpServletResponse locked = getAs(page(foodTests), STUDENT, 200);
        assertThat(this.<String>read(locked, "$.access")).isEqualTo("LOCKED");
        assertThat(this.<String>read(locked, "$.reason")).isEqualTo("NO_PLAN");
        assertThat(this.<String>read(locked, "$.sections[0].topics[0].title")).isEqualTo("Benedict's test");
        assertThat((Object) read(locked, "$.sections[0].topics[0].description")).isNull();
        assertThat(this.<Boolean>read(getAs("/api/lessons/categories/" + category + "/access", STUDENT, 200),
                "$.paidChapters")).isFalse();

        PLANS.put(category, Set.of(STUDENT_ID));
        MockHttpServletResponse open = getAs(page(foodTests), STUDENT, 200);
        assertThat(this.<String>read(open, "$.access")).isEqualTo("OPEN");
        assertThat(this.<String>read(open, "$.sections[0].topics[0].description")).isEqualTo("Reducing sugars.");
        assertThat(this.<Boolean>read(getAs("/api/lessons/categories/" + category + "/access", STUDENT, 200),
                "$.paidChapters")).isTrue();

        // asked every time: the plan ending locks the next page; a failed check locks too
        PLANS.clear();
        assertThat(this.<String>read(getAs(page(foodTests), STUDENT, 200), "$.access")).isEqualTo("LOCKED");
        PLANS.put(category, Set.of(STUDENT_ID));
        subscriptionDown = true;
        MockHttpServletResponse down = getAs(page(foodTests), STUDENT, 200);
        assertThat(this.<String>read(down, "$.access")).isEqualTo("LOCKED");
        assertThat(this.<String>read(down, "$.reason")).isEqualTo("UNAVAILABLE");

        // a chapter marked always free opens without a plan
        subscriptionDown = false;
        PLANS.clear();
        update(molecules, Map.of("freeOverride", true), 200);
        assertThat(this.<String>read(getAs(page(foodTests), STUDENT, 200), "$.access")).isEqualTo("OPEN");
    }

    @Test
    void onlyPublishedSubtopicsOfAnEnabledCategoryAreServedToSignedInStudents() throws Exception {
        tree();
        getAs(page(microscopes), null, 401);
        getAs(page(cells), STUDENT, 404); // a chapter isn't a subtopic page
        getAs(page(UUID.randomUUID()), STUDENT, 404);
        state(organelles, "HIDDEN", 200);
        getAs(page(organelles), STUDENT, 404);
        state(cells, "DRAFT", 200); // an unpublished chapter hides everything inside it
        getAs(page(microscopes), STUDENT, 404);
        state(cells, "PUBLISHED", 200);
        int version = jdbc.queryForObject("SELECT version FROM category_learning WHERE category_id = ?", Integer.class,
                category);
        call(put("/api/admin/lessons/categories/" + category + "/settings"), ADMIN, Map.of("enabled", false,
                "freeChapterCount", 1, "defaultDisplayMode", "SCROLL", "defaultAccordionSingleOpen", false,
                "version", version), 200);
        getAs(page(microscopes), STUDENT, 404);
        getAs("/api/lessons/categories/" + category + "/access", STUDENT, 404);
        getAs("/api/lessons/categories/" + category + "/access", null, 401);
    }

    @Test
    void sectionsAndTopicsFollowOverridesAndVisibility() throws Exception {
        tree();
        String memory = sectionId("memory-booster");
        String learn = sectionId("learn");
        // the chapter hides Memory Booster and renames Learn; one topic is for admins only
        call(put("/api/admin/lessons/nodes/" + cells + "/section-overrides"), ADMIN, Map.of("overrides", List.of(
                Map.of("sectionId", memory, "enabled", false), Map.of("sectionId", learn, "name", "Core learning"))), 200);
        String key = jdbc.queryForObject("SELECT id::text FROM section_topic WHERE title = 'Key Concepts'", String.class);
        call(put("/api/admin/lessons/topics/" + key), ADMIN, Map.of("title", "Key Concepts", "studentVisible", false,
                "version", 0), 200);
        // an admins-only section isn't shown either
        String calc = sectionId("calculation-master");
        call(put("/api/admin/lessons/sections/" + calc), ADMIN, Map.of("name", "Calculation Master", "iconKey",
                "calculator", "studentVisible", false, "version", 0), 200);
        // the chapter uses Accordion, one open at a time, Core learning open first
        call(put("/api/admin/lessons/nodes/" + cells + "/display"), ADMIN, Map.of("mode", "ACCORDION",
                "accordionSingleOpen", true, "defaultExpandedSectionId", learn, "configVersion", 0), 200);

        MockHttpServletResponse r = getAs(page(microscopes), STUDENT, 200);
        List<String> names = read(r, "$.sections[*].name");
        assertThat(names).hasSize(7).startsWith("Core learning").doesNotContain("Memory Booster", "Calculation Master");
        assertThat(this.<List<String>>read(r, "$.sections[0].topics[*].title")).containsExactly("Core Explanation");
        assertThat(this.<String>read(r, "$.display.mode")).isEqualTo("ACCORDION");
        assertThat(this.<Boolean>read(r, "$.display.accordionSingleOpen")).isTrue();
        assertThat(this.<String>read(r, "$.display.defaultExpandedSectionId")).isEqualTo(learn);
        // the chapter page carries the layout too
        assertThat(this.<String>read(getAs("/api/lessons/chapters/" + cells, null, 200), "$.display.mode"))
                .isEqualTo("ACCORDION");
    }

    @Test
    void anAdminPreviewsDraftsWithoutAnAccessCheck() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID subject = node(c, null, "Biology");
        node(c, subject, "Free chapter");
        UUID paid = node(c, subject, "Paid chapter");
        UUID draft = node(c, paid, "Draft subtopic");
        MockHttpServletResponse r = getAs("/api/admin/lessons/nodes/" + draft + "/preview", ADMIN, 200);
        assertThat(this.<Boolean>read(r, "$.preview")).isTrue();
        assertThat(this.<String>read(r, "$.access")).isEqualTo("OPEN");
        assertThat(this.<List<Object>>read(r, "$.sections")).hasSize(9);
        assertThat(DECISIONS.get()).isZero();
        getAs("/api/admin/lessons/nodes/" + paid + "/preview", ADMIN, 400);
        getAs("/api/admin/lessons/nodes/" + draft + "/preview", STUDENT, 403);
        getAs(page(draft), STUDENT, 404);
    }

    // ---- helpers

    private static String page(UUID nodeId) {
        return "/api/lessons/subtopics/" + nodeId;
    }

    private String sectionId(String key) {
        return jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = ?",
                String.class, category, key);
    }

    private void topic(UUID nodeId, String sectionId, String title, String description) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("sectionId", sectionId);
        body.put("title", title);
        body.put("description", description);
        call(post("/api/admin/lessons/nodes/" + nodeId + "/topics"), ADMIN, body, 201);
    }
}
