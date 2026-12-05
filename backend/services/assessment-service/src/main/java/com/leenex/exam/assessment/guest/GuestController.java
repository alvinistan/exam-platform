package com.leenex.exam.assessment.guest;

import com.leenex.exam.assessment.attempt.AttemptController.AnswerRequest;
import com.leenex.exam.assessment.attempt.AttemptController.StartRequest;
import com.leenex.exam.assessment.attempt.AttemptService;
import com.leenex.exam.assessment.attempt.AttemptService.AnswerInput;
import com.leenex.exam.assessment.attempt.AttemptService.StartInput;
import com.leenex.exam.assessment.attempt.AttemptService.Started;
import com.leenex.exam.assessment.attempt.AttemptViews.AttemptSummary;
import com.leenex.exam.assessment.attempt.AttemptViews.AttemptView;
import com.leenex.exam.assessment.attempt.AttemptViews.QuestionView;
import jakarta.validation.Valid;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Guest exams (Phase 10, contract tag Guests): no sign-in. A visit is started first; its token goes in the
 * {@value #TOKEN_HEADER} header of every other request. Attempts of another visit answer 404. The gateway limits how
 * often one address can start visits and attempts.
 */
@RestController
@RequestMapping("/api/guest")
public class GuestController {

    public static final String TOKEN_HEADER = "X-Guest-Token";

    /** A visit, as the guest sees it. The token is only returned once, when the visit starts. */
    public record VisitView(String token, OffsetDateTime expiresAt, boolean open, int attemptsLeft, int maxAttempts,
                            int maxQuestions, int maxMinutes) {
    }

    private final GuestSessions visits;
    private final AttemptService attempts;

    public GuestController(GuestSessions visits, AttemptService attempts) {
        this.visits = visits;
        this.attempts = attempts;
    }

    private VisitView view(GuestSessions.Visit v, String token) {
        return new VisitView(token, v.expiresAt(), v.open(), v.open() ? v.attemptsLeft() : 0, v.maxAttempts(),
                visits.settings().maxQuestions(), visits.settings().maxMinutes());
    }

    @PostMapping("/sessions")
    public ResponseEntity<VisitView> startVisit() {
        GuestSessions.Created created = visits.create();
        return ResponseEntity.status(HttpStatus.CREATED).body(view(created.visit(), created.token()));
    }

    @GetMapping("/session")
    public VisitView visit(@RequestHeader(value = TOKEN_HEADER, required = false) String token) {
        return view(visits.require(token), null);
    }

    @PostMapping("/attempts")
    public ResponseEntity<AttemptView> start(@RequestHeader(value = TOKEN_HEADER, required = false) String token,
                                             @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                             @Valid @RequestBody StartRequest in) {
        Started started = attempts.startAsGuest(visits.require(token), new StartInput(in.examId(), in.mode(),
                in.topicIds() == null ? List.of() : in.topicIds(), in.sizeBy(), in.questionCount(), in.minutes()), key);
        return ResponseEntity.status(started.created() ? HttpStatus.CREATED : HttpStatus.OK).body(started.view());
    }

    @GetMapping("/attempts")
    public List<AttemptSummary> history(@RequestHeader(value = TOKEN_HEADER, required = false) String token) {
        return attempts.history(visits.require(token).id(), null);
    }

    @GetMapping("/attempts/{attemptId}")
    public AttemptView get(@RequestHeader(value = TOKEN_HEADER, required = false) String token,
                           @PathVariable UUID attemptId) {
        return attempts.view(visits.require(token).id(), attemptId);
    }

    @PutMapping("/attempts/{attemptId}/answers/{position}")
    public QuestionView answer(@RequestHeader(value = TOKEN_HEADER, required = false) String token,
                               @PathVariable UUID attemptId, @PathVariable int position,
                               @Valid @RequestBody AnswerRequest in) {
        return attempts.answer(visits.require(token).id(), attemptId, position,
                new AnswerInput(in.selected(), in.flagged(), in.timeSpentMs()));
    }

    @PostMapping("/attempts/{attemptId}/submit")
    public AttemptView submit(@RequestHeader(value = TOKEN_HEADER, required = false) String token,
                              @PathVariable UUID attemptId) {
        return attempts.submit(visits.require(token).id(), attemptId);
    }
}
