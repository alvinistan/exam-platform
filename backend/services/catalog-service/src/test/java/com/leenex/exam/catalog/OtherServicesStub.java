package com.leenex.exam.catalog;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Stands in for assessment-, subscription-, knowledge- and content-service, which catalog-service asks before deleting a category.
 * Tests set the answers; {@link #reset()} goes back to "nothing uses it".
 */
final class OtherServicesStub {

    record Request(String method, String path, String authorization) {
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();
    volatile String attempts;
    volatile String billing;
    volatile String lessons;
    volatile boolean failing;
    private final HttpServer server;

    private OtherServicesStub(HttpServer server) {
        this.server = server;
        reset();
    }

    static OtherServicesStub start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            OtherServicesStub stub = new OtherServicesStub(server);
            server.createContext("/", stub::handle);
            server.start();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void reset() {
        requests.clear();
        attempts = "[]";
        billing = "{\"exams\": [], \"sold\": []}";
        lessons = "{\"nodes\": 0, \"publishedNodes\": 0}";
        failing = false;
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                exchange.getRequestHeaders().getFirst("Authorization")));
        String body;
        if (failing) {
            body = null;
        } else if (path.equals("/api/admin/progress/exam-usage")) {
            body = attempts;
        } else if (path.equals("/api/admin/billing/exam-usage")) {
            body = billing;
        } else if (path.startsWith("/api/admin/lessons/categories/")) {
            body = lessons;
        } else if (path.endsWith("/detach")) {
            body = "{\"curricula\": 2}";
        } else if (path.startsWith("/api/admin/ai/categories/")) {
            body = "{\"counts\": {\"curricula\": 2, \"books\": 3, \"papers\": 1, \"images\": 0, \"otherMaterials\": 0}}";
        } else {
            body = null;
        }
        byte[] bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(body == null ? 500 : 200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
