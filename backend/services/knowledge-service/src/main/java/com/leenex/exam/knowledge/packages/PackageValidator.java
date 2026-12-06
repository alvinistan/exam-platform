package com.leenex.exam.knowledge.packages;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks a knowledge package before anything is stored (ADR-022 §2). The checks re-implement the handover's own
 * {@code verify_handover.py} (counts, master and index hashes, manifest hashes, approval statuses, source anchors) and
 * add the registry's JSON Schema, unique ids and references that point inside the package. Expected counts come from
 * the package's manifest, never from code, so another package with other numbers works the same way.
 */
@Component
public class PackageValidator {

    public static final String POLICY = "P00_AUTHORIZATION_POLICY.json";
    public static final String MANIFEST = "GLOBAL_KNOWLEDGE/GLOBAL_KNOWLEDGE_MANIFEST.json";
    public static final String SCHEMA = "GLOBAL_KNOWLEDGE/GLOBAL_KNOWLEDGE_SCHEMA.json";
    public static final String RELATIONSHIPS = "GLOBAL_KNOWLEDGE/CROSS_CHAPTER_RELATIONSHIPS.json";
    public static final String PREREQUISITES = "GLOBAL_KNOWLEDGE/PREREQUISITE_MAP.json";
    public static final String COVERAGE = "GLOBAL_KNOWLEDGE/GLOBAL_SYLLABUS_COVERAGE.csv";
    private static final List<String> REQUIRED = List.of(POLICY, PackageArchive.REGISTRY, MANIFEST, SCHEMA,
            RELATIONSHIPS, PREREQUISITES, COVERAGE);
    private static final int MAX_PROBLEMS = 50;

    /** One check with what failed (at most {@value #MAX_PROBLEMS} lines; {@code problemCount} has the full number). */
    public record Check(String id, String title, boolean passed, int problemCount, List<String> problems) {
    }

    public record Report(boolean passed, String version, Map<String, Integer> counts, List<Check> checks) {
    }

    public record Chapter(String chapterId, String title, String masterPath, String masterVersion, String masterSha256,
                          String inputStatus) {
    }

    public record Subtopic(String subtopicId, String chapterId, String title, String anchor, Integer line,
                           String approvalStatus) {
    }

    public record Unit(String knowledgeId, String chapterId, String subtopicId, String conceptTitle,
                       String qualificationLevel, String classification, String approvalStatus,
                       String verificationStatus, String masterPath, int sourceLine, String learningUnitId,
                       String sectionAnchor, String knowledgeVersion, List<String> objectives, JsonNode record) {
    }

    public record Link(String linkId, String kind, String fromId, String toId, String relation, boolean mandatory,
                       String approvalStatus, String rationale, JsonNode record) {
    }

    public record Coverage(String objectiveId, String chapterId, List<String> subtopicIds, List<String> knowledgeIds,
                           String qualificationLevel, String coverageStatus, String verificationStatus,
                           Map<String, String> record) {
    }

    /** Everything the importer stores; null in {@link Result} when a check failed. */
    public record Parsed(String version, String manifestSha256, JsonNode policy, List<Chapter> chapters,
                         List<Subtopic> subtopics, List<Unit> units, List<Link> links, List<Coverage> coverage) {
    }

    public record Result(Report report, Parsed parsed) {
    }

    private final JsonMapper json;

    public PackageValidator(JsonMapper json) {
        this.json = json;
    }

    public Result validate(PackageArchive archive) {
        List<Check> checks = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();

        List<String> missing = REQUIRED.stream().filter(p -> archive.bytes(p).isEmpty()).toList();
        Map<String, JsonNode> docs = new LinkedHashMap<>();
        for (String path : List.of(POLICY, PackageArchive.REGISTRY, MANIFEST, SCHEMA, RELATIONSHIPS, PREREQUISITES)) {
            archive.text(path).ifPresent(text -> {
                try {
                    docs.put(path, json.readTree(text));
                } catch (JacksonException e) {
                    docs.put(path, null);
                }
            });
        }
        List<String> unreadable = docs.entrySet().stream().filter(e -> e.getValue() == null).map(Map.Entry::getKey).toList();
        List<String> fileProblems = new ArrayList<>();
        missing.forEach(p -> fileProblems.add(p + " is missing."));
        unreadable.forEach(p -> fileProblems.add(p + " isn't valid JSON."));
        checks.add(check("FILES", "Required files are present and readable", fileProblems));
        if (!fileProblems.isEmpty()) {
            return new Result(new Report(false, null, counts, checks), null);
        }

        JsonNode policy = docs.get(POLICY);
        JsonNode registry = docs.get(PackageArchive.REGISTRY);
        JsonNode manifest = docs.get(MANIFEST);
        String version = registry.path("version").asString(manifest.path("version").asString(""));

        // 1. the registry's own JSON Schema (local references only: a schema must not make the server fetch URLs)
        List<String> schemaProblems = new ArrayList<>();
        JsonNode schema = docs.get(SCHEMA);
        if (hasRemoteRef(schema)) {
            schemaProblems.add("The schema refers to an outside address; only references inside the schema are allowed.");
        } else {
            try {
                Schema s = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema);
                for (Error e : s.validate(registry)) {
                    schemaProblems.add(e.getInstanceLocation() + ": " + e.getMessage());
                }
            } catch (RuntimeException e) {
                schemaProblems.add("The schema can't be used: " + e.getMessage());
            }
        }
        checks.add(check("SCHEMA", "The registry matches GLOBAL_KNOWLEDGE_SCHEMA.json", schemaProblems));

        // parse
        List<Chapter> chapters = new ArrayList<>();
        Map<String, String> indexPaths = new LinkedHashMap<>();
        Map<String, String> indexHashes = new LinkedHashMap<>();
        for (JsonNode c : registry.path("chapters")) {
            chapters.add(new Chapter(c.path("chapter_id").asString(), c.path("title").asString(c.path("chapter_id").asString()),
                    c.path("master_path").asString(), c.path("master_version").asString(""),
                    c.path("master_sha256").asString(""), c.path("input_status").asString("")));
            indexPaths.put(c.path("chapter_id").asString(), c.path("index_path").asString(null));
            indexHashes.put(c.path("chapter_id").asString(), c.path("index_sha256").asString(null));
        }
        List<Subtopic> subtopics = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : registry.path("subtopics").properties()) {
            JsonNode s = e.getValue();
            String chapterId = chapterOf(e.getKey());
            subtopics.add(new Subtopic(e.getKey(), chapterId, s.path("title").asString(e.getKey()),
                    s.path("anchor").asString(null), s.hasNonNull("line") ? s.path("line").asInt() : null,
                    s.path("approval_status").asString("")));
        }
        List<Unit> units = new ArrayList<>();
        for (JsonNode k : registry.path("knowledge")) {
            List<String> objectives = new ArrayList<>();
            k.path("syllabus_objective_ids").forEach(o -> objectives.add(o.asString()));
            units.add(new Unit(k.path("knowledge_id").asString(), k.path("primary_chapter_id").asString(),
                    k.path("primary_subtopic_id").asString(), k.path("concept_title").asString(""),
                    k.path("qualification_level").asString(""), k.path("knowledge_classification").asString(null),
                    k.path("approval_status").asString(""), k.path("verification_status").asString(null),
                    k.path("authoritative_master_file").asString(""), k.path("source_line").asInt(0),
                    k.path("source_learning_unit_id").asString(""), k.path("section_anchor").asString(null),
                    k.path("knowledge_version").asString(null), List.copyOf(new LinkedHashSet<>(objectives)), k));
        }
        List<Link> links = new ArrayList<>();
        for (JsonNode r : registry.path("within_chapter_relationships")) {
            links.add(new Link(r.path("relationship_id").asString(), "WITHIN_CHAPTER", r.path("source_knowledge_id").asString(),
                    r.path("target_knowledge_id").asString(), r.path("relationship_type").asString(""), false,
                    r.path("approval_status").asString(""), r.path("scientific_basis").asString(null), r));
        }
        for (JsonNode r : docs.get(RELATIONSHIPS).path("relationships")) {
            links.add(new Link(r.path("relationship_id").asString(), "CROSS_CHAPTER", r.path("source_knowledge_id").asString(),
                    r.path("target_knowledge_id").asString(), r.path("relationship_type").asString(""), false,
                    r.path("approval_status").asString(docs.get(RELATIONSHIPS).path("authorization_status").asString("")),
                    r.path("scientific_basis").asString(null), r));
        }
        for (JsonNode d : docs.get(PREREQUISITES).path("dependencies")) {
            String from = d.path("prerequisite_knowledge_id").asString();
            String to = d.path("dependent_knowledge_id").asString();
            String type = d.path("dependency_type").asString("");
            links.add(new Link(from + ">" + to, "PREREQUISITE", from, to, type,
                    "MANDATORY".equals(type) && d.path("eligible_for_mastery_gate").asBoolean(false),
                    d.path("approval_status").asString(""), d.path("scientific_reason").asString(null), d));
        }
        List<Coverage> coverage = new ArrayList<>();
        List<String> csvProblems = new ArrayList<>();
        List<Map<String, String>> rows = Csv.parse(archive.text(COVERAGE).orElse(""), csvProblems);
        for (Map<String, String> row : rows) {
            coverage.add(new Coverage(row.getOrDefault("syllabus_objective_id", ""), row.getOrDefault("chapter_id", ""),
                    split(row.get("subtopic_ids")), split(row.get("knowledge_ids")), row.get("qualification_level"),
                    row.get("coverage_status"), row.get("verification_status"), row));
        }

        counts.put("chapters", chapters.size());
        counts.put("subtopics", subtopics.size());
        counts.put("knowledge", units.size());
        counts.put("withinChapterLinks", (int) links.stream().filter(l -> l.kind().equals("WITHIN_CHAPTER")).count());
        counts.put("crossChapterLinks", (int) links.stream().filter(l -> l.kind().equals("CROSS_CHAPTER")).count());
        counts.put("prerequisites", (int) links.stream().filter(l -> l.kind().equals("PREREQUISITE")).count());
        counts.put("mandatoryPrerequisites", (int) links.stream().filter(Link::mandatory).count());
        counts.put("syllabusOutcomes", coverage.size());

        // 2. counts against the manifest
        List<String> countProblems = new ArrayList<>(csvProblems);
        JsonNode totals = manifest.path("totals");
        compare(countProblems, "chapters", manifest.path("chapters").isArray() ? manifest.path("chapters").size() : null,
                chapters.size());
        compare(countProblems, "subtopics", intOrNull(totals, "subtopics"), subtopics.size());
        compare(countProblems, "knowledge records", intOrNull(totals, "knowledge"), units.size());
        compare(countProblems, "within-chapter links", intOrNull(totals, "within_chapter_edges"),
                counts.get("withinChapterLinks"));
        compare(countProblems, "cross-chapter links", intOrNull(totals, "cross_chapter_edges"),
                counts.get("crossChapterLinks"));
        if (totals.path("prerequisite_types").isObject()) {
            int sum = 0;
            for (Map.Entry<String, JsonNode> e : totals.path("prerequisite_types").properties()) {
                sum += e.getValue().asInt();
            }
            compare(countProblems, "prerequisites", sum, counts.get("prerequisites"));
        }
        compare(countProblems, "syllabus outcomes", intOrNull(manifest.path("syllabus"), "numbered_subject_outcomes"),
                coverage.size());
        checks.add(check("COUNTS", "Counts match the manifest", countProblems));

        // 3. unique ids
        List<String> duplicates = new ArrayList<>();
        duplicates(duplicates, "chapter", chapters.stream().map(Chapter::chapterId).toList());
        duplicates(duplicates, "knowledge id", units.stream().map(Unit::knowledgeId).toList());
        duplicates(duplicates, "link", links.stream().map(l -> l.kind() + " " + l.linkId()).toList());
        duplicates(duplicates, "syllabus outcome", coverage.stream().map(Coverage::objectiveId).toList());
        checks.add(check("UNIQUE", "Ids are unique", duplicates));

        // 4. chapter master and index hashes (verify_handover.py)
        List<String> hashProblems = new ArrayList<>();
        for (Chapter c : chapters) {
            hash(archive, hashProblems, c.masterPath(), c.masterSha256(), c.chapterId() + " master");
            if (indexPaths.get(c.chapterId()) != null) {
                hash(archive, hashProblems, indexPaths.get(c.chapterId()), indexHashes.get(c.chapterId()),
                        c.chapterId() + " index");
            }
        }
        checks.add(check("HASHES", "Chapter masters and indexes match their SHA-256", hashProblems));

        // 5. manifest outputs (verify_handover.py)
        List<String> manifestProblems = new ArrayList<>();
        for (JsonNode out : manifest.path("outputs")) {
            hash(archive, manifestProblems, out.path("path").asString(""), out.path("sha256").asString(""), "manifest file");
        }
        checks.add(check("MANIFEST_HASHES", "Every file listed in the manifest matches its SHA-256", manifestProblems));

        // 6. approval statuses against the package's own policy
        Set<String> allowed = new HashSet<>();
        policy.path("allowed_source_statuses").forEach(s -> allowed.add(s.asString()));
        List<String> statusProblems = new ArrayList<>();
        if (allowed.isEmpty()) {
            statusProblems.add(POLICY + " lists no allowed source statuses.");
        }
        for (Unit u : units) {
            if (!allowed.contains(u.approvalStatus())) {
                statusProblems.add(u.knowledgeId() + " has status " + u.approvalStatus() + ", which the policy doesn't allow.");
            }
        }
        checks.add(check("STATUS", "Every record has a status the package policy allows", statusProblems));

        // 7. source anchors (verify_handover.py): the record's learning unit is on its source line
        List<String> anchorProblems = new ArrayList<>();
        Map<String, String[]> lines = new LinkedHashMap<>();
        for (Unit u : units) {
            String[] master = lines.computeIfAbsent(u.masterPath(),
                    p -> archive.text(p).map(t -> t.split("\n", -1)).orElse(null));
            String suffix = u.learningUnitId().substring(u.learningUnitId().lastIndexOf('-') + 1);
            if (master == null) {
                anchorProblems.add(u.knowledgeId() + ": master " + u.masterPath() + " is missing.");
            } else if (u.sourceLine() < 1 || u.sourceLine() > master.length) {
                anchorProblems.add(u.knowledgeId() + ": line " + u.sourceLine() + " is outside " + u.masterPath() + ".");
            } else if (suffix.isEmpty() || !master[u.sourceLine() - 1].contains(suffix)) {
                anchorProblems.add(u.knowledgeId() + ": line " + u.sourceLine() + " of " + u.masterPath()
                        + " doesn't hold " + u.learningUnitId() + ".");
            }
        }
        checks.add(check("ANCHORS", "Every record's source line holds its learning unit", anchorProblems));

        // 8. references stay inside the package
        List<String> refProblems = new ArrayList<>();
        Set<String> chapterIds = new HashSet<>(chapters.stream().map(Chapter::chapterId).toList());
        Set<String> subtopicIds = new HashSet<>(subtopics.stream().map(Subtopic::subtopicId).toList());
        Set<String> knowledgeIds = new HashSet<>(units.stream().map(Unit::knowledgeId).toList());
        for (Subtopic s : subtopics) {
            if (!chapterIds.contains(s.chapterId())) {
                refProblems.add("Subtopic " + s.subtopicId() + " belongs to no chapter of the package.");
            }
        }
        for (Unit u : units) {
            if (!subtopicIds.contains(u.subtopicId())) {
                refProblems.add(u.knowledgeId() + " points at subtopic " + u.subtopicId() + ", which isn't in the package.");
            }
            if (!chapterIds.contains(u.chapterId())) {
                refProblems.add(u.knowledgeId() + " points at chapter " + u.chapterId() + ", which isn't in the package.");
            }
            for (String field : List.of("prerequisite_knowledge_ids", "within_chapter_related_ids", "cross_chapter_related_ids")) {
                for (JsonNode id : u.record().path(field)) {
                    if (!knowledgeIds.contains(id.asString())) {
                        refProblems.add(u.knowledgeId() + " " + field + " names " + id.asString() + ", which isn't in the package.");
                    }
                }
            }
        }
        for (Link l : links) {
            for (String end : List.of(l.fromId(), l.toId())) {
                if (!knowledgeIds.contains(end)) {
                    refProblems.add("Link " + l.linkId() + " names " + end + ", which isn't in the package.");
                }
            }
            if (l.fromId().equals(l.toId())) {
                refProblems.add("Link " + l.linkId() + " points at itself.");
            }
        }
        for (Coverage c : coverage) {
            c.knowledgeIds().stream().filter(k -> !knowledgeIds.contains(k))
                    .forEach(k -> refProblems.add("Outcome " + c.objectiveId() + " names " + k + ", which isn't in the package."));
            c.subtopicIds().stream().filter(s -> !subtopicIds.contains(s))
                    .forEach(s -> refProblems.add("Outcome " + c.objectiveId() + " names subtopic " + s + ", which isn't in the package."));
        }
        checks.add(check("REFERENCES", "Every reference points inside the package", refProblems));

        boolean passed = checks.stream().allMatch(Check::passed);
        Report report = new Report(passed, version, counts, checks);
        if (!passed) {
            return new Result(report, null);
        }
        String manifestSha = sha256(archive.bytes(MANIFEST).orElseThrow());
        return new Result(report, new Parsed(version, manifestSha, policy, chapters, subtopics, units, links, coverage));
    }

    /** Where a file goes (DESIGN §5.1). History, QA, tests and developer documents are kept by hash only. */
    public static String role(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (path.startsWith("AUDIT_HISTORY/")) {
            return "RECORD_ONLY";
        }
        if (path.startsWith("CHAPTER_MASTERS/") && name.endsWith(".md")) {
            return "MASTER";
        }
        if (path.startsWith("CHAPTER_INDEXES/") && name.endsWith(".json")) {
            return "INDEX";
        }
        if (path.startsWith("PROMPTS/") && name.endsWith(".md") && !name.equalsIgnoreCase("README.md")) {
            return "PROMPT";
        }
        return switch (path) {
            case PackageArchive.REGISTRY -> "REGISTRY";
            case RELATIONSHIPS -> "RELATIONSHIPS";
            case PREREQUISITES -> "PREREQUISITES";
            case COVERAGE -> "COVERAGE";
            case "GLOBAL_KNOWLEDGE/GLOBAL_TERMINOLOGY.md" -> "TERMINOLOGY";
            case "GLOBAL_KNOWLEDGE/GLOBAL_CONCEPT_INDEX.md" -> "CONCEPT_INDEX";
            case POLICY -> "POLICY";
            case "GLOBAL_KNOWLEDGE/KNOWLEDGE_ACCESS_PROTOCOL.md" -> "PROTOCOL";
            case SCHEMA, "GLOBAL_KNOWLEDGE/CONTENT_METADATA_SCHEMA.json" -> "SCHEMA";
            case MANIFEST -> "MANIFEST";
            default -> "RECORD_ONLY";
        };
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final Pattern SUBTOPIC = Pattern.compile("^(.+?)-S\\d+$");

    private static String chapterOf(String subtopicId) {
        Matcher m = SUBTOPIC.matcher(subtopicId);
        return m.matches() ? m.group(1) : "";
    }

    private static void hash(PackageArchive archive, List<String> problems, String path, String expected, String what) {
        var bytes = archive.bytes(path);
        if (bytes.isEmpty()) {
            problems.add(what + " " + path + " is missing.");
        } else if (!sha256(bytes.get()).equalsIgnoreCase(expected == null ? "" : expected)) {
            problems.add(what + " " + path + " doesn't match its SHA-256.");
        }
    }

    private static void compare(List<String> problems, String what, Integer expected, int actual) {
        if (expected != null && expected != actual) {
            problems.add("The manifest says " + expected + " " + what + "; the package has " + actual + ".");
        }
    }

    private static Integer intOrNull(JsonNode node, String field) {
        return node.path(field).isNumber() ? node.path(field).asInt() : null;
    }

    private static void duplicates(List<String> problems, String what, List<String> ids) {
        Set<String> seen = new HashSet<>();
        for (String id : ids) {
            if (!seen.add(id)) {
                problems.add("The " + what + " " + id + " appears more than once.");
            }
        }
    }

    private static boolean hasRemoteRef(JsonNode node) {
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> e : node.properties()) {
                if ((e.getKey().equals("$ref") || e.getKey().equals("$dynamicRef")) && e.getValue().isString()
                        && !e.getValue().asString().startsWith("#")) {
                    return true;
                }
                if (hasRemoteRef(e.getValue())) {
                    return true;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                if (hasRemoteRef(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> split(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return List.of(value.split(";")).stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static Check check(String id, String title, List<String> problems) {
        return new Check(id, title, problems.isEmpty(), problems.size(),
                List.copyOf(problems.subList(0, Math.min(MAX_PROBLEMS, problems.size()))));
    }

    /** The coverage table: RFC 4180 CSV with a header row. */
    static final class Csv {

        private Csv() {
        }

        static List<Map<String, String>> parse(String text, List<String> problems) {
            List<List<String>> records = new ArrayList<>();
            List<String> row = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            boolean quoted = false;
            String s = text.startsWith("﻿") ? text.substring(1) : text;
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (quoted) {
                    if (ch == '"' && i + 1 < s.length() && s.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else if (ch == '"') {
                        quoted = false;
                    } else {
                        field.append(ch);
                    }
                } else if (ch == '"') {
                    quoted = true;
                } else if (ch == ',') {
                    row.add(field.toString());
                    field.setLength(0);
                } else if (ch == '\n' || ch == '\r') {
                    if (ch == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') {
                        i++;
                    }
                    row.add(field.toString());
                    field.setLength(0);
                    records.add(row);
                    row = new ArrayList<>();
                } else {
                    field.append(ch);
                }
            }
            if (field.length() > 0 || !row.isEmpty()) {
                row.add(field.toString());
                records.add(row);
            }
            records.removeIf(r -> r.size() == 1 && r.getFirst().isBlank());
            if (records.isEmpty()) {
                problems.add(COVERAGE + " is empty.");
                return List.of();
            }
            List<String> header = records.getFirst();
            List<Map<String, String>> out = new ArrayList<>();
            for (int r = 1; r < records.size(); r++) {
                List<String> values = records.get(r);
                if (values.size() != header.size()) {
                    problems.add(COVERAGE + " row " + (r + 1) + " has " + values.size() + " fields; the header has "
                            + header.size() + ".");
                    continue;
                }
                Map<String, String> map = new LinkedHashMap<>();
                for (int c = 0; c < header.size(); c++) {
                    map.put(header.get(c), values.get(c));
                }
                out.add(map);
            }
            return out;
        }
    }
}
