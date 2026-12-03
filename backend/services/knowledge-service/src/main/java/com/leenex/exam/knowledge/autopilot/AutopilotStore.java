package com.leenex.exam.knowledge.autopilot;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** autopilot_run and autopilot_topic (knowledge V15). */
@Repository
public class AutopilotStore {

    public enum Status {
        RUNNING, COMPLETED, FAILED, CANCELLED
    }

    public enum Stage {
        WAITING, WRITING, CHECKING, SENDING, DONE, SKIPPED, FAILED;

        boolean active() {
            return this == WRITING || this == CHECKING || this == SENDING;
        }

        boolean finished() {
            return this == DONE || this == SKIPPED || this == FAILED;
        }
    }

    public record Run(UUID id, UUID materialId, UUID versionId, UUID curriculumId, UUID categoryId, UUID examId,
            String examTitle, UUID subjectId, int perTopic, int mixSimple, int mixMedium, int mixHard, int publicPercent,
            int figuresPerTopic, Status status, UUID jobId, String error, UUID createdBy, Instant createdAt, Instant finishedAt) {
    }

    public record Topic(UUID id, UUID runId, int position, UUID sectionId, UUID nodeId, UUID moduleId, String moduleTitle,
            UUID topicId, String topicTitle, Stage stage, List<UUID> requestIds, int written, int sentPublic, int sentMain,
            int notSent, String note) {
    }

    public record NewTopic(UUID sectionId, UUID nodeId, UUID moduleId, String moduleTitle, UUID topicId, String topicTitle,
            Stage stage, String note) {
    }

    private final JdbcClient jdbc;

    public AutopilotStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insertRun(Run r) {
        jdbc.sql("""
                        INSERT INTO autopilot_run (id, material_id, version_id, curriculum_id, category_id, exam_id, exam_title,
                                                   subject_id, per_topic, mix_simple, mix_medium, mix_hard, public_percent,
                                                   figures_per_topic, created_by)
                        VALUES (:id, :m, :v, :c, :cat, :exam, :title, :subject, :per, :s, :med, :h, :pub, :fig, :by)""")
                .param("id", r.id()).param("m", r.materialId()).param("v", r.versionId()).param("c", r.curriculumId())
                .param("cat", r.categoryId()).param("exam", r.examId()).param("title", r.examTitle())
                .param("subject", r.subjectId()).param("per", r.perTopic()).param("s", r.mixSimple())
                .param("med", r.mixMedium()).param("h", r.mixHard()).param("pub", r.publicPercent())
                .param("fig", r.figuresPerTopic()).param("by", r.createdBy())
                .update();
    }

    public void insertTopics(UUID runId, List<NewTopic> topics) {
        int position = 0;
        for (NewTopic t : topics) {
            jdbc.sql("""
                            INSERT INTO autopilot_topic (id, run_id, position, section_id, node_id, module_id, module_title,
                                                         topic_id, topic_title, stage, note)
                            VALUES (:id, :run, :pos, :section, :node, :module, :mtitle, :topic, :ttitle, :stage, :note)""")
                    .param("id", UUID.randomUUID()).param("run", runId).param("pos", position++)
                    .param("section", t.sectionId()).param("node", t.nodeId()).param("module", t.moduleId())
                    .param("mtitle", t.moduleTitle()).param("topic", t.topicId()).param("ttitle", t.topicTitle())
                    .param("stage", t.stage().name()).param("note", t.note())
                    .update();
        }
    }

    public void setJob(UUID runId, UUID jobId) {
        jdbc.sql("UPDATE autopilot_run SET job_id = :j WHERE id = :id").param("j", jobId).param("id", runId).update();
    }

    public Optional<Run> run(UUID id) {
        return jdbc.sql("SELECT * FROM autopilot_run WHERE id = :id").param("id", id).query(AutopilotStore::run).optional();
    }

    public List<Run> runs(UUID materialId) {
        return jdbc.sql("""
                        SELECT * FROM autopilot_run WHERE (CAST(:m AS uuid) IS NULL OR material_id = :m)
                         ORDER BY created_at DESC LIMIT 50""")
                .param("m", materialId).query(AutopilotStore::run).list();
    }

    public List<Topic> topics(UUID runId) {
        return jdbc.sql("SELECT * FROM autopilot_topic WHERE run_id = :r ORDER BY position").param("r", runId)
                .query(AutopilotStore::topic).list();
    }

    public void writing(UUID topicId, List<UUID> requestIds) {
        jdbc.sql("""
                        UPDATE autopilot_topic SET stage = 'WRITING', request_ids = :ids, updated_at = now()
                         WHERE id = :id""")
                .param("id", topicId).param("ids", requestIds.toArray(UUID[]::new)).update();
    }

    public void stage(UUID topicId, Stage stage, Integer written, String note) {
        jdbc.sql("""
                        UPDATE autopilot_topic SET stage = :stage, written = coalesce(:written, written),
                               note = coalesce(:note, note), updated_at = now()
                         WHERE id = :id""")
                .param("id", topicId).param("stage", stage.name()).param("written", written).param("note", note).update();
    }

    public void sent(UUID topicId, int sentPublic, int sentMain, int notSent, String note) {
        jdbc.sql("""
                        UPDATE autopilot_topic SET stage = 'DONE', sent_public = :pub, sent_main = :main, not_sent = :not,
                               note = :note, updated_at = now()
                         WHERE id = :id""")
                .param("id", topicId).param("pub", sentPublic).param("main", sentMain).param("not", notSent)
                .param("note", note).update();
    }

    /** Ends a running run; false when it had already ended (for example cancelled meanwhile). */
    public boolean finish(UUID runId, Status status, String error) {
        return jdbc.sql("""
                        UPDATE autopilot_run SET status = :s, error = :e, finished_at = now()
                         WHERE id = :id AND status = 'RUNNING'""")
                .param("id", runId).param("s", status.name()).param("e", error).update() == 1;
    }

    private static Run run(ResultSet rs, int n) throws SQLException {
        return new Run(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                rs.getObject("version_id", UUID.class), rs.getObject("curriculum_id", UUID.class),
                rs.getObject("category_id", UUID.class), rs.getObject("exam_id", UUID.class), rs.getString("exam_title"),
                rs.getObject("subject_id", UUID.class), rs.getInt("per_topic"), rs.getInt("mix_simple"),
                rs.getInt("mix_medium"), rs.getInt("mix_hard"), rs.getInt("public_percent"), rs.getInt("figures_per_topic"),
                Status.valueOf(rs.getString("status")), rs.getObject("job_id", UUID.class), rs.getString("error"),
                rs.getObject("created_by", UUID.class), instant(rs, "created_at"), instant(rs, "finished_at"));
    }

    private static Topic topic(ResultSet rs, int n) throws SQLException {
        Array a = rs.getArray("request_ids");
        List<UUID> ids = a == null ? List.of() : new ArrayList<>(Arrays.asList((UUID[]) a.getArray()));
        return new Topic(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class), rs.getInt("position"),
                rs.getObject("section_id", UUID.class), rs.getObject("node_id", UUID.class),
                rs.getObject("module_id", UUID.class), rs.getString("module_title"), rs.getObject("topic_id", UUID.class),
                rs.getString("topic_title"), Stage.valueOf(rs.getString("stage")), List.copyOf(ids), rs.getInt("written"),
                rs.getInt("sent_public"), rs.getInt("sent_main"), rs.getInt("not_sent"), rs.getString("note"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
