package com.leenex.exam.content.practice;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Exam Practice links (Learning Phase 10, D3): managed by admins, offered to students on a subtopic's page. */
@RestController
public class ExamLinkController {

    public record LinkInput(@NotNull UUID examId, @NotNull @Size(max = 50) List<@NotNull UUID> topicIds) {
    }

    private final ExamLinkService links;

    public ExamLinkController(ExamLinkService links) {
        this.links = links;
    }

    @GetMapping("/api/admin/lessons/nodes/{nodeId}/exam-topics")
    public ExamLinkService.NodeLinks get(@PathVariable UUID nodeId) {
        return links.forNode(nodeId);
    }

    /** Replaces this subtopic's topics of one exam (an empty list unlinks the exam). */
    @PutMapping("/api/admin/lessons/nodes/{nodeId}/exam-topics")
    public ExamLinkService.NodeLinks put(@PathVariable UUID nodeId, @Valid @RequestBody LinkInput in,
                                         @RequestHeader("Authorization") String bearer) {
        return links.link(nodeId, in.examId(), in.topicIds(), bearer, CurrentUser.id());
    }

    /** Signed in: the published exams and topics to practise for this subtopic. */
    @GetMapping("/api/lessons/subtopics/{nodeId}/practice")
    public List<ExamLinkService.PracticeExam> practice(@PathVariable UUID nodeId) {
        return links.practice(nodeId);
    }
}
