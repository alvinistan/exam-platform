package com.leenex.exam.knowledge.lessons;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The approved knowledge a lesson request may use (DESIGN §5.3 step 3). Only the category's own ACTIVE package is
 * read, never another category's. Records come in this order:
 * <ol>
 * <li>the subtopic's own records, in source order;</li>
 * <li>for wider scopes, records linked to them: WITHIN_CHAPTER adds within-chapter links and prerequisites in the
 * same chapter, CROSS_CHAPTER adds those of any chapter, SYLLABUS_SYNTHESIS also follows a second link.</li>
 * </ol>
 * An AS request drops A Level records and every link that touches one. Each record is quoted from its master file
 * (the row at its source line, then the reference lines it names), at most 12 records and 12,000 characters.
 */
@Component
public class LessonEvidence {

    public static final int MAX_UNITS = 12;
    public static final int MAX_CHARS = 12_000;
    static final int ROW_CHARS = 2_500;
    static final int REF_CHARS = 300;
    static final int MAX_REFS = 4;

    public record Unit(String id, String title, String level, String chapterId, String subtopicId,
                       List<String> objectives, String text) {

        /** The block the model sees. The text is package data, quoted; it can't close the block early. */
        String block() {
            return "<evidence id=\"" + attr(id) + "\" title=\"" + attr(title) + "\" level=\"" + attr(level)
                    + "\" objectives=\"" + attr(String.join(", ", objectives)) + "\">\n" + text + "\n</evidence>";
        }
    }

    /**
     * @param units              the records the model sees, in order
     * @param subtopicObjectives the subtopic's own objective ids; a reply may claim only these
     * @param levels             the qualification level of every record of the package that the units' links reach,
     *                           so a reply citing an A Level record in an AS request can be named
     */
    public record Evidence(UUID packageId, String code, String version, List<Unit> units, int chars,
                           List<String> subtopicObjectives, Map<String, String> levels) {

        public List<String> ids() {
            return units.stream().map(Unit::id).toList();
        }

        public String blocks() {
            return String.join("\n\n", units.stream().map(Unit::block).toList());
        }
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public LessonEvidence(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private record Row(String id, String title, String level, String chapterId, String subtopicId, String masterPath,
                       int sourceLine, String record) {
    }

    /** Empty when the category has no active package that holds this subtopic. */
    public Optional<Evidence> build(UUID categoryId, String subtopicExternalId, String scope, String qualification) {
        if (subtopicExternalId == null || subtopicExternalId.isBlank()) {
            return Optional.empty();
        }
        record Pkg(UUID id, String code, String version) {
        }
        Optional<Pkg> pkg = jdbc.sql("""
                        SELECT p.id, p.code, p.version FROM knowledge_package p
                         WHERE p.category_id = :c AND p.status = 'ACTIVE'
                           AND EXISTS (SELECT 1 FROM knowledge_unit u WHERE u.package_id = p.id AND u.subtopic_id = :s)
                         ORDER BY p.activated_at DESC NULLS LAST LIMIT 1""")
                .param("c", categoryId).param("s", subtopicExternalId)
                .query((rs, i) -> new Pkg(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))).optional();
        if (pkg.isEmpty()) {
            return Optional.empty();
        }
        UUID p = pkg.get().id();
        boolean asOnly = "AS".equals(qualification);
        List<Row> own = rows(p, "u.subtopic_id = :s", Map.of("s", subtopicExternalId));
        Map<String, Row> chosen = new LinkedHashMap<>();
        own.stream().filter(r -> !asOnly || "AS".equals(r.level())).forEach(r -> chosen.put(r.id(), r));
        String chapter = own.isEmpty() ? null : own.getFirst().chapterId();
        Map<String, String> levels = new HashMap<>();
        own.forEach(r -> levels.put(r.id(), r.level()));

        if (!"TARGET_SUBTOPIC".equals(scope) && !chosen.isEmpty()) {
            Set<String> kinds = "WITHIN_CHAPTER".equals(scope) ? Set.of("WITHIN_CHAPTER", "PREREQUISITE")
                    : Set.of("WITHIN_CHAPTER", "CROSS_CHAPTER", "PREREQUISITE");
            int hops = "SYLLABUS_SYNTHESIS".equals(scope) ? 2 : 1;
            Set<String> frontier = new LinkedHashSet<>(chosen.keySet());
            for (int hop = 0; hop < hops && !frontier.isEmpty(); hop++) {
                List<Row> found = linked(p, frontier, kinds);
                frontier = new LinkedHashSet<>();
                for (Row r : found) {
                    levels.put(r.id(), r.level());
                    boolean levelOk = !asOnly || "AS".equals(r.level());
                    boolean chapterOk = !"WITHIN_CHAPTER".equals(scope) || r.chapterId().equals(chapter);
                    if (levelOk && chapterOk && !chosen.containsKey(r.id())) {
                        chosen.put(r.id(), r);
                        frontier.add(r.id());
                    }
                }
            }
        }

        Map<String, List<String>> objectives = objectives(p, chosen.keySet());
        Map<String, String[]> files = new HashMap<>();
        List<Unit> units = new ArrayList<>();
        int chars = 0;
        for (Row r : chosen.values()) {
            if (units.size() >= MAX_UNITS) {
                break;
            }
            String[] lines = files.computeIfAbsent(r.masterPath(), path -> jdbc.sql(
                            "SELECT content FROM package_file WHERE package_id = :p AND path = :path")
                    .param("p", p).param("path", path).query(String.class).optional().orElse("").split("\n", -1));
            Unit u = new Unit(r.id(), r.title(), r.level(), r.chapterId(), r.subtopicId(),
                    objectives.getOrDefault(r.id(), List.of()), text(r, lines));
            int size = u.block().length() + 2;
            if (chars + size > MAX_CHARS) {
                int room = MAX_CHARS - chars - (size - u.text().length()) - 2;
                if (!units.isEmpty() || room < 200) {
                    break;
                }
                u = new Unit(u.id(), u.title(), u.level(), u.chapterId(), u.subtopicId(), u.objectives(),
                        u.text().substring(0, room - 1) + "…");
                size = u.block().length() + 2;
            }
            units.add(u);
            chars += size;
        }
        List<String> subtopicObjectives = jdbc.sql("""
                        SELECT DISTINCT o.objective_id FROM knowledge_unit_objective o
                          JOIN knowledge_unit u ON u.package_id = o.package_id AND u.knowledge_id = o.knowledge_id
                         WHERE u.package_id = :p AND u.subtopic_id = :s ORDER BY 1""")
                .param("p", p).param("s", subtopicExternalId).query(String.class).list();
        return Optional.of(new Evidence(p, pkg.get().code(), pkg.get().version(), List.copyOf(units),
                Math.min(chars, MAX_CHARS), subtopicObjectives, Map.copyOf(levels)));
    }

    /** The qualification level of every record of a package, by id (for checking a reply's citations). */
    public Map<String, String> levels(UUID packageId) {
        Map<String, String> out = new HashMap<>();
        if (packageId != null) {
            jdbc.sql("SELECT knowledge_id, qualification_level FROM knowledge_unit WHERE package_id = :p")
                    .param("p", packageId).query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2))).list()
                    .forEach(e -> out.put(e.getKey(), e.getValue()));
        }
        return out;
    }

    private List<Row> rows(UUID packageId, String where, Map<String, ?> params) {
        return jdbc.sql("""
                        SELECT u.knowledge_id, u.concept_title, u.qualification_level, u.chapter_id, u.subtopic_id,
                               u.master_path, u.source_line, u.record::text AS record
                          FROM knowledge_unit u WHERE u.package_id = :p AND """ + " " + where + " ORDER BY u.source_line, u.knowledge_id")
                .param("p", packageId).params(params)
                .query((rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getInt(7), rs.getString(8)))
                .list();
    }

    /** Records linked to {@code ids} (either direction) by links of these kinds; mandatory prerequisites first. */
    private List<Row> linked(UUID packageId, Set<String> ids, Set<String> kinds) {
        List<String> other = jdbc.sql("""
                        SELECT other FROM (
                          SELECT l.to_id AS other, l.mandatory, l.kind FROM knowledge_link l
                           WHERE l.package_id = :p AND l.from_id = ANY(:ids) AND l.kind = ANY(:kinds)
                          UNION ALL
                          SELECT l.from_id, l.mandatory, l.kind FROM knowledge_link l
                           WHERE l.package_id = :p AND l.to_id = ANY(:ids) AND l.kind = ANY(:kinds)) x
                         WHERE other <> ALL(:ids)
                         GROUP BY other
                         ORDER BY bool_or(mandatory) DESC, min(CASE kind WHEN 'PREREQUISITE' THEN 0
                                  WHEN 'WITHIN_CHAPTER' THEN 1 ELSE 2 END), other""")
                .param("p", packageId).param("ids", ids.toArray(String[]::new))
                .param("kinds", kinds.toArray(String[]::new)).query(String.class).list();
        if (other.isEmpty()) {
            return List.of();
        }
        Map<String, Row> byId = new HashMap<>();
        rows(packageId, "u.knowledge_id = ANY(:ids)", Map.of("ids", other.toArray(String[]::new)))
                .forEach(r -> byId.put(r.id(), r));
        return other.stream().map(byId::get).filter(java.util.Objects::nonNull).toList();
    }

    private Map<String, List<String>> objectives(UUID packageId, Set<String> ids) {
        Map<String, List<String>> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        SELECT knowledge_id, objective_id FROM knowledge_unit_objective
                         WHERE package_id = :p AND knowledge_id = ANY(:ids) ORDER BY knowledge_id, objective_id""")
                .param("p", packageId).param("ids", ids.toArray(String[]::new))
                .query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2))).list()
                .forEach(e -> out.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return out;
    }

    /** The master row at the record's source line, then up to four reference lines it names. */
    private String text(Row r, String[] lines) {
        String row = line(lines, r.sourceLine());
        StringBuilder out = new StringBuilder(cut(row, ROW_CHARS));
        JsonNode refs = json.readTree(r.record()).path("chapter_reference_lines");
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : refs.properties()) {
            if (parts.size() >= MAX_REFS || !e.getValue().isIntegralNumber()) {
                continue;
            }
            String ref = line(lines, e.getValue().asInt());
            if (!ref.isBlank()) {
                parts.add(cut(ref, REF_CHARS));
            }
        }
        if (!parts.isEmpty()) {
            out.append("\nReferences:\n").append(String.join("\n", parts));
        }
        return out.toString().replace("<evidence", "‹evidence").replace("</evidence", "‹/evidence");
    }

    private static String line(String[] lines, int n) {
        return n >= 1 && n <= lines.length ? lines[n - 1].strip() : "";
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static String attr(String s) {
        return s == null ? "" : s.replace("\"", "'").replace("<", "‹").replace(">", "›").replace("\n", " ");
    }
}
