package com.leenex.exam.knowledge.packages;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Knowledge packages (ADR-022): checked, all-or-nothing import, versions with one active per category, and lookups that
 * only ever see the asking category's own active package.
 */
@Service
public class PackageService {

    private static final Logger log = LoggerFactory.getLogger(PackageService.class);
    public static final long MAX_UPLOAD = 50L * 1024 * 1024;

    public record Summary(UUID id, UUID categoryId, String code, String name, String version, String status,
                          int chapters, int subtopics, int knowledgeUnits, UUID importedBy, OffsetDateTime importedAt,
                          OffsetDateTime activatedAt) {
    }

    /** {@code created}: false when exactly this package (same version, same files) was already imported. */
    public record Imported(Summary summary, boolean created, JsonNode report) {
    }

    public record SubtopicView(String subtopicId, String title, int knowledgeUnits) {
    }

    public record ChapterView(String chapterId, String title, String masterVersion, List<SubtopicView> subtopics) {
    }

    public record Detail(Summary summary, JsonNode report, List<ChapterView> chapters, Map<String, Integer> files) {
    }

    public record UnitView(String knowledgeId, String chapterId, String subtopicId, String conceptTitle,
                           String qualificationLevel, String classification, String approvalStatus, String masterPath,
                           int sourceLine, String learningUnitId, List<String> objectives) {
    }

    public record LinkView(String kind, String relation, boolean mandatory, String direction, String otherId,
                           String otherTitle, String rationale) {
    }

    /** One record with the authoritative line it points at and its links. */
    public record RecordView(UUID packageId, String packageVersion, UnitView unit, String masterLine,
                             List<LinkView> links) {
    }

    /** An item for the lesson tree, chapters first, each subtopic after its chapter. */
    public record TreeItem(String externalId, String parentExternalId, String title) {
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final TransactionTemplate tx;
    private final PackageValidator validator;
    private final JsonMapper json;

    public PackageService(JdbcClient jdbc, JdbcTemplate template, TransactionTemplate tx, PackageValidator validator,
                          JsonMapper json) {
        this.jdbc = jdbc;
        this.template = template;
        this.tx = tx;
        this.validator = validator;
        this.json = json;
    }

    /**
     * Checks the zip and, when every check passes, stores it in one transaction as the category's active version of
     * {@code code}. A failed check stores nothing and answers with the report.
     */
    public Imported importPackage(UUID categoryId, String code, String name, byte[] zip, UUID actor) {
        if (zip.length > MAX_UPLOAD) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A package may be at most 50 MB.");
        }
        PackageArchive archive;
        try {
            archive = PackageArchive.read(zip);
        } catch (PackageArchive.Unreadable e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, e.getMessage());
        }
        PackageValidator.Result result = validator.validate(archive);
        JsonNode report = json.valueToTree(result.report());
        if (result.parsed() == null) {
            long failed = result.report().checks().stream().filter(c -> !c.passed()).count();
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "The package wasn't imported: " + failed + " of "
                    + result.report().checks().size() + " checks failed.", Map.of("report", report));
        }
        PackageValidator.Parsed p = result.parsed();
        try {
            return tx.execute(t -> store(categoryId, code, name, archive, p, report, actor));
        } catch (DuplicateKeyException e) {
            throw new ApiException(ProblemCode.CONFLICT, "This version of the package was imported at the same moment."
                    + " Reload to see it.");
        }
    }

    private Imported store(UUID categoryId, String code, String name, PackageArchive archive,
                           PackageValidator.Parsed p, JsonNode report, UUID actor) {
        Optional<Summary> existing = jdbc.sql(SELECT_SUMMARY + " WHERE code = :code AND version = :v")
                .param("code", code).param("v", p.version()).query(PackageService::summary).optional();
        if (existing.isPresent()) {
            Summary e = existing.get();
            String sha = jdbc.sql("SELECT manifest_sha256 FROM knowledge_package WHERE id = :id").param("id", e.id())
                    .query(String.class).single();
            if (!e.categoryId().equals(categoryId)) {
                throw new ApiException(ProblemCode.CONFLICT, "Version " + p.version() + " of “" + code
                        + "” belongs to another category. A package belongs to one category only.");
            }
            if (!sha.equals(p.manifestSha256())) {
                throw new ApiException(ProblemCode.CONFLICT, "Version " + p.version() + " of “" + code + "” is already"
                        + " imported with different files. A changed package needs a new version number.");
            }
            return new Imported(e, false, jdbc.sql("SELECT report FROM knowledge_package WHERE id = :id")
                    .param("id", e.id()).query((rs, i) -> json.readTree(rs.getString(1))).single());
        }

        jdbc.sql("UPDATE knowledge_package SET status = 'SUPERSEDED' WHERE category_id = :c AND code = :code"
                        + " AND status = 'ACTIVE'")
                .param("c", categoryId).param("code", code).update();
        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO knowledge_package (id, category_id, code, name, version, manifest_sha256, status, policy, report,
                                               chapters, subtopics, knowledge_units, imported_by)
                VALUES (:id, :c, :code, :name, :version, :sha, 'ACTIVE', CAST(:policy AS jsonb), CAST(:report AS jsonb),
                        :chapters, :subtopics, :units, :actor)""")
                .param("id", id).param("c", categoryId).param("code", code).param("name", name.strip())
                .param("version", p.version()).param("sha", p.manifestSha256())
                .param("policy", json.writeValueAsString(p.policy())).param("report", json.writeValueAsString(report))
                .param("chapters", p.chapters().size()).param("subtopics", p.subtopics().size())
                .param("units", p.units().size()).param("actor", actor).update();

        List<Object[]> files = new ArrayList<>();
        archive.files().forEach((path, bytes) -> {
            String role = PackageValidator.role(path);
            files.add(new Object[] {id, path, PackageValidator.sha256(bytes), bytes.length, role,
                    role.equals("RECORD_ONLY") ? null : new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
                            .replace("\0", "")});
        });
        template.batchUpdate("INSERT INTO package_file (package_id, path, sha256, size_bytes, role, content)"
                + " VALUES (?, ?, ?, ?, ?, ?)", files);

        List<Object[]> chapters = new ArrayList<>();
        for (int i = 0; i < p.chapters().size(); i++) {
            PackageValidator.Chapter c = p.chapters().get(i);
            chapters.add(new Object[] {id, c.chapterId(), c.title(), i, c.masterPath(), c.masterVersion(), c.masterSha256(),
                    c.inputStatus()});
        }
        template.batchUpdate("INSERT INTO package_chapter (package_id, chapter_id, title, position, master_path,"
                + " master_version, master_sha256, input_status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", chapters);

        List<Object[]> subtopics = new ArrayList<>();
        for (int i = 0; i < p.subtopics().size(); i++) {
            PackageValidator.Subtopic s = p.subtopics().get(i);
            subtopics.add(new Object[] {id, s.subtopicId(), s.chapterId(), s.title(), i, s.anchor(), s.line(),
                    s.approvalStatus()});
        }
        template.batchUpdate("INSERT INTO package_subtopic (package_id, subtopic_id, chapter_id, title, position, anchor,"
                + " line, approval_status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", subtopics);

        List<Object[]> units = new ArrayList<>();
        List<Object[]> objectives = new ArrayList<>();
        for (PackageValidator.Unit u : p.units()) {
            units.add(new Object[] {id, u.knowledgeId(), u.chapterId(), u.subtopicId(), u.conceptTitle(),
                    u.qualificationLevel(), u.classification(), u.approvalStatus(), u.verificationStatus(), u.masterPath(),
                    u.sourceLine(), u.learningUnitId(), u.sectionAnchor(), u.knowledgeVersion(),
                    json.writeValueAsString(u.record())});
            u.objectives().forEach(o -> objectives.add(new Object[] {id, u.knowledgeId(), o}));
        }
        template.batchUpdate("""
                INSERT INTO knowledge_unit (package_id, knowledge_id, chapter_id, subtopic_id, concept_title,
                       qualification_level, classification, approval_status, verification_status, master_path, source_line,
                       learning_unit_id, section_anchor, knowledge_version, record)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))""", units);
        template.batchUpdate("INSERT INTO knowledge_unit_objective (package_id, knowledge_id, objective_id)"
                + " VALUES (?, ?, ?)", objectives);

        List<Object[]> links = new ArrayList<>();
        for (PackageValidator.Link l : p.links()) {
            links.add(new Object[] {id, l.linkId(), l.kind(), l.fromId(), l.toId(), l.relation(), l.mandatory(),
                    l.approvalStatus(), l.rationale(), json.writeValueAsString(l.record())});
        }
        template.batchUpdate("""
                INSERT INTO knowledge_link (package_id, link_id, kind, from_id, to_id, relation, mandatory, approval_status,
                       rationale, record)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))""", links);

        template.batchUpdate("""
                INSERT INTO syllabus_coverage (package_id, objective_id, chapter_id, subtopic_ids, knowledge_ids,
                       qualification_level, coverage_status, verification_status, record)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))""", p.coverage(), p.coverage().size(), (ps, c) -> {
            ps.setObject(1, id);
            ps.setString(2, c.objectiveId());
            ps.setString(3, c.chapterId());
            ps.setArray(4, ps.getConnection().createArrayOf("text", c.subtopicIds().toArray()));
            ps.setArray(5, ps.getConnection().createArrayOf("text", c.knowledgeIds().toArray()));
            ps.setString(6, c.qualificationLevel());
            ps.setString(7, c.coverageStatus());
            ps.setString(8, c.verificationStatus());
            ps.setString(9, json.writeValueAsString(c.record()));
        });
        log.info("Knowledge package {} {} imported into category {} by {}: {} chapters, {} subtopics, {} records",
                code, p.version(), categoryId, actor, p.chapters().size(), p.subtopics().size(), p.units().size());
        return new Imported(summary(id), true, report);
    }

    public List<Summary> list(UUID categoryId) {
        return jdbc.sql(SELECT_SUMMARY + " WHERE category_id = :c ORDER BY code, imported_at DESC")
                .param("c", categoryId).query(PackageService::summary).list();
    }

    public Summary summary(UUID packageId) {
        return jdbc.sql(SELECT_SUMMARY + " WHERE id = :id").param("id", packageId).query(PackageService::summary)
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Package not found."));
    }

    public Detail detail(UUID packageId) {
        Summary s = summary(packageId);
        JsonNode report = jdbc.sql("SELECT report FROM knowledge_package WHERE id = :id").param("id", packageId)
                .query((rs, i) -> json.readTree(rs.getString(1))).single();
        record SubRow(String chapterId, SubtopicView view) {
        }
        List<SubRow> subs = jdbc.sql("""
                        SELECT s.chapter_id, s.subtopic_id, s.title,
                               (SELECT count(*) FROM knowledge_unit u
                                 WHERE u.package_id = s.package_id AND u.subtopic_id = s.subtopic_id) AS units
                          FROM package_subtopic s WHERE s.package_id = :id ORDER BY s.position""")
                .param("id", packageId)
                .query((rs, i) -> new SubRow(rs.getString("chapter_id"), new SubtopicView(rs.getString("subtopic_id"),
                        rs.getString("title"), rs.getInt("units"))))
                .list();
        List<ChapterView> chapters = jdbc.sql("SELECT chapter_id, title, master_version FROM package_chapter"
                        + " WHERE package_id = :id ORDER BY position")
                .param("id", packageId)
                .query((rs, i) -> new ChapterView(rs.getString(1), rs.getString(2), rs.getString(3), List.of()))
                .list().stream()
                .map(c -> new ChapterView(c.chapterId(), c.title(), c.masterVersion(), subs.stream()
                        .filter(r -> r.chapterId().equals(c.chapterId())).map(SubRow::view).toList()))
                .toList();
        Map<String, Integer> files = new LinkedHashMap<>();
        jdbc.sql("SELECT role, count(*) FROM package_file WHERE package_id = :id GROUP BY role ORDER BY role")
                .param("id", packageId).query((rs, i) -> files.put(rs.getString(1), rs.getInt(2))).list();
        return new Detail(s, report, chapters, files);
    }

    public List<UnitView> units(UUID packageId, String subtopicId) {
        summary(packageId);
        return jdbc.sql(SELECT_UNIT + " WHERE u.package_id = :p AND u.subtopic_id = :s ORDER BY u.knowledge_id")
                .param("p", packageId).param("s", subtopicId).query(this::unit).list();
    }

    /**
     * A record of the category's active package, with the line it points at. Another category's package is never
     * searched: the record is "not found" there (ADR-022 §3).
     */
    public RecordView record(UUID categoryId, String knowledgeId) {
        record Found(UUID packageId, String version) {
        }
        Found found = jdbc.sql("""
                        SELECT p.id, p.version FROM knowledge_package p
                          JOIN knowledge_unit u ON u.package_id = p.id
                         WHERE p.category_id = :c AND p.status = 'ACTIVE' AND u.knowledge_id = :k
                         ORDER BY p.activated_at DESC LIMIT 1""")
                .param("c", categoryId).param("k", knowledgeId)
                .query((rs, i) -> new Found(rs.getObject(1, UUID.class), rs.getString(2))).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "No record " + knowledgeId
                        + " in this category's active knowledge package."));
        UnitView unit = jdbc.sql(SELECT_UNIT + " WHERE u.package_id = :p AND u.knowledge_id = :k")
                .param("p", found.packageId()).param("k", knowledgeId).query(this::unit).single();
        String content = jdbc.sql("SELECT content FROM package_file WHERE package_id = :p AND path = :path")
                .param("p", found.packageId()).param("path", unit.masterPath()).query(String.class).single();
        String[] lines = content.split("\n", -1);
        String line = unit.sourceLine() <= lines.length ? lines[unit.sourceLine() - 1] : "";
        List<LinkView> links = jdbc.sql("""
                        SELECT l.kind, l.relation, l.mandatory, 'OUT' AS direction, l.to_id AS other, o.concept_title,
                               l.rationale
                          FROM knowledge_link l JOIN knowledge_unit o ON o.package_id = l.package_id AND o.knowledge_id = l.to_id
                         WHERE l.package_id = :p AND l.from_id = :k
                        UNION ALL
                        SELECT l.kind, l.relation, l.mandatory, 'IN', l.from_id, o.concept_title, l.rationale
                          FROM knowledge_link l JOIN knowledge_unit o ON o.package_id = l.package_id AND o.knowledge_id = l.from_id
                         WHERE l.package_id = :p AND l.to_id = :k
                         ORDER BY 1, 5""")
                .param("p", found.packageId()).param("k", knowledgeId)
                .query((rs, i) -> new LinkView(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7)))
                .list();
        return new RecordView(found.packageId(), found.version(), unit, line, links);
    }

    /** Makes this version the category's active one; the version that was active is kept as SUPERSEDED. */
    public Summary activate(UUID packageId, UUID actor) {
        Summary s = summary(packageId);
        tx.executeWithoutResult(t -> {
            jdbc.sql("UPDATE knowledge_package SET status = 'SUPERSEDED' WHERE category_id = :c AND code = :code"
                            + " AND status = 'ACTIVE' AND id <> :id")
                    .param("c", s.categoryId()).param("code", s.code()).param("id", packageId).update();
            jdbc.sql("UPDATE knowledge_package SET status = 'ACTIVE', activated_at = now() WHERE id = :id")
                    .param("id", packageId).update();
        });
        log.info("Knowledge package {} {} made active in category {} by {}", s.code(), s.version(), s.categoryId(), actor);
        return summary(packageId);
    }

    /** The package's chapters and subtopics, in package order, for the lesson tree. */
    public List<TreeItem> treeItems(UUID packageId) {
        summary(packageId);
        List<TreeItem> items = new ArrayList<>();
        List<String[]> chapters = jdbc.sql("SELECT chapter_id, title FROM package_chapter WHERE package_id = :p ORDER BY position")
                .param("p", packageId).query((rs, i) -> new String[] {rs.getString(1), rs.getString(2)}).list();
        List<String[]> subtopics = jdbc.sql("SELECT subtopic_id, chapter_id, title FROM package_subtopic WHERE package_id = :p"
                        + " ORDER BY position")
                .param("p", packageId).query((rs, i) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)})
                .list();
        for (String[] c : chapters) {
            items.add(new TreeItem(c[0], null, c[1]));
        }
        for (String[] s : subtopics) {
            items.add(new TreeItem(s[0], s[1], s[2]));
        }
        return items;
    }

    private static final String SELECT_SUMMARY = """
            SELECT id, category_id, code, name, version, status, chapters, subtopics, knowledge_units, imported_by,
                   imported_at, activated_at
              FROM knowledge_package""";

    private static final String SELECT_UNIT = """
            SELECT u.knowledge_id, u.chapter_id, u.subtopic_id, u.concept_title, u.qualification_level, u.classification,
                   u.approval_status, u.master_path, u.source_line, u.learning_unit_id,
                   ARRAY(SELECT o.objective_id FROM knowledge_unit_objective o
                          WHERE o.package_id = u.package_id AND o.knowledge_id = u.knowledge_id ORDER BY o.objective_id)
                       AS objectives
              FROM knowledge_unit u""";

    private static Summary summary(ResultSet rs, int i) throws SQLException {
        return new Summary(rs.getObject("id", UUID.class), rs.getObject("category_id", UUID.class), rs.getString("code"),
                rs.getString("name"), rs.getString("version"), rs.getString("status"), rs.getInt("chapters"),
                rs.getInt("subtopics"), rs.getInt("knowledge_units"), rs.getObject("imported_by", UUID.class),
                rs.getObject("imported_at", OffsetDateTime.class), rs.getObject("activated_at", OffsetDateTime.class));
    }

    private UnitView unit(ResultSet rs, int i) throws SQLException {
        Array objectives = rs.getArray("objectives");
        return new UnitView(rs.getString("knowledge_id"), rs.getString("chapter_id"), rs.getString("subtopic_id"),
                rs.getString("concept_title"), rs.getString("qualification_level"), rs.getString("classification"),
                rs.getString("approval_status"), rs.getString("master_path"), rs.getInt("source_line"),
                rs.getString("learning_unit_id"), List.of((String[]) objectives.getArray()));
    }
}
