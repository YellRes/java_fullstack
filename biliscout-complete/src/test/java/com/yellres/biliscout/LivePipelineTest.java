package com.yellres.biliscout;

import com.sun.net.httpserver.HttpServer;
import com.yellres.biliscout.bilibili.BilibiliClient;
import com.yellres.biliscout.repository.ResearchStore;
import com.yellres.biliscout.service.ResearchTaskService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ActiveProfiles("demo")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"scout.demo=false", "scout.daily-limit=5",
        "spring.datasource.url=jdbc:h2:mem:livefixture;MODE=MySQL;DB_CLOSE_DELAY=-1"})
class LivePipelineTest {
    private static final String BVID = "BV1xx411c7mD";
    private static final String CUE_ID = BVID + "-1";
    private static final CountDownLatch RELEASE = new CountDownLatch(1);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static HttpServer provider;

    @Autowired ResearchTaskService tasks;
    @Autowired ResearchStore store;
    @Autowired JdbcTemplate jdbc;
    @LocalServerPort int port;
    @MockitoBean BilibiliClient bili;

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry props) throws IOException {
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/chat/completions", exchange -> {
            var input = JSON.readTree(exchange.getRequestBody().readAllBytes());
            if (input.path("stream").asBoolean()) {
                String answer = JSON.writeValueAsString(Map.of("text", "记录肩宽和枕头高度", "ids", List.of(CUE_ID))) + "\n";
                String bad = JSON.writeValueAsString(Map.of("text", "证据无效", "ids", List.of("fabricated"))) + "\n";
                StringBuilder events = new StringBuilder();
                for (String delta : List.of(answer.substring(0, 12), answer.substring(12), bad)) {
                    events.append("data: ").append(JSON.writeValueAsString(Map.of("choices",
                            List.of(Map.of("delta", Map.of("content", delta)))))).append("\n\n");
                }
                byte[] bytes = events.append("data: [DONE]\n\n").toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, bytes.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
                return;
            }
            String prompt = input.path("messages").path(0).path("content").asString();
            Map<String, ?> output;
            if (prompt.contains("1 至 3")) {
                try {
                    assertTrue(RELEASE.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                output = Map.of("keywords", List.of("侧睡 枕头"));
            } else if (prompt.contains("evidenceId")) {
                output = Map.of("ad", false, "notes", List.of(Map.of("text", "肩宽影响高度",
                        "ids", List.of(CUE_ID, "fabricated"))));
            } else {
                output = Map.of("overview", "视频中的测试条件", "findings",
                        List.of(Map.of("text", "肩宽影响高度", "ids", List.of(CUE_ID)),
                                Map.of("text", "应被过滤", "ids", List.of("fabricated"))));
            }
            byte[] bytes = JSON.writeValueAsString(Map.of("choices", List.of(Map.of("finish_reason", "stop", "message",
                    Map.of("content", JSON.writeValueAsString(output)))), "usage",
                    Map.of("prompt_tokens", 10, "completion_tokens", 20))).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        provider.start();
        props.add("scout.ai.url", () -> "http://127.0.0.1:" + provider.getAddress().getPort());
        props.add("scout.ai.key", () -> "offline-test");
        props.add("scout.embedding.key", () -> "");
    }

    @AfterAll
    static void stopProvider() {
        provider.stop(0);
    }

    @Test
    void livePipelineUsesValidatedCitationsAndAppliesItsQuotaUnderConcurrency() throws Exception {
        when(bili.search(eq("侧睡 枕头"), anyInt())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"枕头实测","play":800,"mid":1}]}}
                """));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"cid\":10,\"aid\":20}"));
        when(bili.tracks(BVID, 10)).thenReturn(JSON.readTree("""
                [{"lan":"zh-CN","subtitle_url":"https://fixture.hdslb.com/demo.json"}]
                """));
        when(bili.subtitle(anyString())).thenReturn(JSON.readTree("""
                [{"from":18,"to":26,"content":"对比时记录肩宽和枕头高度。"}]
                """));
        when(bili.comments(20)).thenReturn(JSON.readTree("""
                [{"rpid_str":"123","like":4,"content":{"message":"测试评论"}}]
                """));

        long id = tasks.create("侧睡枕头怎么选？").id();
        try {
            assertEquals(id, tasks.create("侧睡枕头怎么选？").id());
        } finally {
            RELEASE.countDown();
        }
        var report = awaitReport(id);
        assertFalse(report.demo());
        assertEquals(1, report.candidates());
        assertEquals(1, report.findings().size());
        assertEquals("https://www.bilibili.com/video/" + BVID + "/?p=1&t=18",
                report.findings().getFirst().sources().getFirst().url());
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM ai_call WHERE task_id=? AND prompt_tokens=10",
                Integer.class, id));
        verify(bili, times(1)).detail(BVID);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/tasks/" + id + "/followup"))
                .timeout(Duration.ofSeconds(12)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"question\":\"怎么比较肩宽？\"}")).build();
        var answer = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("记录肩宽和枕头高度"), answer.body());
        assertFalse(answer.body().contains("证据无效"), answer.body());
        assertTrue(answer.body().contains("event:done"), answer.body());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM followup WHERE task_id=?", Integer.class, id));

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var submissions = java.util.stream.IntStream.range(0, 100).mapToObj(i -> threads.submit(() -> {
                try {
                    return tasks.create("并发测试 #" + i).id();
                } catch (org.springframework.web.server.ResponseStatusException e) {
                    assertEquals(429, e.getStatusCode().value());
                    return 0L;
                }
            })).toList();
            int accepted = 0;
            for (var submission : submissions) {
                long taskId = submission.get(15, TimeUnit.SECONDS);
                if (taskId != 0) {
                    accepted++;
                    awaitReport(taskId);
                }
            }
            assertEquals(4, accepted);
            assertEquals(5, store.history().size());
        }
    }

    private com.yellres.biliscout.service.ResearchData.Report awaitReport(long id) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        while (System.nanoTime() < deadline) {
            var task = tasks.getById(id);
            if (task.finished()) {
                assertEquals("DONE", task.status().name(), task.error());
                return tasks.report(id);
            }
            Thread.sleep(40);
        }
        throw new AssertionError("Task did not finish: " + id);
    }
}
