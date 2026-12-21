package com.leenex.exam.assessment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.assessment.attempt.AttemptService;
import com.leenex.exam.platform.security.PlatformJwt;
import com.leenex.exam.platform.security.TestTokens;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 9: the exam flow end to end against a real PostgreSQL, with identity-service (token), catalog-service
 * (question pool and content) and subscription-service (access decisions) stubbed over HTTP.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AttemptTests {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static final String CLIENT_SECRET = "assessment-test-secret";
    static final JsonMapper MAPPER = JsonMapper.builder().build();
    static final HttpServer STUB = startStub();

    static final UUID EXAM = UUID.randomUUID();
    static final UUID HUMAN_BODY = UUID.randomUUID();
    static final UUID ELECTRICITY = UUID.randomUUID();
    /** Each question's correct option is stored as B; options read "opt-A", "opt-B" … so tests can find it. */
    static final List<Map<String, Object>> QUESTIONS = new ArrayList<>();
    static final AtomicReference<Map<String, Object>> DECISION = new AtomicReference<>();
    static final List<JsonNode> DECISIONS_ASKED = new CopyOnWriteArrayList<>();
    /** How long the stubbed subscription-service takes to answer an access decision. */
    static final java.util.concurrent.atomic.AtomicLong DECISION_DELAY_MS = new java.util.concurrent.atomic.AtomicLong();
    static final AtomicReference<String> EXAM_STATUS = new AtomicReference<>("PUBLISHED");
    static final AtomicReference<Boolean> MOCK_FEEDBACK_IMMEDIATE = new AtomicReference<>(false);
    /** Whether the stubbed catalog says the exam is open to guests; and which catalog paths were called. */
    static final AtomicReference<Boolean> GUEST_OPEN = new AtomicReference<>(true);
    static final List<String> CATALOG_CALLS = new CopyOnWriteArrayList<>();

    static {
        POSTGRES.start();
        for (UUID topic : List.of(HUMAN_BODY, ELECTRICITY)) {
            for (int i = 0; i < 6; i++) {
                Map<String, Object> q = new LinkedHashMap<>();
                q.put("questionId", UUID.randomUUID().toString());
                q.put("versionId", UUID.randomUUID().toString());
                q.put("topicId", topic.toString());
                q.put("answerType", "SINGLE");
                q.put("difficulty", List.of("SIMPLE", "MEDIUM", "HARD").get(i % 3));
                q.put("estSeconds", 60);
                q.put("marks", 1);
                q.put("options", List.of(option("A", false), option("B", true), option("C", false), option("D", false)));
                QUESTIONS.add(q);
            }
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String base = "http://127.0.0.1:" + STUB.getAddress().getPort();
        registry.add("platform.security.jwks-uri", () -> base + "/.well-known/jwks.json");
        registry.add("assessment.catalog-url", () -> base);
        registry.add("assessment.subscription-url", () -> base);
        registry.add("assessment.service-client.token-uri", () -> base + "/oauth2/token");
        registry.add("assessment.service-client.client-secret", () -> CLIENT_SECRET);
        registry.add("assessment.timing.sweep-enabled", () -> "false");
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    JsonMapper json;
    @Autowired
    AttemptService attempts;
    @Autowired
    com.leenex.exam.assessment.guest.GuestSessions guests;

    final UUID student = UUID.randomUUID();
    final String token = TestTokens.student(student);

    @BeforeEach
    void reset() {
        DECISION.set(Map.of("allowed", true, "bank", "MAIN", "reason", "FREE_ATTEMPT", "attemptsLeft", 2));
        DECISIONS_ASKED.clear();
        DECISION_DELAY_MS.set(0);
        EXAM_STATUS.set("PUBLISHED");
        MOCK_FEEDBACK_IMMEDIATE.set(false);
        GUEST_OPEN.set(true);
        CATALOG_CALLS.clear();
    }

    // --- helpers ------------------------------------------------------------------------------------------------------

    MockHttpServletResponse call(MockHttpServletRequestBuilder request, String bearer, Object body) throws Exception {
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    static MockHttpServletResponse expect(MockHttpServletResponse r, int status) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(status);
        return r;
    }

    static <T> T read(MockHttpServletResponse r, String path) throws Exception {
        return JsonPath.read(r.getContentAsString(), path);
    }

    Map<String, Object> startBody(String mode, List<UUID> topics, String sizeBy, Integer amount) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("examId", EXAM.toString());
        body.put("mode", mode);
        body.put("topicIds", topics.stream().map(UUID::toString).toList());
        body.put("sizeBy", sizeBy);
        body.put("COUNT".equals(sizeBy) ? "questionCount" : "minutes", amount);
        return body;
    }

    MockHttpServletResponse start(String mode, List<UUID> topics, String sizeBy, Integer amount) throws Exception {
        return call(post("/api/attempts"), token, startBody(mode, topics, sizeBy, amount));
    }

    /** The display letter of the correct (stored B) option, or of a wrong one. */
    static String letter(MockHttpServletResponse attempt, int position, boolean correct) throws Exception {
        List<String> bodies = read(attempt, "$.questions[" + (position - 1) + "].options[*].bodyHtml");
        List<String> letters = read(attempt, "$.questions[" + (position - 1) + "].options[*].label");
        for (int i = 0; i < bodies.size(); i++) {
            if (bodies.get(i).equals("opt-B") == correct) {
                return letters.get(i);
            }
        }
        throw new IllegalStateException();
    }

    MockHttpServletResponse answer(String attemptId, int position, List<String> selected) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("selected", selected);
        body.put("timeSpentMs", 5000);
        return call(put("/api/attempts/" + attemptId + "/answers/" + position), token, body);
    }

    // --- practice -----------------------------------------------------------------------------------------------------

    @Test
    void practiceChecksEachAnswerAtOnceAndScoresOnTheServer() throws Exception {
        MockHttpServletResponse started = expect(start("PRACTICE", List.of(HUMAN_BODY), "COUNT", 4), 201);
        String id = read(started, "$.id");
        assertThat((String) read(started, "$.feedback")).isEqualTo("IMMEDIATE");
        assertThat((List<String>) read(started, "$.questions[*].topicId")).hasSize(4).containsOnly(HUMAN_BODY.toString());
        assertThat((List<Object>) read(started, "$.questions[*].review")).containsOnlyNulls();
        assertThat(started.getContentAsString()).doesNotContain("correctLabels");
        assertThat((String) read(started, "$.examTitle")).isEqualTo("O/L Science");

        JsonNode asked = DECISIONS_ASKED.getFirst();
        assertThat(asked.get("consume").asBoolean()).isTrue();
        assertThat(asked.get("attemptId").asString()).isEqualTo(id);
        assertThat(asked.get("mode").asString()).isEqualTo("PRACTICE");

        MockHttpServletResponse right = expect(answer(id, 1, List.of(letter(started, 1, true))), 200);
        assertThat((Boolean) read(right, "$.review.correct")).isTrue();
        assertThat((List<String>) read(right, "$.review.correctLabels")).containsExactly(letter(started, 1, true));
        assertThat((String) read(right, "$.review.explanationHtml")).isEqualTo("<p>Because.</p>");
        expect(answer(id, 1, List.of(letter(started, 1, false))), 409); // checked answers are final

        MockHttpServletResponse wrong = expect(answer(id, 2, List.of(letter(started, 2, false))), 200);
        assertThat((Boolean) read(wrong, "$.review.correct")).isFalse();
        assertThat((List<String>) read(wrong, "$.review.correctLabels")).containsExactly(letter(started, 2, true));
        expect(answer(id, 3, List.of("A", "B")), 400); // single-answer question
        expect(answer(id, 3, List.of("E")), 400);      // only four options

        MockHttpServletResponse done = expect(call(post("/api/attempts/" + id + "/submit"), token, null), 200);
        assertThat((String) read(done, "$.status")).isEqualTo("SCORED");
        assertThat((String) read(done, "$.finishReason")).isEqualTo("SUBMITTED");
        assertThat((Integer) read(done, "$.result.correct")).isEqualTo(1);
        assertThat((Integer) read(done, "$.result.incorrect")).isEqualTo(1);
        assertThat((Integer) read(done, "$.result.unanswered")).isEqualTo(2);
        assertThat((Integer) read(done, "$.result.percent")).isEqualTo(25);
        assertThat((String) read(done, "$.result.byTopic[0].title")).isEqualTo("Human Body");
        assertThat((Integer) read(done, "$.result.byTopic[0].total")).isEqualTo(4);
        // After finishing every question shows its answer, answered or not.
        assertThat((List<Object>) read(done, "$.questions[*].review.correctLabels")).hasSize(4);

        // Submitting again changes nothing; answering a finished attempt is refused.
        expect(call(post("/api/attempts/" + id + "/submit"), token, null), 200);
        assertThat((String) read(expect(answer(id, 3, List.of("A")), 409), "$.code")).isEqualTo("ATTEMPT_FINISHED");

        List<Map<String, Object>> history = JsonPath.read(expect(call(get("/api/attempts").param("examId", EXAM.toString()),
                token, null), 200).getContentAsString(), "$");
        assertThat(history).anySatisfy(h -> assertThat(h.get("id")).isEqualTo(id));
    }

    @Test
    void anotherStudentCannotSeeOrTouchAnAttempt() throws Exception {
        String id = read(expect(start("PRACTICE", List.of(), "COUNT", 2), 201), "$.id");
        String other = TestTokens.student(UUID.randomUUID());
        expect(call(get("/api/attempts/" + id), other, null), 404);
        expect(call(put("/api/attempts/" + id + "/answers/1"), other, Map.of("selected", List.of("A"))), 404);
        expect(call(post("/api/attempts/" + id + "/submit"), other, null), 404);
        expect(call(get("/api/attempts/" + id), null, null), 401);
    }

    // --- mock ---------------------------------------------------------------------------------------------------------

    @Test
    void aMockExamKeepsAnswersHiddenUntilSubmittedAndHasAServerTimer() throws Exception {
        MockHttpServletResponse started = expect(start("MOCK", List.of(), "TIME", 10), 201);
        String id = read(started, "$.id");
        assertThat((String) read(started, "$.feedback")).isEqualTo("AFTER_SUBMIT");
        java.time.OffsetDateTime begun = java.time.OffsetDateTime.parse(read(started, "$.startedAt"));
        java.time.OffsetDateTime ends = java.time.OffsetDateTime.parse(read(started, "$.expiresAt"));
        assertThat(java.time.Duration.between(begun, ends).toMinutes()).isEqualTo(10);
        assertThat((List<String>) read(started, "$.questions[*].position")).hasSize(10); // 60 s each, 10 minutes

        // Answers can be changed and flagged, and nothing is revealed.
        MockHttpServletResponse saved = expect(answer(id, 1, List.of(letter(started, 1, false))), 200);
        assertThat((Object) read(saved, "$.review")).isNull();
        expect(answer(id, 1, List.of(letter(started, 1, true))), 200);
        expect(call(put("/api/attempts/" + id + "/answers/2"), token, Map.of("flagged", true)), 200);
        MockHttpServletResponse during = expect(call(get("/api/attempts/" + id), token, null), 200);
        assertThat(during.getContentAsString()).doesNotContain("correctLabels");
        assertThat((Boolean) read(during, "$.questions[1].flagged")).isTrue();
        assertThat((List<String>) read(during, "$.questions[0].selected")).containsExactly(letter(started, 1, true));

        // One mock exam at a time per exam: the open one is offered back.
        MockHttpServletResponse second = expect(start("MOCK", List.of(), "TIME", 10), 409);
        assertThat((String) read(second, "$.attemptId")).isEqualTo(id);

        // Time runs out on the server: a late answer is refused and the attempt is marked with what was given in time.
        jdbc.update("UPDATE attempt SET started_at = now() - interval '20 minutes', expires_at = now() - interval '1 minute' WHERE id = ?::uuid", id);
        assertThat((String) read(expect(answer(id, 3, List.of("A")), 409), "$.code")).isEqualTo("ATTEMPT_EXPIRED");
        MockHttpServletResponse after = expect(call(get("/api/attempts/" + id), token, null), 200);
        assertThat((String) read(after, "$.finishReason")).isEqualTo("EXPIRED");
        assertThat((Integer) read(after, "$.result.correct")).isEqualTo(1);
        assertThat((Integer) read(after, "$.result.unanswered")).isEqualTo(9);
        assertThat((List<Object>) read(after, "$.questions[*].review.correctLabels")).hasSize(10);

        // Now a new mock exam may start.
        expect(start("MOCK", List.of(), "COUNT", 3), 201);
    }

    @Test
    void aMockExamCanBeSetUpToShowAnswersStraightAway() throws Exception {
        MOCK_FEEDBACK_IMMEDIATE.set(true);
        MockHttpServletResponse started = expect(start("MOCK", List.of(), "COUNT", 3), 201);
        assertThat((String) read(started, "$.feedback")).isEqualTo("IMMEDIATE");
        // Three 60-second questions: three minutes.
        java.time.OffsetDateTime begun = java.time.OffsetDateTime.parse(read(started, "$.startedAt"));
        java.time.OffsetDateTime ends = java.time.OffsetDateTime.parse(read(started, "$.expiresAt"));
        assertThat(java.time.Duration.between(begun, ends).toMinutes()).isEqualTo(3);
        String id = read(started, "$.id");
        assertThat((Boolean) read(expect(answer(id, 1, List.of(letter(started, 1, true))), 200), "$.review.correct")).isTrue();
        expect(call(post("/api/attempts/" + id + "/submit"), token, null), 200);
    }

    // --- sizes, topics, access ----------------------------------------------------------------------------------------

    @Test
    void aTimeBasedSessionIsSizedFromEstimatedSolvingTimes() throws Exception {
        MockHttpServletResponse three = expect(start("USER_FRIENDLY", List.of(ELECTRICITY), "TIME", 3), 201);
        // Three 60-second questions fit; an Adaptive exam gives them one at a time.
        assertThat((Integer) read(three, "$.plannedCount")).isEqualTo(3);
        assertThat((List<Object>) read(three, "$.questions")).hasSize(1);
        assertThat((Integer) read(three, "$.estimatedSeconds")).isEqualTo(60);
        assertThat((Integer) read(three, "$.requestedMinutes")).isEqualTo(3);
        assertThat((Object) read(three, "$.expiresAt")).isNull(); // only mock exams have a hard end
        assertThat((String) read(three, "$.feedback")).isEqualTo("IMMEDIATE");

        // Both topics chosen: they take turns.
        MockHttpServletResponse both = expect(start("PRACTICE", List.of(HUMAN_BODY, ELECTRICITY), "COUNT", 4), 201);
        assertThat(new HashSet<>((List<String>) read(both, "$.questions[*].topicId")))
                .containsExactlyInAnyOrder(HUMAN_BODY.toString(), ELECTRICITY.toString());
    }

    @Test
    void startsAreValidated() throws Exception {
        assertThat((String) read(expect(start("PRACTICE", List.of(), "COUNT", 31), 400), "$.errors[0].field"))
                .isEqualTo("questionCount"); // the exam's maximum is 30
        assertThat((String) read(expect(start("PRACTICE", List.of(UUID.randomUUID()), "COUNT", 5), 400), "$.errors[0].field"))
                .isEqualTo("topicIds");
        assertThat((String) read(expect(start("MOCK", List.of(), "TIME", 61), 400), "$.errors[0].field"))
                .isEqualTo("minutes"); // the mock time limit is 60 minutes
        expect(call(post("/api/attempts"), token, Map.of("examId", EXAM.toString(), "mode", "PRACTICE", "sizeBy", "COUNT")), 400);
        expect(call(post("/api/attempts"), token, startBody("SPEED", List.of(), "COUNT", 5)), 400);

        EXAM_STATUS.set("DRAFT");
        assertThat((String) read(expect(start("PRACTICE", List.of(), "COUNT", 5), 404), "$.code")).isEqualTo("EXAM_UNAVAILABLE");
        assertThat(DECISIONS_ASKED).isEmpty();
    }

    @Test
    void usedUpFreeAttemptsLockTheExamTypeUntilPremium() throws Exception {
        DECISION.set(Map.of("allowed", false, "bank", "MAIN", "reason", "FREE_ATTEMPTS_USED", "attemptsLeft", 0));
        int before = jdbc.queryForObject("SELECT count(*) FROM attempt", Integer.class);
        MockHttpServletResponse refused = expect(start("PRACTICE", List.of(), "COUNT", 5), 403);
        assertThat((String) read(refused, "$.code")).isEqualTo("FREE_ALLOWANCE_USED");
        assertThat((String) read(refused, "$.detail")).contains("free Practice attempts");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attempt", Integer.class)).isEqualTo(before);

        DECISION.set(Map.of("allowed", true, "bank", "MAIN", "reason", "ACTIVE_ENTITLEMENT"));
        assertThat((String) read(expect(start("PRACTICE", List.of(), "COUNT", 5), 201), "$.status")).isEqualTo("IN_PROGRESS");
    }

    @Test
    void theSameIdempotencyKeyReturnsTheSameAttempt() throws Exception {
        MockHttpServletRequestBuilder first = post("/api/attempts").header("Idempotency-Key", "start-123");
        String id = read(expect(call(first, token, startBody("PRACTICE", List.of(), "COUNT", 3)), 201), "$.id");
        MockHttpServletRequestBuilder again = post("/api/attempts").header("Idempotency-Key", "start-123");
        assertThat((String) read(expect(call(again, token, startBody("PRACTICE", List.of(), "COUNT", 3)), 200), "$.id"))
                .isEqualTo(id);
        assertThat(DECISIONS_ASKED).hasSize(1);
    }

    @Test
    void questionsSeenRecentlyComeLast() throws Exception {
        List<String> first = read(expect(start("PRACTICE", List.of(HUMAN_BODY), "COUNT", 3), 201), "$.questions[*].position");
        assertThat(first).hasSize(3);
        Set<String> seen = new HashSet<>(jdbc.queryForList(
                "SELECT q.question_id::text FROM attempt a JOIN attempt_question q ON q.attempt_id = a.id WHERE a.student_id = ?",
                String.class, student));
        expect(start("PRACTICE", List.of(HUMAN_BODY), "COUNT", 3), 201);
        List<String> all = jdbc.queryForList(
                "SELECT q.question_id::text FROM attempt a JOIN attempt_question q ON q.attempt_id = a.id WHERE a.student_id = ?",
                String.class, student);
        assertThat(new HashSet<>(all)).hasSize(6); // six Human Body questions, none repeated
        assertThat(seen).hasSize(3);
    }

    @Test
    void theSweepFinishesExpiredAndAbandonedAttempts() throws Exception {
        String mock = read(expect(start("MOCK", List.of(), "COUNT", 2), 201), "$.id");
        String practice = read(expect(start("PRACTICE", List.of(), "COUNT", 2), 201), "$.id");
        jdbc.update("UPDATE attempt SET started_at = now() - interval '2 hours', expires_at = now() - interval '1 hour' WHERE id = ?::uuid", mock);
        jdbc.update("UPDATE attempt SET started_at = now() - interval '3 days', last_activity_at = now() - interval '2 days' WHERE id = ?::uuid", practice);
        assertThat(attempts.finishDue()).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT finish_reason FROM attempt WHERE id = ?::uuid", String.class, mock)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT finish_reason FROM attempt WHERE id = ?::uuid", String.class, practice)).isEqualTo("ABANDONED");
        assertThat(attempts.finishDue()).isZero();
    }

    // --- adaptive (Step B) -------------------------------------------------------------------------------------------

    @Test
    void anAdaptiveExamChoosesEachQuestionAfterThePreviousAnswerAndRaisesTheLevel() throws Exception {
        MockHttpServletResponse started = expect(start("USER_FRIENDLY", List.of(HUMAN_BODY), "COUNT", 6), 201);
        String id = read(started, "$.id");
        assertThat((List<Object>) read(started, "$.questions")).hasSize(1);
        assertThat((Integer) read(started, "$.plannedCount")).isEqualTo(6);
        assertThat((Integer) read(started, "$.questions[0].level")).isEqualTo(2); // everyone starts at Medium

        for (int position = 1; position <= 6; position++) {
            MockHttpServletResponse now = expect(call(get("/api/attempts/" + id), token, null), 200);
            assertThat((List<Object>) read(now, "$.questions")).hasSize(position);
            expect(answer(id, position, List.of(letter(now, position, true))), 200);
        }
        MockHttpServletResponse all = expect(call(get("/api/attempts/" + id), token, null), 200);
        assertThat((List<Object>) read(all, "$.questions")).hasSize(6);
        // Five right answers on Human Body: the sixth question was chosen at the Hard level.
        assertThat((List<Integer>) read(all, "$.questions[*].level")).containsExactly(2, 2, 2, 2, 2, 3);
        assertThat(new HashSet<>((List<String>) read(all, "$.questions[*].topicId"))).containsOnly(HUMAN_BODY.toString());

        MockHttpServletResponse done = expect(call(post("/api/attempts/" + id + "/submit"), token, null), 200);
        assertThat((Integer) read(done, "$.result.correct")).isEqualTo(6);
        assertThat((String) read(done, "$.result.byTopic[0].levelLabel")).isEqualTo("Hard");

        MockHttpServletResponse progress = expect(call(get("/api/progress/exams/" + EXAM), token, null), 200);
        assertThat((Integer) read(progress, "$.answered")).isEqualTo(6);
        assertThat((Integer) read(progress, "$.topics[0].level")).isEqualTo(3);
        assertThat((String) read(progress, "$.topics[0].status")).isEqualTo("STRONG");
        assertThat((Integer) read(progress, "$.topics[0].levelTrend")).isEqualTo(1);
        assertThat((List<Object>) read(progress, "$.sessions")).hasSize(1);
        assertThat((String) read(expect(call(get("/api/progress/exams"), token, null), 200), "$[0].title")).isEqualTo("O/L Science");
    }

    @Test
    void anAdaptiveExamEndsEarlyWhenTheTopicRunsOutOfQuestions() throws Exception {
        // Only six Electricity questions exist; asking for ten plans six.
        MockHttpServletResponse started = expect(start("USER_FRIENDLY", List.of(ELECTRICITY), "COUNT", 10), 201);
        assertThat((Integer) read(started, "$.plannedCount")).isEqualTo(6);
    }

    @Test
    void wrongAnswersLowerTheLevelAndMarkTheTopicForWork() throws Exception {
        String id = read(expect(start("PRACTICE", List.of(ELECTRICITY), "COUNT", 5), 201), "$.id");
        MockHttpServletResponse attempt = expect(call(get("/api/attempts/" + id), token, null), 200);
        for (int position = 1; position <= 5; position++) {
            expect(answer(id, position, List.of(letter(attempt, position, false))), 200);
        }
        MockHttpServletResponse progress = expect(call(get("/api/progress/exams/" + EXAM), token, null), 200);
        assertThat((String) read(progress, "$.topics[0].levelLabel")).isEqualTo("Easy");
        assertThat((String) read(progress, "$.topics[0].status")).isEqualTo("NEEDS_WORK");
        assertThat((List<String>) read(progress, "$.focus")).containsExactly(ELECTRICITY.toString());
        // The session isn't finished, but checked practice answers already count.
        assertThat((List<Object>) read(progress, "$.sessions")).isEmpty();
    }

    @Test
    void mockAnswersCountOnlyOnceThePaperIsFinished() throws Exception {
        MockHttpServletResponse started = expect(start("MOCK", List.of(), "COUNT", 2), 201);
        String id = read(started, "$.id");
        expect(answer(id, 1, List.of(letter(started, 1, true))), 200);
        assertThat((Integer) read(expect(call(get("/api/progress/exams/" + EXAM), token, null), 200), "$.answered")).isZero();
        expect(call(post("/api/attempts/" + id + "/submit"), token, null), 200);
        assertThat((Integer) read(expect(call(get("/api/progress/exams/" + EXAM), token, null), 200), "$.answered")).isEqualTo(1);
        expect(call(get("/api/progress/exams"), null, null), 401);
    }

    @Test
    void theDashboardOverviewCountsTodaysAnswersAndTheStreak() throws Exception {
        MockHttpServletResponse empty = expect(call(get("/api/progress/overview").param("tz", "Asia/Colombo"), token, null), 200);
        assertThat((Integer) read(empty, "$.answered")).isZero();
        assertThat((Integer) read(empty, "$.streakDays")).isZero();
        assertThat((List<Object>) read(empty, "$.activity")).hasSize(14);

        MockHttpServletResponse started = expect(start("PRACTICE", List.of(ELECTRICITY), "COUNT", 5), 201);
        String id = read(started, "$.id");
        for (int position = 1; position <= 5; position++) {
            expect(answer(id, position, List.of(letter(started, position, false))), 200);
        }
        MockHttpServletResponse overview = expect(call(get("/api/progress/overview").param("tz", "Asia/Colombo"), token, null), 200);
        assertThat((Integer) read(overview, "$.answered")).isEqualTo(5);
        assertThat((Integer) read(overview, "$.accuracy")).isZero();
        assertThat((Integer) read(overview, "$.streakDays")).isEqualTo(1);
        assertThat((Integer) read(overview, "$.answeredThisWeek")).isEqualTo(5);
        assertThat((Integer) read(overview, "$.activity[13].answered")).isEqualTo(5);
        assertThat((String) read(overview, "$.focus[0].title")).isEqualTo("Electricity");
        assertThat((String) read(overview, "$.focus[0].examSlug")).isEqualTo("ol-science");
        assertThat((String) read(overview, "$.exams[0].title")).isEqualTo("O/L Science");

        // Practice on two earlier days, one of them yesterday: a three-day streak.
        jdbc.update("""
                UPDATE response SET answered_at = answered_at - (position - 1) * interval '1 day'
                WHERE attempt_id = ?::uuid AND position <= 3
                """, id);
        assertThat((Integer) read(expect(call(get("/api/progress/overview").param("tz", "Asia/Colombo"), token, null), 200),
                "$.streakDays")).isEqualTo(3);
        expect(call(get("/api/progress/overview").param("tz", "Mars/Olympus"), token, null), 400);
    }

    // --- stub ---------------------------------------------------------------------------------------------------------

    static Map<String, Object> option(String label, boolean correct) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("label", label);
        o.put("correct", correct);
        o.put("misconceptionId", null);
        return o;
    }

    // --- topic needs (Phase 11) --------------------------------------------------------------------------------------

    void practiseHumanBodyAllWrong(String studentToken, boolean asGuest, String visit) throws Exception {
        MockHttpServletRequestBuilder start = post(asGuest ? "/api/guest/attempts" : "/api/attempts");
        if (asGuest) {
            start.header("X-Guest-Token", visit);
        }
        MockHttpServletResponse started = expect(call(start, asGuest ? null : studentToken,
                startBody("PRACTICE", List.of(HUMAN_BODY), "COUNT", 6)), 201);
        String id = read(started, "$.id");
        for (int p = 1; p <= 6; p++) {
            MockHttpServletRequestBuilder put = put((asGuest ? "/api/guest/attempts/" : "/api/attempts/") + id + "/answers/" + p);
            if (asGuest) {
                put.header("X-Guest-Token", visit);
            }
            expect(call(put, asGuest ? null : studentToken, Map.of("selected", List.of(letter(started, p, false)))), 200);
        }
    }

    @Test
    void topicNeedsShowWhereStudentsStruggleAndQuestionsRunShort() throws Exception {
        jdbc.update("DELETE FROM attempt"); // other tests' answers would count too
        for (int s = 0; s < 3; s++) {
            practiseHumanBodyAllWrong(TestTokens.student(UUID.randomUUID()), false, null);
        }
        // A guest's answers never count.
        practiseHumanBodyAllWrong(null, true, guestVisit());

        String admin = TestTokens.admin(UUID.randomUUID());
        MockHttpServletResponse report = expect(call(get("/api/admin/progress/exams/" + EXAM + "/topic-needs"), admin, null), 200);
        assertThat((Integer) read(report, "$.activeStudents")).isEqualTo(3);
        assertThat((Integer) read(report, "$.rules.minStudents")).isEqualTo(3);
        assertThat((String) read(report, "$.topics[0].title")).isEqualTo("Human Body");
        assertThat((Integer) read(report, "$.topics[0].students.active")).isEqualTo(3);
        assertThat((Integer) read(report, "$.topics[0].students.needsWork")).isEqualTo(3);
        assertThat((Integer) read(report, "$.topics[0].students.atEasy")).isEqualTo(3);
        assertThat((Integer) read(report, "$.topics[0].students.answered")).isEqualTo(18);
        assertThat((Integer) read(report, "$.topics[0].supply.simple")).isEqualTo(2);
        assertThat((String) read(report, "$.topics[0].needs[0].kind")).isEqualTo("WEAK_TOPIC");
        assertThat((String) read(report, "$.topics[0].needs[0].difficulty")).isEqualTo("SIMPLE");
        assertThat((Integer) read(report, "$.topics[0].needs[0].count")).isEqualTo(20);
        assertThat((String) read(report, "$.topics[1].title")).isEqualTo("Electricity");
        assertThat((List<?>) read(report, "$.topics[1].needs")).isEmpty();
        // Counts only: no student is named.
        assertThat(report.getContentAsString()).doesNotContain("studentId");

        expect(call(get("/api/admin/progress/exams/" + EXAM + "/topic-needs"), token, null), 403);
    }

    @Test
    void examUsageCountsStudentsAndGuestsSoUsedExamsArentDeleted() throws Exception {
        jdbc.update("DELETE FROM attempt");
        practiseHumanBodyAllWrong(TestTokens.student(UUID.randomUUID()), false, null);
        practiseHumanBodyAllWrong(null, true, guestVisit());
        UUID unused = UUID.randomUUID();
        String admin = TestTokens.admin(UUID.randomUUID());
        MockHttpServletResponse usage = expect(call(get("/api/admin/progress/exam-usage?examIds=" + EXAM + "," + unused),
                admin, null), 200);
        assertThat((List<?>) read(usage, "$")).hasSize(1);
        assertThat((String) read(usage, "$[0].examId")).isEqualTo(EXAM.toString());
        assertThat((Integer) read(usage, "$[0].students")).isEqualTo(1);
        assertThat((Integer) read(usage, "$[0].attempts")).isEqualTo(2);
        expect(call(get("/api/admin/progress/exam-usage?examIds=" + EXAM), token, null), 403);
    }

    // --- guests (Phase 10) --------------------------------------------------------------------------------------------

    String guestVisit() throws Exception {
        MockHttpServletResponse visit = expect(call(post("/api/guest/sessions"), null, null), 201);
        assertThat((Integer) read(visit, "$.attemptsLeft")).isEqualTo(3);
        assertThat((Integer) read(visit, "$.maxQuestions")).isEqualTo(20);
        return read(visit, "$.token");
    }

    MockHttpServletResponse guest(MockHttpServletRequestBuilder request, String visitToken, Object body) throws Exception {
        if (visitToken != null) {
            request.header("X-Guest-Token", visitToken);
        }
        return call(request, null, body);
    }

    @Test
    void aGuestTakesAPracticeWithoutSigningInFromTheFreePublicBank() throws Exception {
        String visit = guestVisit();
        MockHttpServletResponse started = expect(guest(post("/api/guest/attempts"), visit,
                startBody("PRACTICE", List.of(HUMAN_BODY), "COUNT", 3)), 201);
        String id = read(started, "$.id");
        assertThat(started.getContentAsString()).doesNotContain("correctLabels");
        // Questions came from the guest (Free Public bank) delivery only; no free attempt of a student was counted.
        assertThat(CATALOG_CALLS).isNotEmpty().allMatch(path -> path.startsWith("/internal/guest/"));
        assertThat(DECISIONS_ASKED).isEmpty();
        Map<String, Object> row = jdbc.queryForMap("SELECT owner_kind, bank, access_reason, guest_session_id, student_id "
                + "FROM attempt WHERE id = ?::uuid", id);
        assertThat(row.get("owner_kind")).isEqualTo("GUEST");
        assertThat(row.get("bank")).isEqualTo("TRIAL");
        assertThat(row.get("access_reason")).isEqualTo("GUEST");
        assertThat(row.get("student_id")).isEqualTo(row.get("guest_session_id"));

        MockHttpServletResponse right = expect(guest(put("/api/guest/attempts/" + id + "/answers/1"), visit,
                Map.of("selected", List.of(letter(started, 1, true)))), 200);
        assertThat((Boolean) read(right, "$.review.correct")).isTrue();
        MockHttpServletResponse done = expect(guest(post("/api/guest/attempts/" + id + "/submit"), visit, null), 200);
        assertThat((String) read(done, "$.status")).isEqualTo("SCORED");
        assertThat((Integer) read(done, "$.result.correct")).isEqualTo(1);
        expect(guest(get("/api/guest/attempts/" + id), visit, null), 200);
        assertThat((List<String>) read(expect(guest(get("/api/guest/attempts"), visit, null), 200), "$[*].id"))
                .containsExactly(id);
        assertThat((Integer) read(expect(guest(get("/api/guest/session"), visit, null), 200), "$.attemptsLeft"))
                .isEqualTo(2);
    }

    @Test
    void guestsAndStudentsCanOnlyReachTheirOwnAttempts() throws Exception {
        String visit = guestVisit();
        String guestAttempt = read(expect(guest(post("/api/guest/attempts"), visit,
                startBody("PRACTICE", List.of(), "COUNT", 2)), 201), "$.id");
        String studentAttempt = read(expect(start("PRACTICE", List.of(), "COUNT", 2), 201), "$.id");

        String otherVisit = guestVisit();
        expect(guest(get("/api/guest/attempts/" + guestAttempt), otherVisit, null), 404);
        expect(guest(post("/api/guest/attempts/" + guestAttempt + "/submit"), otherVisit, null), 404);
        expect(guest(get("/api/guest/attempts/" + studentAttempt), visit, null), 404);
        expect(call(get("/api/attempts/" + guestAttempt), token, null), 404);

        assertThat((String) read(expect(guest(get("/api/guest/attempts/" + guestAttempt), null, null), 401), "$.code"))
                .isEqualTo("GUEST_SESSION_INVALID");
        expect(guest(get("/api/guest/attempts/" + guestAttempt), "not-a-real-visit", null), 401);
        // A student's own history never shows guest attempts.
        assertThat((List<String>) read(expect(call(get("/api/attempts"), token, null), 200), "$[*].id"))
                .doesNotContain(guestAttempt);
    }

    @Test
    void guestLimitsAreKept() throws Exception {
        String visit = guestVisit();
        expect(guest(post("/api/guest/attempts"), visit, startBody("PRACTICE", List.of(), "COUNT", 21)), 400);
        expect(guest(post("/api/guest/attempts"), visit, startBody("PRACTICE", List.of(), "TIME", 31)), 400);
        for (int i = 0; i < 3; i++) {
            expect(guest(post("/api/guest/attempts"), visit, startBody("PRACTICE", List.of(), "COUNT", 1)), 201);
        }
        MockHttpServletResponse fourth = expect(guest(post("/api/guest/attempts"), visit,
                startBody("PRACTICE", List.of(), "COUNT", 1)), 403);
        assertThat((String) read(fourth, "$.code")).isEqualTo("GUEST_LIMIT_REACHED");
        // Refused starts don't use up attempts: the three above were counted, nothing more.
        assertThat(jdbc.queryForObject("SELECT attempts_used FROM guest_session ORDER BY created_at DESC LIMIT 1",
                Integer.class)).isEqualTo(3);
    }

    @Test
    void guestsOnlyGetExamsOpenedToThem() throws Exception {
        String visit = guestVisit();
        GUEST_OPEN.set(false);
        MockHttpServletResponse refused = expect(guest(post("/api/guest/attempts"), visit,
                startBody("PRACTICE", List.of(), "COUNT", 2)), 404);
        assertThat((String) read(refused, "$.code")).isEqualTo("EXAM_UNAVAILABLE");
        assertThat((Integer) read(expect(guest(get("/api/guest/session"), visit, null), 200), "$.attemptsLeft"))
                .isEqualTo(3);
    }

    @Test
    void anEndedVisitCantStartAttemptsAndOldVisitsAreDeleted() throws Exception {
        String visit = guestVisit();
        String id = read(expect(guest(post("/api/guest/attempts"), visit,
                startBody("PRACTICE", List.of(), "COUNT", 2)), 201), "$.id");
        UUID visitId = jdbc.queryForObject("SELECT guest_session_id FROM attempt WHERE id = ?::uuid", UUID.class, id);
        jdbc.update("UPDATE guest_session SET created_at = now() - interval '3 hours', expires_at = now() - interval '1 hour' "
                + "WHERE id = ?", visitId);
        assertThat((String) read(expect(guest(post("/api/guest/attempts"), visit,
                startBody("PRACTICE", List.of(), "COUNT", 2)), 403), "$.code")).isEqualTo("GUEST_LIMIT_REACHED");
        expect(guest(get("/api/guest/attempts/" + id), visit, null), 200); // results stay readable for now

        jdbc.update("UPDATE guest_session SET created_at = now() - interval '8 days', expires_at = now() - interval '7 days' "
                + "WHERE id = ?", visitId);
        assertThat(guests.deleteOld()).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attempt WHERE id = ?::uuid", Integer.class, id)).isZero();
        expect(guest(get("/api/guest/attempts/" + id), visit, null), 401);
    }


    static Map<String, Object> mode(String mode, Integer timeLimit, String feedback) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mode", mode);
        m.put("enabled", true);
        m.put("defaultCount", 10);
        m.put("minCount", 1);
        m.put("maxCount", 30);
        m.put("timeLimitSeconds", timeLimit);
        m.put("shuffleQuestions", true);
        m.put("shuffleOptions", true);
        m.put("feedbackTiming", feedback);
        m.put("negativeMark", 0);
        m.put("passMarkPct", 50);
        m.put("allowTopicChoice", true);
        m.put("adaptiveEnabled", false);
        m.put("difficultyMix", Map.of("simple", 30, "medium", 50, "hard", 20));
        m.put("freeAttempts", 3);
        return m;
    }

    static Map<String, Object> pool() {
        Map<String, Object> pool = new LinkedHashMap<>();
        pool.put("examId", EXAM.toString());
        pool.put("title", "O/L Science");
        pool.put("slug", "ol-science");
        pool.put("status", EXAM_STATUS.get());
        pool.put("modes", List.of(mode("PRACTICE", null, "IMMEDIATE"),
                mode("MOCK", 3600, MOCK_FEEDBACK_IMMEDIATE.get() ? "IMMEDIATE" : "AFTER_SUBMIT"),
                mode("USER_FRIENDLY", null, "IMMEDIATE")));
        pool.put("topics", List.of(
                Map.of("id", HUMAN_BODY.toString(), "title", "Human Body", "subjectId", EXAM.toString(), "subjectTitle", "Science"),
                Map.of("id", ELECTRICITY.toString(), "title", "Electricity", "subjectId", EXAM.toString(), "subjectTitle", "Science")));
        pool.put("questions", QUESTIONS);
        return pool;
    }

    static Map<String, Object> content(String versionId) {
        Map<String, Object> c = new LinkedHashMap<>();
        Map<String, Object> q = QUESTIONS.stream().filter(x -> x.get("versionId").equals(versionId)).findFirst().orElseThrow();
        c.put("versionId", versionId);
        c.put("questionId", q.get("questionId"));
        c.put("stemHtml", "<p>Question " + versionId + "</p>");
        c.put("stemMediaUrl", null);
        c.put("stemMediaAlt", null);
        c.put("options", List.of("A", "B", "C", "D").stream().map(l -> {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("label", l);
            o.put("bodyHtml", "opt-" + l);
            o.put("mediaUrl", null);
            o.put("mediaAlt", null);
            return o;
        }).toList());
        c.put("explanationHtml", "<p>Because.</p>");
        c.put("keyPoints", List.of("Remember this"));
        c.put("definitions", List.of(Map.of("term", "Term", "meaning", "Meaning")));
        return c;
    }

    // --- reliability checks from the pre-deployment review (Dec 2026) -------------------------------------------------

    /**
     * Two mock starts for the same exam at the same moment (a double click, two tabs): only one attempt can exist, so
     * only one free attempt or plan use may be counted. Today both starts ask subscription-service to count an attempt
     * before the insert, and the start that loses the insert is refused without giving its use back.
     */
    @Test
    void aMockStartThatIsRefusedDoesNotUseUpAnAttempt() throws Exception {
        DECISION_DELAY_MS.set(400);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Integer> startOne = () -> start("MOCK", List.of(HUMAN_BODY), "COUNT", 3).getStatus();
            List<java.util.concurrent.Future<Integer>> results = pool.invokeAll(List.of(startOne, startOne));
            List<Integer> statuses = new ArrayList<>();
            for (java.util.concurrent.Future<Integer> f : results) {
                statuses.add(f.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        int created = jdbc.queryForObject("SELECT count(*) FROM attempt WHERE student_id = ?", Integer.class, student);
        assertThat(created).isEqualTo(1);
        List<String> counted = DECISIONS_ASKED.stream().filter(d -> d.get("consume").asBoolean())
                .map(d -> d.get("attemptId").asString()).toList();
        assertThat(counted).as("attempts counted by subscription-service vs attempts that exist").hasSize(created);
    }

    private static boolean authorised(HttpExchange ex) {
        return String.valueOf(ex.getRequestHeaders().getFirst("Authorization")).startsWith("Bearer ");
    }

    private static HttpServer startStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/.well-known/jwks.json", ex -> send(ex, 200, TestTokens.jwksJson()));
            server.createContext("/oauth2/token", ex -> {
                String expected = "Basic " + java.util.Base64.getEncoder().encodeToString(
                        ("assessment-service:" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
                if (!expected.equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                    send(ex, 401, "{\"error\":\"invalid_client\"}");
                    return;
                }
                String t = TestTokens.builder().subject("assessment-service").roles(PlatformJwt.ROLE_SERVICE)
                        .scope("catalog.internal billing.access").build();
                send(ex, 200, "{\"access_token\":\"" + t + "\",\"token_type\":\"Bearer\",\"expires_in\":300}");
            });
            server.createContext("/internal/exams/", ex -> {
                CATALOG_CALLS.add(ex.getRequestURI().getPath());
                if (!authorised(ex)) {
                    send(ex, 401, "{}");
                    return;
                }
                if (!ex.getRequestURI().getPath().contains(EXAM.toString())) {
                    send(ex, 404, "{\"code\":\"NOT_FOUND\"}");
                    return;
                }
                send(ex, 200, MAPPER.writeValueAsString(pool()));
            });
            server.createContext("/internal/guest/exams/", ex -> {
                CATALOG_CALLS.add(ex.getRequestURI().getPath());
                if (!authorised(ex)) {
                    send(ex, 401, "{}");
                    return;
                }
                if (!GUEST_OPEN.get() || !ex.getRequestURI().getPath().contains(EXAM.toString())) {
                    send(ex, 404, "{\"code\":\"NOT_FOUND\"}");
                    return;
                }
                send(ex, 200, MAPPER.writeValueAsString(pool()));
            });
            server.createContext("/internal/guest/question-versions", ex -> {
                CATALOG_CALLS.add(ex.getRequestURI().getPath());
                JsonNode body = MAPPER.readTree(ex.getRequestBody().readAllBytes());
                List<Map<String, Object>> out = new ArrayList<>();
                body.get("versionIds").forEach(v -> out.add(content(v.asString())));
                send(ex, 200, MAPPER.writeValueAsString(out));
            });
            server.createContext("/internal/question-versions", ex -> {
                CATALOG_CALLS.add(ex.getRequestURI().getPath());
                if (!authorised(ex)) {
                    send(ex, 401, "{}");
                    return;
                }
                JsonNode body = MAPPER.readTree(ex.getRequestBody().readAllBytes());
                List<Map<String, Object>> out = new ArrayList<>();
                body.get("versionIds").forEach(v -> out.add(content(v.asString())));
                send(ex, 200, MAPPER.writeValueAsString(out));
            });
            server.createContext("/internal/access-decisions", ex -> {
                if (!authorised(ex)) {
                    send(ex, 401, "{}");
                    return;
                }
                DECISIONS_ASKED.add(MAPPER.readTree(ex.getRequestBody().readAllBytes()));
                try {
                    Thread.sleep(DECISION_DELAY_MS.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                send(ex, 200, MAPPER.writeValueAsString(DECISION.get()));
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
