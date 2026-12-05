package com.leenex.exam.subscription.access;

import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What ties exams (and a category) to students and to what is sold. catalog-service asks before it deletes a
 * category: an exam a student used or bought, or one a plan or offer includes, isn't deleted.
 */
@RestController
@Validated
@PreAuthorize("hasRole('ADMIN')")
public class AdminExamUsageController {

    /** {@code students}: students who used the exam (free or paid attempts) or bought a plan with it. */
    public record ExamUse(UUID examId, int students) {
    }

    /** A plan or offer that names one of the exams or is grouped under the category. */
    public record Sold(String kind, UUID id, String name) {
    }

    public record Usage(List<ExamUse> exams, List<Sold> sold) {
    }

    private final JdbcClient jdbc;

    public AdminExamUsageController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/admin/billing/exam-usage")
    public Usage usage(@RequestParam(defaultValue = "") @Size(max = 500) List<UUID> examIds,
                       @RequestParam(required = false) UUID categoryId) {
        List<ExamUse> exams = examIds.isEmpty() ? List.of() : jdbc.sql("""
                        SELECT exam_id, count(DISTINCT student_id) AS students FROM (
                            SELECT exam_id, student_id FROM free_attempt_use WHERE exam_id IN (:ids)
                            UNION ALL SELECT exam_id, student_id FROM entitlement_use WHERE exam_id IN (:ids)
                            UNION ALL SELECT x.exam_id, e.student_id FROM entitlement_exam x
                                      JOIN entitlement e ON e.id = x.entitlement_id WHERE x.exam_id IN (:ids)
                        ) used GROUP BY exam_id ORDER BY exam_id""")
                .param("ids", examIds)
                .query((rs, i) -> new ExamUse(rs.getObject("exam_id", UUID.class), rs.getInt("students")))
                .list();
        List<Sold> sold = jdbc.sql("""
                        SELECT 'PLAN' AS kind, p.id, p.name FROM subscription_plan p
                         WHERE (CAST(:cat AS uuid) IS NOT NULL AND p.category_id = :cat)
                            OR EXISTS (SELECT 1 FROM plan_exam x WHERE x.plan_id = p.id AND x.exam_id = ANY (:ids))
                        UNION ALL
                        SELECT 'OFFER', c.id, c.name FROM campaign c
                         WHERE (CAST(:cat AS uuid) IS NOT NULL AND c.category_id = :cat)
                            OR EXISTS (SELECT 1 FROM campaign_exam x WHERE x.campaign_id = c.id AND x.exam_id = ANY (:ids))
                        ORDER BY 1, 3""")
                .param("cat", categoryId).param("ids", examIds.toArray(UUID[]::new))
                .query((rs, i) -> new Sold(rs.getString("kind"), rs.getObject("id", UUID.class), rs.getString("name")))
                .list();
        return new Usage(exams, sold);
    }
}
