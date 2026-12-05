package com.leenex.exam.knowledge.ai;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The model registry, the model chosen for each task, and the budgets. */
@Repository
public class AiStore {

    public record TaskSetting(AiTask task, UUID modelId, AiModel model, boolean allowSameProvider, int version,
            UUID updatedBy, Instant updatedAt) {
    }

    public enum Scope {
        MONTH, DAY, JOB
    }

    public record Budget(Scope scope, BigDecimal limitUsd, int version, UUID updatedBy, Instant updatedAt) {
    }

    public record ModelInput(Provider provider, String model, String displayName, boolean forEmbedding, boolean forText,
            boolean free, BigDecimal inputPricePerMtok, BigDecimal outputPricePerMtok, boolean enabled, String notes) {
    }

    private static final RowMapper<AiModel> MODEL = AiStore::model;

    private final JdbcClient jdbc;

    public AiStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant time(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static AiModel model(ResultSet rs, int n) throws SQLException {
        return new AiModel(rs.getObject("id", UUID.class), Provider.valueOf(rs.getString("provider")),
                rs.getString("model"), rs.getString("display_name"), rs.getBoolean("for_embedding"),
                rs.getBoolean("for_text"), rs.getBoolean("free"), rs.getBigDecimal("input_price_per_mtok"),
                rs.getBigDecimal("output_price_per_mtok"), rs.getBoolean("enabled"), rs.getString("notes"),
                rs.getInt("version"), time(rs, "created_at"), time(rs, "updated_at"));
    }

    // ---- models ----

    public List<AiModel> models() {
        return jdbc.sql("SELECT * FROM ai_model ORDER BY provider, display_name, model").query(MODEL).list();
    }

    public Optional<AiModel> model(UUID id) {
        return jdbc.sql("SELECT * FROM ai_model WHERE id = :id").param("id", id).query(MODEL).optional();
    }

    public boolean modelExists(Provider provider, String model, UUID except) {
        return jdbc.sql("SELECT count(*) FROM ai_model WHERE provider = :p AND model = :m AND id IS DISTINCT FROM :except")
                .param("p", provider.name()).param("m", model).param("except", except)
                .query(Integer.class).single() > 0;
    }

    public UUID insertModel(ModelInput in) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO ai_model (id, provider, model, display_name, for_embedding, for_text, free,
                                              input_price_per_mtok, output_price_per_mtok, enabled, notes)
                        VALUES (:id, :provider, :model, :name, :emb, :text, :free, :inPrice, :outPrice, :enabled, :notes)""")
                .param("id", id).params(modelParams(in)).update();
        return id;
    }

    /** False when someone else saved first (the version moved on). */
    public boolean updateModel(UUID id, int expectedVersion, ModelInput in) {
        return jdbc.sql("""
                        UPDATE ai_model
                           SET provider = :provider, model = :model, display_name = :name, for_embedding = :emb,
                               for_text = :text, free = :free, input_price_per_mtok = :inPrice,
                               output_price_per_mtok = :outPrice, enabled = :enabled, notes = :notes,
                               version = version + 1, updated_at = now()
                         WHERE id = :id AND version = :expected""")
                .param("id", id).param("expected", expectedVersion).params(modelParams(in)).update() == 1;
    }

    private static java.util.Map<String, Object> modelParams(ModelInput in) {
        java.util.Map<String, Object> p = new java.util.HashMap<>();
        p.put("provider", in.provider().name());
        p.put("model", in.model());
        p.put("name", in.displayName());
        p.put("emb", in.forEmbedding());
        p.put("text", in.forText());
        p.put("free", in.free());
        p.put("inPrice", in.inputPricePerMtok());
        p.put("outPrice", in.outputPricePerMtok());
        p.put("enabled", in.enabled());
        p.put("notes", in.notes());
        return p;
    }

    // ---- tasks ----

    public List<TaskSetting> tasks() {
        List<AiModel> all = models();
        return jdbc.sql("SELECT * FROM ai_task_setting")
                .query((rs, n) -> {
                    UUID modelId = rs.getObject("model_id", UUID.class);
                    return new TaskSetting(AiTask.valueOf(rs.getString("task")), modelId,
                            all.stream().filter(m -> m.id().equals(modelId)).findFirst().orElse(null),
                            rs.getBoolean("allow_same_provider"), rs.getInt("version"),
                            rs.getObject("updated_by", UUID.class), time(rs, "updated_at"));
                }).list().stream().sorted(java.util.Comparator.comparing(TaskSetting::task)).toList();
    }

    public TaskSetting task(AiTask task) {
        return tasks().stream().filter(t -> t.task() == task).findFirst().orElseThrow();
    }

    /**
     * The model to use for a task, and where the choice came from.
     *
     * @param fromCategory true when the exam category chose it, false for the site-wide choice
     * @param allowSameProvider for VALIDATION: whether the checker may come from the writer's provider
     */
    public record Choice(AiModel model, boolean fromCategory, boolean allowSameProvider) {
    }

    /**
     * Writing and checking can be chosen per exam category; a category that didn't choose (or any other task) uses the
     * site-wide setting. The same-provider permission goes with whoever chose the checking model.
     */
    public Choice choice(AiTask task, UUID categoryId) {
        TaskSetting site = task(task);
        if (categoryId != null && (task == AiTask.GENERATION || task == AiTask.VALIDATION)) {
            Optional<Choice> own = jdbc.sql("""
                            SELECT CASE WHEN :task = 'GENERATION' THEN generation_model_id ELSE validation_model_id END AS m,
                                   allow_same_provider
                              FROM category_setting WHERE category_id = :c""")
                    .param("task", task.name()).param("c", categoryId)
                    .query((rs, n) -> {
                        UUID m = rs.getObject("m", UUID.class);
                        return m == null ? null : new Choice(model(m).orElse(null), true, rs.getBoolean("allow_same_provider"));
                    })
                    .optional();
            if (own.isPresent()) {
                return own.get();
            }
        }
        return new Choice(site.model(), false, site.allowSameProvider());
    }

    public boolean updateTask(AiTask task, int expectedVersion, UUID modelId, boolean allowSameProvider, UUID by) {
        return jdbc.sql("""
                        UPDATE ai_task_setting
                           SET model_id = :model, allow_same_provider = :same, version = version + 1, updated_by = :by,
                               updated_at = now()
                         WHERE task = :task AND version = :expected""")
                .param("task", task.name()).param("expected", expectedVersion).param("model", modelId)
                .param("same", allowSameProvider).param("by", by).update() == 1;
    }

    // ---- budgets ----

    public List<Budget> budgets() {
        return jdbc.sql("SELECT * FROM ai_budget")
                .query((rs, n) -> new Budget(Scope.valueOf(rs.getString("scope")), rs.getBigDecimal("limit_usd"),
                        rs.getInt("version"), rs.getObject("updated_by", UUID.class), time(rs, "updated_at")))
                .list().stream().sorted(java.util.Comparator.comparing(Budget::scope)).toList();
    }

    public BigDecimal limit(Scope scope) {
        return jdbc.sql("SELECT limit_usd FROM ai_budget WHERE scope = :s").param("s", scope.name())
                .query(BigDecimal.class).single();
    }

    public boolean updateBudget(Scope scope, int expectedVersion, BigDecimal limit, UUID by) {
        return jdbc.sql("""
                        UPDATE ai_budget SET limit_usd = :limit, version = version + 1, updated_by = :by, updated_at = now()
                         WHERE scope = :scope AND version = :expected""")
                .param("scope", scope.name()).param("expected", expectedVersion).param("limit", limit)
                .param("by", by).update() == 1;
    }
}
