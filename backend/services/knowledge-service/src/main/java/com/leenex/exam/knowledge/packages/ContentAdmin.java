package com.leenex.exam.knowledge.packages;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates lesson tree items in content-service (ADR-021) through its normal admin endpoint, with the signed-in admin's
 * own token, like the book autopilot does with the catalogue. content-service applies its own rules; its audit names
 * the admin. The token is used for this request only and never stored.
 */
@Component
public class ContentAdmin {

    private static final Logger log = LoggerFactory.getLogger(ContentAdmin.class);

    /** @param linked items made by hand that took an id (null from a content-service before 9 Dec 2026) */
    public record TreeImported(int created, int retitled, int unchanged, Integer linked) {
    }

    /** An item for the tree import: {@code nodeId} names an item made by hand that takes this id (9 Dec 2026). */
    public record ImportNode(String externalId, String parentExternalId, String title, String description, UUID nodeId) {
    }

    private final URI base;
    private final Duration timeout;
    private final JsonMapper json;
    private final HttpClient http;

    public ContentAdmin(@Value("${knowledge.content.url:http://localhost:8087}") URI base,
                        @Value("${knowledge.content.timeout:20s}") Duration timeout, JsonMapper json) {
        this.base = base;
        this.timeout = timeout;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    public TreeImported importTree(String bearer, UUID categoryId, UUID parentNodeId, List<PackageService.TreeItem> items) {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("parentNodeId", parentNodeId);
        body.put("nodes", items);
        JsonNode r = send(bearer, "POST", "/api/admin/lessons/categories/" + categoryId + "/tree-import", body,
                "The Learning service refused the chapters.");
        return json.treeToValue(r, TreeImported.class);
    }

    /** Creates or matches items from a syllabus; existing items keep their titles when {@code keepTitles}. */
    public TreeImported importNodes(String bearer, UUID categoryId, UUID parentNodeId, List<ImportNode> items,
                                    boolean keepTitles) {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("parentNodeId", parentNodeId);
        body.put("nodes", items);
        body.put("keepTitles", keepTitles);
        JsonNode r = send(bearer, "POST", "/api/admin/lessons/categories/" + categoryId + "/tree-import", body,
                "The Learning service refused the chapters.");
        return json.treeToValue(r, TreeImported.class);
    }

    /** A topic of a subtopic's section. */
    public record SectionTopic(UUID id, String title, boolean enabled) {
    }

    /** A section as it applies in one subtopic, with its topics. */
    public record ItemSection(UUID sectionId, String key, String name, boolean shown, List<SectionTopic> topics) {
    }

    /** The subtopic's sections in their order there (turned-off ones too), with their topics. */
    public List<ItemSection> itemSections(String bearer, UUID nodeId) {
        JsonNode r = send(bearer, "GET", "/api/admin/lessons/nodes/" + nodeId + "/topics", null,
                "The Learning service refused the request.");
        List<ItemSection> out = new java.util.ArrayList<>();
        for (JsonNode st : r.path("sections")) {
            JsonNode sec = st.path("section");
            JsonNode eff = sec.path("effective");
            List<SectionTopic> topics = new java.util.ArrayList<>();
            st.path("topics").forEach(t -> topics.add(new SectionTopic(UUID.fromString(t.path("id").asString()),
                    t.path("title").asString(), t.path("enabled").asBoolean(true))));
            out.add(new ItemSection(UUID.fromString(sec.path("sectionId").asString()), sec.path("key").asString(),
                    eff.path("name").isString() ? eff.path("name").asString() : sec.path("categoryName").asString(),
                    eff.path("enabled").asBoolean(false), List.copyOf(topics)));
        }
        return out;
    }

    /** Adds a topic to a subtopic's section; content-service applies its own rules. Returns the new topic's id. */
    public UUID createTopic(String bearer, UUID nodeId, UUID sectionId, String title) {
        JsonNode r = send(bearer, "POST", "/api/admin/lessons/nodes/" + nodeId + "/topics",
                java.util.Map.of("sectionId", sectionId, "title", title), "The Learning service refused the topic.");
        return UUID.fromString(r.path("id").asString());
    }

    /** A lesson tree item, as the prompt store needs it (Learning Phase 6). */
    public record TreeNode(UUID id, UUID parentId, int depth, String title, String externalId) {
    }

    /** A tree level: which one holds the chapter settings and which one (the deepest) holds sections. */
    public record TreeLevel(int depth, String key, String name, boolean holdsDisplaySettings, boolean holdsSections) {
    }

    public record Tree(List<TreeLevel> levels, List<TreeNode> nodes) {

        public java.util.Optional<TreeNode> node(UUID id) {
            return nodes.stream().filter(n -> n.id().equals(id)).findFirst();
        }

        public int chapterDepth() {
            return levels.stream().filter(TreeLevel::holdsDisplaySettings).mapToInt(TreeLevel::depth).findFirst()
                    .orElse(levels.size() - 1);
        }

        public int deepest() {
            return levels.isEmpty() ? -1 : levels.getLast().depth();
        }

        /** The item and everything above it, nearest first. */
        public List<TreeNode> chain(UUID id) {
            List<TreeNode> chain = new java.util.ArrayList<>();
            for (java.util.Optional<TreeNode> n = node(id); n.isPresent(); n = n.get().parentId() == null
                    ? java.util.Optional.empty() : node(n.get().parentId())) {
                chain.add(n.get());
            }
            return chain;
        }
    }

    /** The category's lesson tree, every state (admin view). 404 when Learning isn't set up. */
    public Tree tree(String bearer, UUID categoryId) {
        JsonNode r = send(bearer, "GET", "/api/admin/lessons/categories/" + categoryId + "/tree", null,
                "The Learning service refused the request.");
        List<TreeLevel> levels = new java.util.ArrayList<>();
        r.path("levels").forEach(l -> levels.add(new TreeLevel(l.path("depth").asInt(), l.path("key").asString(),
                l.path("name").asString(), l.path("holdsDisplaySettings").asBoolean(), l.path("holdsSections").asBoolean())));
        List<TreeNode> nodes = new java.util.ArrayList<>();
        r.path("nodes").forEach(n -> nodes.add(new TreeNode(UUID.fromString(n.path("id").asString()),
                n.path("parentId").isNull() || n.path("parentId").isMissingNode() ? null
                        : UUID.fromString(n.path("parentId").asString()),
                n.path("depth").asInt(), n.path("title").asString(),
                n.path("externalId").isNull() ? null : n.path("externalId").asString(null))));
        return new Tree(levels, nodes);
    }

    /** A category's learning sections: key, name and the blocks its lessons may use, in order. */
    public record Section(String key, String name, List<String> contentTypes) {
    }

    public List<Section> sections(String bearer, UUID categoryId) {
        JsonNode r = send(bearer, "GET", "/api/admin/lessons/categories/" + categoryId + "/sections", null,
                "The Learning service refused the request.");
        List<Section> sections = new java.util.ArrayList<>();
        r.path("sections").forEach(s -> {
            List<String> types = new java.util.ArrayList<>();
            s.path("contentTypes").forEach(t -> types.add(t.asString()));
            sections.add(new Section(s.path("key").asString(), s.path("name").asString(), List.copyOf(types)));
        });
        return sections;
    }

    /**
     * A lesson topic with its section's blocks and its document's versions (Learning Phase 8), as the Content Studio
     * reads it. 404 when the topic doesn't exist.
     */
    public JsonNode topicDocument(String bearer, UUID topicId) {
        return send(bearer, "GET", "/api/admin/lessons/topics/" + topicId + "/document", null,
                "The Learning service refused the request.");
    }

    private JsonNode send(String bearer, String method, String path, Object body, String refused) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base.toString().replaceAll("/+$", "") + path))
                .timeout(timeout)
                .header("Authorization", bearer == null ? "" : bearer);
        if (body == null) {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            b.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        }
        HttpResponse<String> r;
        try {
            r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            log.warn("Call to content-service {} failed: {}", path, e.toString());
            throw unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
        if (r.statusCode() == 200 || r.statusCode() == 201) {
            return json.readTree(r.body());
        }
        if (r.statusCode() >= 400 && r.statusCode() < 500) {
            String detail = refused;
            try {
                JsonNode problem = json.readTree(r.body());
                detail = problem.path("detail").asString(detail);
            } catch (RuntimeException ignored) {
                // keep the general message
            }
            ProblemCode code = switch (r.statusCode()) {
                case 404 -> ProblemCode.NOT_FOUND;
                case 409 -> ProblemCode.CONFLICT;
                case 403 -> ProblemCode.FORBIDDEN;
                default -> ProblemCode.VALIDATION_FAILED;
            };
            throw new ApiException(code, detail, Map.of());
        }
        log.warn("content-service {} answered {}", path, r.statusCode());
        throw unavailable();
    }

    private static ApiException unavailable() {
        return new ApiException(ProblemCode.SERVICE_UNAVAILABLE, "The Learning service didn't answer. Try again in a moment.");
    }
}
