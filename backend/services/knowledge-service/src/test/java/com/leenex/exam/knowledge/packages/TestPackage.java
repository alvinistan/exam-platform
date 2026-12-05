package com.leenex.exam.knowledge.packages;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A small knowledge package shaped like the Cambridge 9700 handover (two chapters, three subtopics, four records, one
 * link of each kind, two syllabus outcomes), built in memory. Tests change it before {@link #zip()} to break one rule
 * at a time; {@link #zip()} recomputes every hash unless a file was tampered with afterwards.
 */
public final class TestPackage {

    static final JsonMapper JSON = JsonMapper.shared();
    static final String ROOT = "HANDOVER_TEST/";

    public final ObjectNode registry = JSON.createObjectNode();
    public final ObjectNode manifest = JSON.createObjectNode();
    public final ObjectNode cross = JSON.createObjectNode();
    public final ObjectNode prerequisites = JSON.createObjectNode();
    public final ObjectNode policy = JSON.createObjectNode();
    public final ObjectNode schema = JSON.createObjectNode();
    public final Map<String, String> files = new LinkedHashMap<>();
    /** Applied after hashing: a file whose bytes no longer match the recorded SHA-256. */
    public final Map<String, String> tampered = new LinkedHashMap<>();
    /** Extra raw zip entries, for unsafe-path tests. */
    public final Map<String, String> rawEntries = new LinkedHashMap<>();
    public String coverage = """
            syllabus_objective_id,chapter_id,subtopic_ids,knowledge_ids,qualification_level,coverage_status,verification_status,review_evidence
            1.1.1,C01,C01-S01,C01-S01-K001;C01-S01-K002,AS,VERIFICATION_PENDING,MAPPED,"checked, twice"
            2.1.1,C02,C02-S01,C02-S01-K001,AS,VERIFICATION_PENDING,MAPPED,
            """;

    public TestPackage() {
        files.put("CHAPTER_MASTERS/C01_master.md", """
                # C01 · Cell structure
                | C01-S01-LU001 | **Prepare a temporary mount.** Produce a flat, clearly visible mount. |
                | C01-S01-LU002 | **Bring the specimen into view.** Locate and centre the target at low power. |
                | C01-S02-LU001 | **Calculate magnification.** Use image size divided by actual size. |
                """);
        files.put("CHAPTER_MASTERS/C02_master.md", """
                # C02 · Biological molecules
                | C02-S01-LU001 | **Test for reducing sugars.** Heat with Benedict's solution. |
                """);
        files.put("CHAPTER_INDEXES/C01_index.json", "{\"chapter\": \"C01\"}");
        files.put("CHAPTER_INDEXES/C02_index.json", "{\"chapter\": \"C02\"}");
        files.put("START_HERE_DEVELOPERS.md", "# Start here\nImport in this order.\n");
        files.put("AUDIT_HISTORY/PRE_AUTH_QA.md", "# Old QA notes\n");
        files.put("PROMPTS/P01_Learn.md", "# P01 Learn\nCreate one Learn page.\n");
        files.put("PROMPTS/README.md", "Prompts folder\n");
        files.put("verify_handover.py", "print('PASS')\n");
        files.put("GLOBAL_KNOWLEDGE/KNOWLEDGE_ACCESS_PROTOCOL.md", "# Knowledge access protocol\n");

        registry.put("version", "1.1");
        registry.put("approval_status", "AUTHORIZED_FINAL");
        ArrayNode chapters = registry.putArray("chapters");
        chapter(chapters, "C01", "Cell structure");
        chapter(chapters, "C02", "Biological molecules");
        ObjectNode subtopics = registry.putObject("subtopics");
        subtopic(subtopics, "C01-S01", "Microscope images and biological drawings", 2);
        subtopic(subtopics, "C01-S02", "Magnification, resolution and measurement", 4);
        subtopic(subtopics, "C02-S01", "Food tests", 2);
        ArrayNode knowledge = registry.putArray("knowledge");
        unit(knowledge, "C01-S01-K001", "Prepare a temporary mount", "C01-S01-LU001", "CHAPTER_MASTERS/C01_master.md", 2, "AS", "1.1.1");
        unit(knowledge, "C01-S01-K002", "Bring the specimen into view", "C01-S01-LU002", "CHAPTER_MASTERS/C01_master.md", 3, "AS", "1.1.1");
        unit(knowledge, "C01-S02-K001", "Calculate magnification", "C01-S02-LU001", "CHAPTER_MASTERS/C01_master.md", 4, "A_LEVEL", "1.1.3");
        unit(knowledge, "C02-S01-K001", "Test for reducing sugars", "C02-S01-LU001", "CHAPTER_MASTERS/C02_master.md", 2, "AS", "2.1.1");
        ((ObjectNode) knowledge.get(1)).putArray("within_chapter_related_ids").add("C01-S01-K001");
        ((ObjectNode) knowledge.get(3)).putArray("prerequisite_knowledge_ids").add("C01-S01-K001");
        ObjectNode within = registry.putArray("within_chapter_relationships").addObject();
        within.put("relationship_id", "C01-R001");
        within.put("source_knowledge_id", "C01-S01-K001");
        within.put("target_knowledge_id", "C01-S01-K002");
        within.put("relationship_type", "SUPPORTS");
        within.put("scientific_basis", "A flat mount is needed before the specimen can be found.");
        within.put("approval_status", "AUTHORIZED_FINAL");
        registry.putObject("authorization").put("policy_version", "1.1");

        cross.put("version", "1.1");
        cross.put("authorization_status", "AUTHORIZED_FINAL");
        ObjectNode x = cross.putArray("relationships").addObject();
        x.put("relationship_id", "X-C02-S01-K001-CONTEXTUAL_EXTENSION_OF-C01-S01-K001");
        x.put("source_knowledge_id", "C02-S01-K001");
        x.put("target_knowledge_id", "C01-S01-K001");
        x.put("relationship_type", "CONTEXTUAL_EXTENSION_OF");
        x.put("scientific_basis", "Food tests use the same careful preparation.");

        prerequisites.put("version", "1.1");
        ObjectNode d = prerequisites.putArray("dependencies").addObject();
        d.put("prerequisite_knowledge_id", "C01-S01-K001");
        d.put("dependent_knowledge_id", "C02-S01-K001");
        d.put("dependency_type", "MANDATORY");
        d.put("eligible_for_mastery_gate", true);
        d.put("approval_status", "AUTHORIZED_FINAL");
        d.put("scientific_reason", "Preparing a sample comes first.");

        policy.put("policy_version", "1.1");
        policy.putArray("allowed_source_statuses").add("AUTHORIZED_FINAL").add("APPROVED");
        policy.putArray("denied_source_statuses").add("BLOCKED").add("PROVISIONAL_QA_PENDING");

        schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        schema.put("type", "object");
        schema.putArray("required").add("version").add("chapters").add("subtopics").add("knowledge");
        ObjectNode props = schema.putObject("properties");
        props.putObject("version").put("type", "string");
        props.putObject("chapters").put("type", "array").put("minItems", 1);
        ObjectNode items = props.putObject("knowledge").put("type", "array").putObject("items");
        items.putArray("required").add("knowledge_id").add("source_line");
        items.putObject("properties").putObject("knowledge_id").put("type", "string").put("pattern", "^C\\d{2}-S\\d{2}-K\\d{3}$");

        manifest.put("version", "1.1");
        manifest.put("date", "2026-12-02");
        manifest.putObject("syllabus").put("numbered_subject_outcomes", 2);
        manifest.putArray("chapters").add("C01").add("C02");
        ObjectNode totals = manifest.putObject("totals");
        totals.put("knowledge", 4);
        totals.put("subtopics", 3);
        totals.put("within_chapter_edges", 1);
        totals.put("cross_chapter_edges", 1);
        totals.putObject("prerequisite_types").put("MANDATORY", 1);
    }

    public TestPackage with(Consumer<TestPackage> change) {
        change.accept(this);
        return this;
    }

    public ObjectNode unit(int index) {
        return (ObjectNode) registry.get("knowledge").get(index);
    }

    public byte[] zip() {
        Map<String, String> out = new LinkedHashMap<>(files);
        out.put(PackageValidator.POLICY, JSON.writeValueAsString(policy));
        out.put(PackageValidator.SCHEMA, JSON.writeValueAsString(schema));
        out.put(PackageValidator.RELATIONSHIPS, JSON.writeValueAsString(cross));
        out.put(PackageValidator.PREREQUISITES, JSON.writeValueAsString(prerequisites));
        out.put(PackageValidator.COVERAGE, coverage);
        for (var c : registry.get("chapters")) {
            ObjectNode chapter = (ObjectNode) c;
            if (!chapter.has("master_sha256") || chapter.get("master_sha256").asString().isEmpty()) {
                chapter.put("master_sha256", sha(out.get(chapter.get("master_path").asString())));
                chapter.put("index_sha256", sha(out.get(chapter.get("index_path").asString())));
            }
        }
        String registryText = JSON.writeValueAsString(registry);
        out.put(PackageArchive.REGISTRY, registryText);
        if (!manifest.has("outputs")) {
            ArrayNode outputs = manifest.putArray("outputs");
            for (String path : new String[] {PackageArchive.REGISTRY, PackageValidator.RELATIONSHIPS,
                    PackageValidator.PREREQUISITES, PackageValidator.COVERAGE}) {
                outputs.addObject().put("path", path).put("sha256", sha(out.get(path)));
            }
        }
        out.put(PackageValidator.MANIFEST, JSON.writeValueAsString(manifest));
        out.putAll(tampered);
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream(); ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (var e : rawEntries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry(ROOT));
            zip.closeEntry();
            for (var e : out.entrySet()) {
                zip.putNextEntry(new ZipEntry(ROOT + e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sha(String text) {
        return text == null ? "0".repeat(64) : PackageValidator.sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void chapter(ArrayNode chapters, String id, String title) {
        ObjectNode c = chapters.addObject();
        c.put("chapter_id", id);
        c.put("title", title);
        c.put("master_version", "1.0");
        c.put("master_path", "CHAPTER_MASTERS/" + id + "_master.md");
        c.put("index_path", "CHAPTER_INDEXES/" + id + "_index.json");
        c.put("input_status", "AUTHORIZED_FINAL");
    }

    private static void subtopic(ObjectNode subtopics, String id, String title, int line) {
        ObjectNode s = subtopics.putObject(id);
        s.put("anchor", id.toLowerCase());
        s.put("line", line);
        s.put("title", title);
        s.put("approval_status", "AUTHORIZED_FINAL");
    }

    private static void unit(ArrayNode knowledge, String id, String title, String lu, String master, int line,
                             String level, String objective) {
        ObjectNode k = knowledge.addObject();
        k.put("knowledge_id", id);
        k.put("concept_title", title);
        k.put("primary_chapter_id", id.substring(0, 3));
        k.put("primary_subtopic_id", id.substring(0, 7));
        k.putArray("syllabus_objective_ids").add(objective);
        k.put("qualification_level", level);
        k.put("knowledge_classification", level.equals("AS") ? "AS_REQUIRED" : "A_LEVEL_ADDITIONAL_REQUIRED");
        k.put("authoritative_master_file", master);
        k.put("authoritative_master_version", "1.0");
        k.put("section_anchor", id.substring(0, 7).toLowerCase());
        k.put("source_line", line);
        k.put("source_learning_unit_id", lu);
        k.putArray("prerequisite_knowledge_ids");
        k.putArray("within_chapter_related_ids");
        k.putArray("cross_chapter_related_ids");
        k.put("verification_status", "ROW_ANCHORED_OWNER_AUTHORIZED");
        k.put("approval_status", "AUTHORIZED_FINAL");
        k.put("knowledge_version", "1.0");
    }
}
