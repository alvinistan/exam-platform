package com.leenex.exam.assessment.insight;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** How many attempts there are on given exams, students' and guests' (an exam with any can't be deleted). */
@Component
public class ExamUsage {

    public record Usage(UUID examId, int students, int attempts) {
    }

    private final JdbcClient jdbc;

    public ExamUsage(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Only exams that have attempts are listed. */
    public List<Usage> of(List<UUID> examIds) {
        if (examIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT exam_id, count(DISTINCT student_id) FILTER (WHERE owner_kind = 'STUDENT') AS students,
                               count(*) AS attempts
                          FROM attempt WHERE exam_id IN (:ids) GROUP BY exam_id ORDER BY exam_id""")
                .param("ids", examIds)
                .query((rs, i) -> new Usage(rs.getObject("exam_id", UUID.class), rs.getInt("students"), rs.getInt("attempts")))
                .list();
    }
}
