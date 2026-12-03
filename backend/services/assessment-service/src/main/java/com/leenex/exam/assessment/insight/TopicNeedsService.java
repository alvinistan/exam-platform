package com.leenex.exam.assessment.insight;

import com.leenex.exam.assessment.client.CatalogClient;
import com.leenex.exam.assessment.client.CatalogClient.Pool;
import com.leenex.exam.assessment.client.CatalogClient.PoolQuestion;
import com.leenex.exam.assessment.client.CatalogClient.PoolTopic;
import com.leenex.exam.assessment.progress.TopicLevels;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Topic needs for administrators (AI extension Phase 11): where students struggle, and where the question supply is
 * too thin for their levels. Only counts across students are returned, never one student's data. Students' levels
 * are worked out with the same rules as their own progress page ({@link TopicLevels}), from each student's last
 * {@value #PER_TOPIC} answers per topic; only students active on the exam in the last {@value #ACTIVE_DAYS} days count.
 * Guests never count.
 */
@Service
public class TopicNeedsService {

    static final int PER_TOPIC = 200;
    static final int ACTIVE_DAYS = 180;
    static final int MAX_ROWS = 500_000;

    public record Rules(int minStudents, int weakSharePct, int weakPct, int minEvidence, int targetPerDifficulty,
                        int activeDays) {
    }

    public record TopicNeed(UUID topicId, String title, UUID subjectId, String subjectTitle, TopicNeeds.Students students,
                            TopicNeeds.Supply supply, List<TopicNeeds.Need> needs, int priority) {
    }

    /** {@code truncated}: there were more answers than one report reads; the oldest were left out. */
    public record Report(UUID examId, String examTitle, OffsetDateTime generatedAt, int activeStudents, boolean truncated,
                         Rules rules, List<TopicNeed> topics) {
    }

    private record Row(UUID studentId, UUID topicId, boolean correct) {
    }

    private final CatalogClient catalog;
    private final JdbcClient jdbc;
    private final Clock clock;

    public TopicNeedsService(CatalogClient catalog, JdbcClient jdbc, Clock clock) {
        this.catalog = catalog;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Report report(UUID examId) {
        Pool pool = catalog.pool(examId, List.of());
        Map<UUID, int[]> supply = new HashMap<>();
        for (PoolQuestion q : pool.questions()) {
            int[] counts = supply.computeIfAbsent(q.topicId(), k -> new int[3]);
            counts[TopicLevels.DIFFICULTIES.indexOf(q.difficulty()) < 0 ? 1 : TopicLevels.DIFFICULTIES.indexOf(q.difficulty())]++;
        }

        OffsetDateTime now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        List<Row> rows = jdbc.sql("""
                SELECT student_id, topic_id, is_correct FROM (
                    SELECT a.student_id, q.topic_id, r.is_correct, r.answered_at, r.position, a.id AS attempt_id,
                           row_number() OVER (PARTITION BY a.student_id, q.topic_id
                                              ORDER BY r.answered_at DESC, a.id DESC, r.position DESC) AS n
                    FROM response r
                    JOIN attempt_question q ON q.attempt_id = r.attempt_id AND q.position = r.position
                    JOIN attempt a ON a.id = r.attempt_id
                    WHERE a.exam_id = :exam AND a.owner_kind = 'STUDENT'
                      AND r.is_correct IS NOT NULL AND r.answered_at IS NOT NULL
                      AND a.student_id IN (SELECT student_id FROM attempt
                                           WHERE exam_id = :exam AND owner_kind = 'STUDENT' AND started_at >= :since)
                ) x
                WHERE n <= :per
                ORDER BY student_id, topic_id, answered_at, attempt_id, position
                LIMIT :max
                """).param("exam", examId).param("since", now.minusDays(ACTIVE_DAYS)).param("per", PER_TOPIC)
                .param("max", MAX_ROWS + 1)
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getBoolean(3)))
                .list();
        boolean truncated = rows.size() > MAX_ROWS;
        if (truncated) {
            rows = rows.subList(0, MAX_ROWS);
        }

        // Replay each student's answers per topic, oldest first, as their own progress does.
        Map<UUID, int[]> tally = new HashMap<>(); // per topic: active, evidence, easy, medium, hard, needsWork, strong, answered, correct
        Set<UUID> students = new HashSet<>();
        int i = 0;
        while (i < rows.size()) {
            Row first = rows.get(i);
            List<Boolean> answers = new ArrayList<>();
            while (i < rows.size() && rows.get(i).studentId().equals(first.studentId())
                    && rows.get(i).topicId().equals(first.topicId())) {
                answers.add(rows.get(i).correct());
                i++;
            }
            students.add(first.studentId());
            TopicLevels.State state = TopicLevels.replay(answers);
            int[] t = tally.computeIfAbsent(first.topicId(), k -> new int[9]);
            t[0]++;
            boolean evidence = !"NOT_ENOUGH".equals(state.status());
            if (evidence) {
                t[1]++;
                t[1 + state.level()]++;
                if ("NEEDS_WORK".equals(state.status())) {
                    t[5]++;
                } else if ("STRONG".equals(state.status())) {
                    t[6]++;
                }
            } else {
                t[1 + TopicLevels.START_LEVEL]++;
            }
            t[7] += state.answered();
            t[8] += state.correct();
        }

        List<TopicNeed> topics = new ArrayList<>();
        for (PoolTopic topic : pool.topics()) {
            int[] t = tally.getOrDefault(topic.id(), new int[9]);
            int[] s = supply.getOrDefault(topic.id(), new int[3]);
            TopicNeeds.Students st = new TopicNeeds.Students(t[0], t[1], t[2], t[3], t[4], t[5], t[6], t[7], t[8]);
            TopicNeeds.Supply su = new TopicNeeds.Supply(s[0], s[1], s[2]);
            List<TopicNeeds.Need> needs = TopicNeeds.needs(st, su);
            int priority = needs.stream().mapToInt(TopicNeeds.Need::studentsAffected).max().orElse(-1);
            topics.add(new TopicNeed(topic.id(), topic.title(), topic.subjectId(), topic.subjectTitle(), st, su, needs,
                    needs.isEmpty() ? -1 : priority));
        }
        topics.sort(Comparator.comparingInt(TopicNeed::priority).reversed()
                .thenComparing(t -> t.subjectTitle() == null ? "" : t.subjectTitle())
                .thenComparing(TopicNeed::title));
        return new Report(pool.examId(), pool.title(), now, students.size(), truncated,
                new Rules(TopicNeeds.MIN_STUDENTS, TopicNeeds.WEAK_SHARE_PCT, TopicLevels.WEAK_PCT, TopicLevels.MIN_EVIDENCE,
                        TopicNeeds.TARGET_PER_DIFFICULTY, ACTIVE_DAYS),
                List.copyOf(topics));
    }
}
