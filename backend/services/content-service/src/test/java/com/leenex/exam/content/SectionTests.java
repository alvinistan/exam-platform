package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.leenex.exam.content.sections.SectionCatalog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/** Learning Phase 4: a category's sections and their overrides on tree items (DESIGN §3.3). */
class SectionTests extends ContentTestSupport {

    private static final List<String> DEFAULTS = List.of("Learn", "Memory Booster", "Don't Confuse", "Image Challenge",
            "Calculation Master", "Practical Master", "Active Recall", "Exam Practice", "Mistake Revision");

    @Test
    void aNewCategoryGetsItsOwnCopyOfTheNineDefaultSections() throws Exception {
        UUID cambridge = category("chapter", "subject", "chapter", "subtopic");
        UUID school = category("unit", "grade", "unit");
        MockHttpServletResponse r = getAs(sections(cambridge), ADMIN, 200);
        assertThat(this.<List<String>>read(r, "$.sections[*].name")).containsExactlyElementsOf(DEFAULTS);
        assertThat(this.<List<String>>read(r, "$.missingDefaults")).isEmpty();
        assertThat(this.<List<Object>>read(r, "$.blockTypes")).hasSize(11);
        assertThat(this.<List<String>>read(r, "$.sections[0].contentTypes")).hasSize(11);

        // renaming one category's section leaves the other's and the templates alone
        renameFirst(cambridge, "Explain");
        assertThat(this.<String>read(getAs(sections(school), ADMIN, 200), "$.sections[0].name")).isEqualTo("Learn");
        assertThat(jdbc.queryForObject("SELECT name FROM section_definition WHERE category_id IS NULL AND key = 'learn'",
                String.class)).isEqualTo("Learn");
        getAs(sections(UUID.randomUUID()), ADMIN, 404);
        getAs(sections(cambridge), STUDENT, 403);
    }

    @Test
    void theAdminRenamesReordersTurnsOffDeletesAndAddsSections() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        MockHttpServletResponse created = call(post(sections(c)), ADMIN, Map.of("name", "Case Studies",
                "iconKey", "microscope", "contentTypes", List.of("paragraph", "image", "heading")), 201);
        assertThat(this.<String>read(created, "$.key")).isEqualTo("case-studies");
        assertThat(this.<Integer>read(created, "$.position")).isEqualTo(9);
        // kept in the catalogue's order
        assertThat(this.<List<String>>read(created, "$.contentTypes")).containsExactly("heading", "paragraph", "image");
        call(post(sections(c)), ADMIN, Map.of("name", "Case studies", "key", "case-studies"), 409);

        String id = read(created, "$.id");
        Map<String, Object> edit = new HashMap<>(Map.of("name", "Case Studies in Biology", "iconKey", "microscope",
                "enabled", false, "studentVisible", false, "version", 0));
        MockHttpServletResponse updated = call(put("/api/admin/lessons/sections/" + id), ADMIN, edit, 200);
        assertThat(this.<Boolean>read(updated, "$.enabled")).isFalse();
        assertThat(this.<Boolean>read(updated, "$.studentVisible")).isFalse();
        call(put("/api/admin/lessons/sections/" + id), ADMIN, edit, 409); // stale version
        edit.put("version", 1);
        edit.put("key", "other-key");
        call(put("/api/admin/lessons/sections/" + id), ADMIN, edit, 400); // the key names the prompts

        // move it to the front
        List<String> ids = new ArrayList<>(read(getAs(sections(c), ADMIN, 200), "$.sections[*].id"));
        ids.remove(id);
        ids.addFirst(id);
        MockHttpServletResponse order = call(put(sections(c) + "/order"), ADMIN, Map.of("sectionIds", ids), 200);
        assertThat(this.<String>read(order, "$.sections[0].key")).isEqualTo("case-studies");
        call(put(sections(c) + "/order"), ADMIN, Map.of("sectionIds", ids.subList(1, ids.size())), 409);

        // delete a default; it shows as missing and can be added back at the end
        String memory = sectionId(c, "memory-booster");
        deleteAs("/api/admin/lessons/sections/" + memory, ADMIN, 204);
        MockHttpServletResponse after = getAs(sections(c), ADMIN, 200);
        assertThat(this.<List<String>>read(after, "$.missingDefaults")).containsExactly("memory-booster");
        assertThat(this.<List<Integer>>read(after, "$.sections[*].position")).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8);
        MockHttpServletResponse restored = call(post(sections(c) + "/defaults"), ADMIN, null, 200);
        assertThat(this.<String>read(restored, "$.sections[9].key")).isEqualTo("memory-booster");
        assertThat(this.<List<String>>read(restored, "$.missingDefaults")).isEmpty();
    }

    @Test
    void sectionSettingsAreChecked() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        call(post(sections(c)), ADMIN, Map.of("name", "X", "iconKey", "skull"), 400);
        call(post(sections(c)), ADMIN, Map.of("name", "X", "contentTypes", List.of("script")), 400);
        call(post(sections(c)), ADMIN, Map.of("name", "X", "contentTypes", List.of()), 400);
        call(post(sections(c)), ADMIN, Map.of("name", "X", "key", "Not A Key"), 400);
        call(post(sections(c)), ADMIN, Map.of("name", " "), 400);
        for (int i = 9; i < SectionCatalog.MAX_SECTIONS; i++) {
            call(post(sections(c)), ADMIN, Map.of("name", "Extra " + i), 201);
        }
        call(post(sections(c)), ADMIN, Map.of("name", "One too many"), 409);
    }

    @Test
    void anItemsSectionsComeFromTheNearestOverride() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID microscopes = node(c, cells, "Microscopes");
        String learn = sectionId(c, "learn");
        String memory = sectionId(c, "memory-booster");
        String calc = sectionId(c, "calculation-master");

        // the subject turns off Memory Booster and Calculation Master; the chapter turns Memory Booster back on
        overrides(biology, List.of(Map.of("sectionId", memory, "enabled", false), Map.of("sectionId", calc,
                "enabled", false)), 200);
        overrides(cells, List.of(Map.of("sectionId", memory, "enabled", true),
                Map.of("sectionId", learn, "position", 20)), 200);
        // the subtopic renames Learn
        overrides(microscopes, List.of(Map.of("sectionId", learn, "name", "Core learning")), 200);

        JsonNode item = json.readTree(getAs("/api/admin/lessons/nodes/" + microscopes + "/sections", ADMIN, 200)
                .getContentAsString());
        assertThat(item.get("holdsSections").asBoolean()).isTrue();
        JsonNode first = item.get("sections").get(0);
        assertThat(first.get("key").asString()).isEqualTo("memory-booster");
        assertThat(first.get("effective").get("enabled").asBoolean()).isTrue();
        assertThat(first.get("inheritedFrom").asString()).isEqualTo("Cell structure");
        JsonNode lastSection = item.get("sections").get(8);
        assertThat(lastSection.get("key").asString()).isEqualTo("learn"); // moved to the end by the chapter
        assertThat(lastSection.get("effective").get("name").asString()).isEqualTo("Core learning");
        assertThat(lastSection.get("inherited").get("name").asString()).isEqualTo("Learn");
        JsonNode calcSection = find(item, "calculation-master");
        assertThat(calcSection.get("effective").get("enabled").asBoolean()).isFalse();
        assertThat(calcSection.get("inheritedFrom").asString()).isEqualTo("Biology");

        // a section the category turns off stays off, whatever the overrides say
        overrides(microscopes, List.of(Map.of("sectionId", learn, "name", "Core learning"),
                Map.of("sectionId", calc, "enabled", true)), 200);
        assertThat(find(read(microscopes), "calculation-master").get("effective").get("enabled").asBoolean()).isTrue();
        turnOff(c, calc);
        assertThat(find(read(microscopes), "calculation-master").get("effective").get("enabled").asBoolean()).isFalse();
    }

    @Test
    void overridesEqualToWhatIsInheritedAreNotStored() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        String learn = sectionId(c, "learn");
        overrides(biology, List.of(Map.of("sectionId", learn, "enabled", true, "name", "Learn", "position", 0)), 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM section_override", Integer.class)).isZero();
        overrides(biology, List.of(Map.of("sectionId", learn, "name", "Explain")), 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM section_override", Integer.class)).isOne();
        // saving an empty list clears the item's overrides
        overrides(biology, List.of(), 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM section_override", Integer.class)).isZero();

        UUID other = category("chapter", "subject", "chapter", "subtopic");
        overrides(biology, List.of(Map.of("sectionId", sectionId(other, "learn"), "enabled", false)), 400);
        overrides(biology, List.of(Map.of("sectionId", learn, "enabled", false), Map.of("sectionId", learn,
                "enabled", true)), 400);
        overrides(biology, List.of(Map.of("sectionId", learn, "name", "  ")), 400);
        overrides(UUID.randomUUID(), List.of(), 404);
    }

    @Test
    void theBlockListMatchesTheSharedFile() throws Exception {
        JsonNode file = json.readTree(Files.readString(Path.of("../../../contracts/lesson-blocks.json")));
        List<String> keys = new ArrayList<>();
        file.get("blocks").forEach(b -> keys.add(b.get("key").asString()));
        assertThat(keys).containsExactlyElementsOf(SectionCatalog.BLOCK_TYPES.stream().map(SectionCatalog.Option::key)
                .toList());
        String check = jdbc.queryForObject("""
                SELECT pg_get_constraintdef(oid) FROM pg_constraint
                 WHERE conrelid = 'section_definition'::regclass AND pg_get_constraintdef(oid) LIKE '%content_types%'""",
                String.class);
        keys.forEach(k -> assertThat(check).contains("'" + k + "'"));
    }

    // ---- helpers

    private static String sections(UUID categoryId) {
        return "/api/admin/lessons/categories/" + categoryId + "/sections";
    }

    private String sectionId(UUID categoryId, String key) {
        return jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = ?",
                String.class, categoryId, key);
    }

    private void renameFirst(UUID categoryId, String name) throws Exception {
        String id = sectionId(categoryId, "learn");
        call(put("/api/admin/lessons/sections/" + id), ADMIN, Map.of("name", name, "version", 0), 200);
    }

    private void turnOff(UUID categoryId, String sectionId) throws Exception {
        Map<String, Object> row = jdbc.queryForMap("SELECT name, icon_key, version FROM section_definition WHERE id = ?::uuid",
                sectionId);
        call(put("/api/admin/lessons/sections/" + sectionId), ADMIN, Map.of("name", row.get("name"), "iconKey",
                row.get("icon_key"), "enabled", false, "version", row.get("version")), 200);
    }

    private void overrides(UUID nodeId, List<Map<String, Object>> list, int expected) throws Exception {
        call(put("/api/admin/lessons/nodes/" + nodeId + "/section-overrides"), ADMIN, Map.of("overrides", list),
                expected);
    }

    private JsonNode read(UUID nodeId) throws Exception {
        return json.readTree(getAs("/api/admin/lessons/nodes/" + nodeId + "/sections", ADMIN, 200).getContentAsString());
    }

    private static JsonNode find(JsonNode item, String key) {
        for (JsonNode s : item.get("sections")) {
            if (s.get("key").asString().equals(key)) {
                return s;
            }
        }
        throw new AssertionError("no section " + key);
    }
}
