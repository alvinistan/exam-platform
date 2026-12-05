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
    }
}
