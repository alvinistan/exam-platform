package com.leenex.exam.knowledge.packages;

import static org.assertj.core.api.Assertions.assertThat;

import com.leenex.exam.knowledge.KnowledgeTestSupport;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The real Cambridge Biology 9700 handover v1.1, when its zip is available (it isn't in the repository: set
 * CAMBRIDGE_PACKAGE to its path). Proves the import accepts the authoritative package exactly as delivered.
 */
@EnabledIfEnvironmentVariable(named = "CAMBRIDGE_PACKAGE", matches = ".+")
class CambridgePackageTests extends KnowledgeTestSupport {

    @Autowired
    PackageService packages;

    @Test
    void theAuthoritativeHandoverImportsAsDelivered() throws Exception {
        jdbc.update("DELETE FROM knowledge_package");
        byte[] zip = Files.readAllBytes(Path.of(System.getenv("CAMBRIDGE_PACKAGE")));
        UUID category = UUID.randomUUID();
        PackageService.Imported imported = packages.importPackage(category, "cambridge-biology-9700",
                "Cambridge Biology 9700", zip, UUID.randomUUID());
        assertThat(imported.report().path("passed").asBoolean()).as(imported.report().toString()).isTrue();
        assertThat(imported.summary().chapters()).isEqualTo(19);
        assertThat(imported.summary().subtopics()).isEqualTo(67);
        assertThat(imported.summary().knowledgeUnits()).isEqualTo(391);
        UUID id = imported.summary().id();
        assertThat(jdbc.queryForList("SELECT kind || '=' || count(*) FROM knowledge_link WHERE package_id = ? GROUP BY kind"
                + " ORDER BY kind", String.class, id))
                .containsExactly("CROSS_CHAPTER=62", "PREREQUISITE=223", "WITHIN_CHAPTER=202");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_link WHERE package_id = ? AND mandatory",
                Integer.class, id)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM syllabus_coverage WHERE package_id = ?", Integer.class, id))
                .isEqualTo(259);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_unit WHERE package_id = ? AND qualification_level = 'AS'",
                Integer.class, id)).isEqualTo(254);
        // AUDIT_HISTORY and other developer files are kept by hash only
        assertThat(jdbc.queryForObject("SELECT count(*) FROM package_file WHERE package_id = ? AND path LIKE 'AUDIT_HISTORY/%'"
                + " AND content IS NOT NULL", Integer.class, id)).isZero();
        PackageService.RecordView record = packages.record(category, "C01-S02-K001");
        assertThat(record.masterLine()).contains(record.unit().learningUnitId().substring(record.unit().learningUnitId()
                .lastIndexOf('-') + 1));
        assertThat(packages.treeItems(id)).hasSize(19 + 67);
        // and again: nothing changes
        assertThat(packages.importPackage(category, "cambridge-biology-9700", "Cambridge Biology 9700", zip,
                UUID.randomUUID()).created()).isFalse();

        // Learning Phase 6: its prompts. A lesson tree with the 67 subtopics, as content-service would answer it.
        jdbc.update("DELETE FROM lesson_generation_request");
        jdbc.update("DELETE FROM prompt");
        StringBuilder nodes = new StringBuilder("{\"id\": \"" + UUID.randomUUID() + "\", \"parentId\": null, \"depth\": 0,"
                + " \"title\": \"Biology\", \"externalId\": null}");
        for (String subtopic : jdbc.queryForList("SELECT subtopic_id FROM package_subtopic WHERE package_id = ?",
                String.class, id)) {
            nodes.append(", {\"id\": \"").append(UUID.randomUUID()).append("\", \"parentId\": null, \"depth\": 2,"
                    + " \"title\": \"").append(subtopic).append("\", \"externalId\": \"").append(subtopic).append("\"}");
        }
        String tree = "{\"levels\": [{\"depth\": 0, \"holdsDisplaySettings\": false}, {\"depth\": 1,"
                + " \"holdsDisplaySettings\": true}, {\"depth\": 2, \"holdsSections\": true}], \"nodes\": [" + nodes + "]}";
        com.leenex.exam.knowledge.FakeCatalog.answerLessons(r -> r.path().endsWith("/tree")
                ? new com.leenex.exam.knowledge.FakeCatalog.Reply(200, tree)
                : r.path().endsWith("/sections") ? new com.leenex.exam.knowledge.FakeCatalog.Reply(200,
                        "{\"sections\": [{\"key\": \"learn\"}, {\"key\": \"memory-booster\"}]}") : null);
        com.leenex.exam.knowledge.prompts.PromptImport.Report prompts = promptImport.importPrompts(id, "Bearer t",
                UUID.randomUUID());
        assertThat(prompts.skipped()).isEmpty();
        assertThat(prompts.created()).isEqualTo(1 + 27); // the P01 Learn prompt and the 27 P02 prompts
        assertThat(prompts.briefsCreated()).isEqualTo(67);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM prompt WHERE key = 'memory-booster-page' AND NOT enabled",
                Integer.class)).isEqualTo(27);
        assertThat(jdbc.queryForObject("""
                SELECT v.system_instruction FROM prompt p JOIN prompt_version v ON v.id = p.current_version_id
                 WHERE p.key = 'learn-page'""", String.class))
                .startsWith("Create one complete Cambridge Biology 9700 P01 · Learn page");
        assertThat(jdbc.queryForObject("SELECT text FROM prompt_brief WHERE node_external_id = 'C01-S02'", String.class))
                .contains("graticule");
        assertThat(promptImport.importPrompts(id, "Bearer t", UUID.randomUUID()).unchanged()).isEqualTo(28);
        com.leenex.exam.knowledge.FakeCatalog.reset();

        // Learning Phase 8: the evidence a lesson request would quote, read from the real masters
        var own = evidence.build(category, "C01-S01", "TARGET_SUBTOPIC", "AS").orElseThrow();
        assertThat(own.units()).isNotEmpty().hasSizeLessThanOrEqualTo(12);
        assertThat(own.units()).allSatisfy(u -> assertThat(u.subtopicId()).isEqualTo("C01-S01"));
        assertThat(own.units().getFirst().id()).isEqualTo("C01-S01-K001");
        assertThat(own.units().getFirst().text()).contains("Prepare a temporary mount").contains("References:");
        assertThat(own.chars()).isLessThanOrEqualTo(12_000);
        assertThat(own.blocks()).startsWith("<evidence id=\"C01-S01-K001\"");
        var wide = evidence.build(category, "C01-S01", "SYLLABUS_SYNTHESIS", "AS").orElseThrow();
        assertThat(wide.units()).allSatisfy(u -> assertThat(u.level()).isEqualTo("AS"));
        assertThat(wide.chars()).isLessThanOrEqualTo(12_000);
        // A Level evidence only when asked for: an AS request leaves the A Level records out
        long aLevel = jdbc.queryForObject("SELECT count(*) FROM knowledge_unit WHERE package_id = ?::uuid"
                + " AND qualification_level = 'A_LEVEL'", Long.class, id);
        assertThat(aLevel).isPositive();
    }

    @Autowired
    com.leenex.exam.knowledge.prompts.PromptImport promptImport;

    @Autowired
    com.leenex.exam.knowledge.lessons.LessonEvidence evidence;
}
