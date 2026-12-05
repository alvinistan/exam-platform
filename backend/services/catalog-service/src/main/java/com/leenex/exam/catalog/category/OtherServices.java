package com.leenex.exam.catalog.category;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * What the other services know about a category's exams, asked before deleting it. Each call carries the signed-in
 * admin's own token, so the other service checks the admin's role itself; catalog-service has no rights of its own
 * there. Any failure stops the deletion before anything is deleted.
 */
@Component
public class OtherServices {

    /** Attempts on one exam (assessment-service). */
    public record Attempts(UUID examId, int students, int attempts) {
    }

    /** Students who used or bought one exam (subscription-service). */
    public record ExamUse(UUID examId, int students) {
    }

    /** A plan or offer that includes the exams or is grouped under the category. */
    public record Sold(String kind, UUID id, String name) {
    }

    public record Billing(List<ExamUse> exams, List<Sold> sold) {
    }

    /** What knowledge-service files under the category (books, papers, AI settings). */
    public record KnowledgeCounts(int curricula, int books, int papers, int images, int otherMaterials) {
    }

    private record KnowledgeOverview(KnowledgeCounts counts) {
    }

    private record Detached(int curricula) {
    }

    /** What the Learning area (content-service) holds under the category: lesson tree items, and how many are live. */
    public record LessonUsage(int nodes, int publishedNodes) {
    }

    private final RestClient assessment;
    private final RestClient subscription;
    private final RestClient knowledge;
    private final RestClient content;

    public OtherServices(@Value("${catalog.services.assessment-url:http://localhost:8083}") String assessmentUrl,
                         @Value("${catalog.services.subscription-url:http://localhost:8085}") String subscriptionUrl,
                         @Value("${catalog.services.knowledge-url:http://localhost:8086}") String knowledgeUrl,
                         @Value("${catalog.services.content-url:http://localhost:8087}") String contentUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.assessment = RestClient.builder().baseUrl(assessmentUrl).requestFactory(factory).build();
        this.subscription = RestClient.builder().baseUrl(subscriptionUrl).requestFactory(factory).build();
        this.knowledge = RestClient.builder().baseUrl(knowledgeUrl).requestFactory(factory).build();
        this.content = RestClient.builder().baseUrl(contentUrl).requestFactory(factory).build();
    }

    public List<Attempts> attempts(List<UUID> examIds, String authorization) {
        if (examIds.isEmpty()) {
            return List.of();
        }
        return call("the exam service", () -> List.of(assessment.get()
                .uri("/api/admin/progress/exam-usage?examIds={ids}", ids(examIds))
                .header(HttpHeaders.AUTHORIZATION, authorization).retrieve().body(Attempts[].class)));
    }

    public Billing billing(UUID categoryId, List<UUID> examIds, String authorization) {
        return call("the subscription service", () -> subscription.get()
                .uri("/api/admin/billing/exam-usage?examIds={ids}&categoryId={c}", ids(examIds), categoryId)
                .header(HttpHeaders.AUTHORIZATION, authorization).retrieve().body(Billing.class));
    }

    public KnowledgeCounts knowledge(UUID categoryId, String authorization) {
        return call("the AI content service", () -> knowledge.get().uri("/api/admin/ai/categories/{c}", categoryId)
                .header(HttpHeaders.AUTHORIZATION, authorization).retrieve().body(KnowledgeOverview.class)).counts();
    }

    /** Curricula leave the category in knowledge-service; returns how many did. Safe to repeat. */
    public int detachKnowledge(UUID categoryId, String authorization) {
        return call("the AI content service", () -> knowledge.post().uri("/api/admin/ai/categories/{c}/detach", categoryId)
                .header(HttpHeaders.AUTHORIZATION, authorization).retrieve().body(Detached.class)).curricula();
    }

    public LessonUsage lessons(UUID categoryId, String authorization) {
        return call("the Learning service", () -> content.get().uri("/api/admin/lessons/categories/{c}/usage", categoryId)
                .header(HttpHeaders.AUTHORIZATION, authorization).retrieve().body(LessonUsage.class));
    }

    /** Removes the category's lesson tree in content-service; returns what it held. Safe to repeat. */
    public LessonUsage purgeLessons(UUID categoryId, String authorization) {
        return call("the Learning service", () -> content.post().uri("/api/admin/lessons/categories/{c}/purge", categoryId)
                .header(HttpHeaders.AUTHORIZATION, authorization).retrieve().body(LessonUsage.class));
    }

    private static String ids(List<UUID> examIds) {
        return examIds.stream().map(UUID::toString).collect(Collectors.joining(","));
    }

    private static <T> T call(String service, java.util.function.Supplier<T> request) {
        try {
            T result = request.get();
            if (result == null) {
                throw new RestClientException("empty answer");
            }
            return result;
        } catch (RestClientException e) {
            throw new ApiException(ProblemCode.SERVICE_UNAVAILABLE,
                    "Couldn't ask " + service + " whether this category is in use, so nothing was deleted. Try again in"
                            + " a minute.");
        }
    }
}
