package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** Learning Phase 2: what students and visitors see of the lesson trees. */
class LessonCatalogTests extends ContentTestSupport {

    @Test
    void onlyCategoriesWithPublishedLessonsAreListed() throws Exception {
        UUID empty = category("chapter", "subject", "chapter", "subtopic");
        UUID drafts = category("chapter", "subject", "chapter", "subtopic");
        node(drafts, null, "Biology");
        UUID live = category("chapter", "subject", "chapter", "subtopic");
        state(node(live, null, "Biology"), "PUBLISHED", 200);
        UUID turnedOff = category("chapter", "subject", "chapter", "subtopic");
        state(node(turnedOff, null, "Physics"), "PUBLISHED", 200);
        call(put("/api/admin/lessons/categories/" + turnedOff + "/settings"), ADMIN, Map.of("enabled", false,
                "freeChapterCount", 1, "defaultDisplayMode", "SCROLL", "defaultAccordionSingleOpen", false,
                "version", 0), 200);

        // visitors can see the list (no token), like the exam catalogue
        MockHttpServletResponse list = getAs("/api/lessons/categories", null, 200);
        assertThat((List<String>) read(list, "$[*].categoryId")).containsExactly(live.toString());
        getAs("/api/lessons/categories/" + empty, null, 200);
        getAs("/api/lessons/categories/" + turnedOff, null, 404);
        getAs("/api/lessons/categories/" + UUID.randomUUID(), null, 404);
    }

    @Test
    void theTreeShowsPublishedItemsDownToTheChapters() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID molecules = node(c, biology, "Biological molecules");
        UUID draftChapter = node(c, biology, "Enzymes");
        UUID micro = node(c, cells, "Microscopes");
        UUID physics = node(c, null, "Physics");
        UUID motion = node(c, physics, "Motion");
        for (UUID n : List.of(biology, cells, molecules, micro, physics, motion)) {
            state(n, "PUBLISHED", 200);
        }
        state(physics, "HIDDEN", 200); // its published chapter disappears with it

        MockHttpServletResponse tree = getAs("/api/lessons/categories/" + c, null, 200);
        assertThat((List<String>) read(tree, "$.nodes[*].title"))
                .containsExactly("Biology", "Cell structure", "Biological molecules");
        assertThat((List<String>) read(tree, "$.levels[*].key")).containsExactly("subject", "chapter", "subtopic");
        String body = tree.getContentAsString();
        assertThat(body).doesNotContain("Enzymes", "Microscopes", "Physics", "state", "freeOverride", "version");
        assertThat(draftChapter).isNotNull();
    }

    @Test
    void theFirstChapterOfEachSubjectIsFree() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID b1 = node(c, biology, "B1");
        UUID b2 = node(c, biology, "B2");
        UUID b3 = node(c, biology, "B3");
        UUID chemistry = node(c, null, "Chemistry");
        UUID c1 = node(c, chemistry, "C1");
        UUID c2 = node(c, chemistry, "C2");
        for (UUID n : List.of(biology, b1, b2, b3, chemistry, c1, c2)) {
            state(n, "PUBLISHED", 200);
        }
        assertThat(free(c)).containsExactly(null, true, false, false, null, true, false);

        // the count is per category; an unpublished first chapter passes its free place to the next one
        state(b1, "DRAFT", 200);
        assertThat(free(c)).containsExactly(null, true, false, null, true, false);
        // a chapter can be marked free or paid by hand
        update(b3, Map.of("freeOverride", true), 200);
        update(b2, Map.of("freeOverride", false), 200);
        assertThat(free(c)).containsExactly(null, false, true, null, true, false);
    }

    @Test
    void aChapterPageShowsItsPathAndPublishedContents() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID s1 = node(c, cells, "Microscopes");
        UUID s2 = node(c, cells, "Magnification");
        node(c, cells, "Draft subtopic");
        for (UUID n : List.of(biology, cells, s1, s2)) {
            state(n, "PUBLISHED", 200);
        }
        MockHttpServletResponse page = getAs("/api/lessons/chapters/" + cells, null, 200);
        assertThat((List<String>) read(page, "$.path[*].title")).containsExactly("Biology");
        assertThat((String) read(page, "$.chapter.title")).isEqualTo("Cell structure");
        assertThat((Boolean) read(page, "$.chapter.free")).isTrue();
        assertThat((List<String>) read(page, "$.nodes[*].title")).containsExactly("Microscopes", "Magnification");

        // only chapters have pages; unpublished ones don't exist for students
        getAs("/api/lessons/chapters/" + biology, null, 404);
        getAs("/api/lessons/chapters/" + s1, null, 404);
        state(biology, "HIDDEN", 200);
        getAs("/api/lessons/chapters/" + cells, null, 404);
    }

    @Test
    void aCategoryWithOtherLevelsWorksTheSameWay() throws Exception {
        // a school category with Grade → Unit, where the unit is both the chapter and the section level
        UUID school = category("unit", "grade", "unit");
        UUID grade10 = node(school, null, "Grade 10");
        UUID unit1 = node(school, grade10, "Unit 1: Living things");
        UUID unit2 = node(school, grade10, "Unit 2: Matter");
        for (UUID n : List.of(grade10, unit1, unit2)) {
            state(n, "PUBLISHED", 200);
        }
        MockHttpServletResponse tree = getAs("/api/lessons/categories/" + school, null, 200);
        assertThat((List<String>) read(tree, "$.levels[*].name")).containsExactly("Grade", "Unit");
        assertThat((List<Boolean>) read(tree, "$.nodes[*].free")).containsExactly(null, true, false);
        MockHttpServletResponse page = getAs("/api/lessons/chapters/" + unit1, null, 200);
        assertThat((List<?>) read(page, "$.nodes")).isEmpty();
    }

    private List<Boolean> free(UUID categoryId) throws Exception {
        return read(getAs("/api/lessons/categories/" + categoryId, null, 200), "$.nodes[*].free");
    }
}
