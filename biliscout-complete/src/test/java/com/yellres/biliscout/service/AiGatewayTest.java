package com.yellres.biliscout.service;

import com.sun.net.httpserver.HttpServer;
import com.yellres.biliscout.repository.ResearchStore;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class AiGatewayTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void triesPrimaryModelsFirstThenFallsBackToBackupProvider() throws IOException {
        List<String> primaryCalls = new CopyOnWriteArrayList<>();
        List<String> backupCalls = new CopyOnWriteArrayList<>();

        HttpServer primary = startServer(req -> {
            assertEquals("Bearer tokenhub-key", req.auth());
            String model = req.body().path("model").asString();
            primaryCalls.add(model);
            if ("th-primary".equals(model)) {
                return Response.json(400, Map.of("error", Map.of("code", "400001")));
            }
            return Response.json(429, Map.of("error", Map.of("code", "429")));
        });
        HttpServer backup = startServer(req -> {
            assertEquals("Bearer siliconflow-key", req.auth());
            String model = req.body().path("model").asString();
            backupCalls.add(model);
            return Response.json(200, completion(Map.of("ok", true, "via", model)));
        });
        try {
            AiGateway gateway = gateway(url(primary), "tokenhub-key", "th-primary", "th-second,th-third",
                    url(backup), "siliconflow-key", "sf-first,sf-second");

            AiGateway.Answer answer = gateway.askWithModel(1L, "rewrite", "prompt", Map.of("q", "dock"));
            assertEquals("sf-first", answer.model());
            assertTrue(answer.content().path("ok").asBoolean());
            assertEquals(List.of("th-primary", "th-second", "th-third"), primaryCalls);
            assertEquals(List.of("sf-first"), backupCalls);
        } finally {
            primary.stop(0);
            backup.stop(0);
        }
    }

    @Test
    void staysOnPrimaryProviderWhenSecondaryPrimaryModelSucceeds() throws IOException {
        List<String> primaryCalls = new CopyOnWriteArrayList<>();
        List<String> backupCalls = new CopyOnWriteArrayList<>();

        HttpServer primary = startServer(req -> {
            String model = req.body().path("model").asString();
            primaryCalls.add(model);
            if ("th-primary".equals(model)) {
                return Response.json(403, Map.of("error", Map.of("code", "403")));
            }
            return Response.json(200, completion(Map.of("ok", true)));
        });
        HttpServer backup = startServer(req -> {
            backupCalls.add(req.body().path("model").asString());
            return Response.json(200, completion(Map.of("ok", true)));
        });
        try {
            AiGateway gateway = gateway(url(primary), "tokenhub-key", "th-primary", "th-second",
                    url(backup), "siliconflow-key", "sf-first");

            AiGateway.Answer answer = gateway.askWithModel(2L, "rewrite", "prompt", Map.of("q", "dock"));
            assertEquals("th-second", answer.model());
            assertEquals(List.of("th-primary", "th-second"), primaryCalls);
            assertTrue(backupCalls.isEmpty());
        } finally {
            primary.stop(0);
            backup.stop(0);
        }
    }

    @Test
    void streamFallsBackToBackupProviderBeforeFirstLineEmitted() throws IOException {
        List<String> backupCalls = new CopyOnWriteArrayList<>();
        HttpServer primary = startServer(req -> Response.json(402, Map.of("error", Map.of("code", "quota"))));
        HttpServer backup = startServer(req -> {
            backupCalls.add(req.body().path("model").asString());
            String line = JSON.writeValueAsString(Map.of("text", "ok", "ids", List.of("id1"))) + "\n";
            String sse = "data: " + JSON.writeValueAsString(Map.of("choices",
                    List.of(Map.of("delta", Map.of("content", line))))) + "\n\ndata: [DONE]\n\n";
            return new Response(200, "text/event-stream", sse);
        });
        try {
            AiGateway gateway = gateway(url(primary), "tokenhub-key", "th-primary", "",
                    url(backup), "siliconflow-key", "sf-first");
            List<JsonNode> lines = new ArrayList<>();
            gateway.stream(3L, "followup", Map.of("q", "dock"), lines::add);
            assertEquals(1, lines.size());
            assertEquals("ok", lines.getFirst().path("text").asString());
            assertEquals(List.of("sf-first"), backupCalls);
        } finally {
            primary.stop(0);
            backup.stop(0);
        }
    }

    @Test
    void throwsConfigurationExceptionWhenAllTargetsRejectAuth() throws IOException {
        HttpServer primary = startServer(req -> Response.json(401, Map.of("error", "bad key")));
        HttpServer backup = startServer(req -> Response.json(403, Map.of("error", "forbidden")));
        try {
            AiGateway gateway = gateway(url(primary), "bad-th", "th-primary", "",
                    url(backup), "bad-sf", "sf-first");
            assertThrows(AiGateway.ConfigurationException.class,
                    () -> gateway.askWithModel(4L, "rewrite", "prompt", Map.of("q", "dock")));
        } finally {
            primary.stop(0);
            backup.stop(0);
        }
    }

    @Test
    void triesZhipuFreeTierBeforeSecondaryBackupProvider() throws IOException {
        List<String> zhipuCalls = new CopyOnWriteArrayList<>();
        List<String> backupCalls = new CopyOnWriteArrayList<>();

        HttpServer primary = startServer(req -> Response.json(402, Map.of("error", "quota exhausted")));
        HttpServer zhipu = startServer(req -> {
            assertEquals("Bearer zhipu-key", req.auth());
            String model = req.body().path("model").asString();
            zhipuCalls.add(model);
            if ("glm-4.7-flash".equals(model)) {
                return Response.json(429, Map.of("error", "rate limit"));
            }
            return Response.json(200, completion(Map.of("ok", true, "via", model)));
        });
        HttpServer backup = startServer(req -> {
            backupCalls.add(req.body().path("model").asString());
            return Response.json(200, completion(Map.of("ok", true)));
        });
        try {
            AiGateway gateway = new AiGateway(RestClient.builder(), JSON, mock(ResearchStore.class),
                    url(primary), "tokenhub-key", "th-primary", "",
                    url(zhipu), "zhipu-key", "glm-4.7-flash,glm-4.5-flash",
                    url(backup), "siliconflow-key", "sf-first",
                    "http://127.0.0.1:1", "", "text-embedding-v4");

            AiGateway.Answer answer = gateway.askWithModel(5L, "rewrite", "prompt", Map.of("q", "dock"));
            assertEquals("glm-4.5-flash", answer.model());
            assertEquals(List.of("glm-4.7-flash", "glm-4.5-flash"), zhipuCalls);
            assertTrue(backupCalls.isEmpty());
        } finally {
            primary.stop(0);
            zhipu.stop(0);
            backup.stop(0);
        }
    }

    private static AiGateway gateway(String url, String key, String model, String fallback,
                                     String backupUrl, String backupKey, String backupModel) {
        return new AiGateway(RestClient.builder(), JSON, mock(ResearchStore.class),
                url, key, model, fallback, backupUrl, backupKey, backupModel,
                "http://127.0.0.1:1", "", "text-embedding-v4");
    }

    private static Map<String, Object> completion(Map<String, Object> jsonContent) {
        return Map.of("choices", List.of(Map.of("finish_reason", "stop",
                "message", Map.of("content", JSON.writeValueAsString(jsonContent)))),
                "usage", Map.of("prompt_tokens", 5, "completion_tokens", 5));
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private record Request(String auth, JsonNode body) {}

    private record Response(int status, String contentType, String body) {
        static Response json(int status, Object payload) {
            return new Response(status, "application/json", JSON.writeValueAsString(payload));
        }
    }

    @FunctionalInterface
    private interface Handler {
        Response handle(Request request) throws IOException;
    }

    private static HttpServer startServer(Handler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            JsonNode body = JSON.readTree(exchange.getRequestBody().readAllBytes());
            Response res = handler.handle(new Request(auth, body));
            byte[] bytes = res.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", res.contentType());
            exchange.sendResponseHeaders(res.status(), bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return server;
    }
}
