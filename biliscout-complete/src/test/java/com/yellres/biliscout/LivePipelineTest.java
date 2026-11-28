package com.yellres.biliscout;

import com.sun.net.httpserver.HttpServer;
import com.yellres.biliscout.bilibili.BilibiliClient;
import com.yellres.biliscout.bilibili.BilibiliClient.CommentPage;
import com.yellres.biliscout.exception.BilibiliApiException;
import com.yellres.biliscout.repository.ResearchStore;
import com.yellres.biliscout.service.ResearchData.Comment;
import com.yellres.biliscout.service.ResearchData.Material;
import com.yellres.biliscout.service.ResearchTaskService;
import com.yellres.biliscout.service.VideoCollector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
    private static final String COMMENT_ID = BVID + "-c-123";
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
            String material = input.path("messages").path(1).path("content").asString();
            String sourceId = material.contains(COMMENT_ID) ? COMMENT_ID : CUE_ID;
            if (input.path("stream").asBoolean()) {
                String answer = JSON.writeValueAsString(Map.of("text", "记录肩宽和枕头高度", "ids", List.of(sourceId))) + "\n";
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
                if (material.contains("侧睡枕头怎么选？")) {
                    try {
                        assertTrue(RELEASE.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                output = Map.of("keywords", List.of("侧睡 枕头"));
            } else if (prompt.contains("evidenceId")) {
                output = Map.of("ad", false, "notes", List.of(Map.of("text", "肩宽影响高度",
                        "ids", List.of(CUE_ID, "fabricated"))));
            } else if (prompt.contains("从 B 站网友评论")) {
                output = Map.of("ad", true, "notes", List.of(Map.of("text", "有评论提到侧睡时感觉枕头偏低",
                        "ids", List.of(sourceId, "fabricated"))),
                        "products", List.of(Map.of("brand", "亚朵", "product", "二代低枕", "ids", List.of(sourceId),
                                        "feedback", List.of(
                                                Map.of("id", sourceId, "stance", "positive", "quote", "承托挺稳"),
                                                Map.of("id", sourceId, "stance", "negative", "quote", "侧睡时感觉偏低"),
                                                Map.of("id", sourceId, "stance", "negative", "quote", "虚构负面评价"),
                                                Map.of("id", sourceId, "stance", "positive", "quote", "承托挺稳"))),
                                Map.of("brand", "虚构品牌", "product", "", "ids", List.of(sourceId)),
                                Map.of("brand", "亚朵", "product", "虚构型号", "ids", List.of(sourceId)),
                                Map.of("brand", "亚朵", "product", "", "ids", List.of("fabricated"))));
            } else {
                String finding = sourceId.equals(COMMENT_ID) ? "有评论提到侧睡时感觉枕头偏低" : "肩宽影响高度";
                output = Map.of("overview", "视频中的测试条件", "findings",
                        List.of(Map.of("text", finding, "ids", List.of(sourceId)),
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

    @BeforeEach
    void clearTaskHistory() {
        for (String table : List.of("followup", "ai_call", "task_source", "report", "research_task")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    @Test
    void readsProductMentionsSavedBeforeRankingsWereAdded() {
        var product = JSON.readValue("""
                {"brand":"亚朵","product":"二代低枕","sources":[]}
                """, com.yellres.biliscout.service.ResearchData.ProductMention.class);
        assertNull(product.score());
        assertNull(product.rank());
        assertEquals(0, product.feedbackCount());
        assertTrue(product.reasons().isEmpty());
    }

    @Test
    void preservesFetchedCommentsWhenTheNextPageFails() {
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"aid\":20}"));
        when(bili.comments(20, "")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","like":4,"content":{"message":"首批评论"}}]
                """), "second"));
        when(bili.comments(20, "second")).thenThrow(new BilibiliApiException(412, "B 站限制访问"));

        var material = new VideoCollector(bili).collect(BVID);
        assertTrue(material.commentPagesIncomplete());
        assertEquals(List.of(new Comment("123", 4, "首批评论")), material.comments());
    }

    @Test
    void usesCommentsAsReportAndFollowupEvidenceWithoutSubtitles() throws Exception {
        when(bili.search(eq("侧睡 枕头"), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"枕头实测","play":800,"mid":1}]}}
                """));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"cid\":10,\"aid\":20}"));
        when(bili.tracks(BVID, 10)).thenReturn(JSON.readTree("[]"));
        when(bili.comments(20, "")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","like":4,"content":{"message":"亚朵二代低枕承托挺稳，侧睡时感觉偏低。"}}]
                """), "second"));
        when(bili.comments(20, "second")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","like":4,"content":{"message":"亚朵二代低枕承托挺稳，侧睡时感觉偏低。"}},
                 {"rpid_str":"124","like":3,"content":{"message":"第二页意见"}}]
                """), "third"));
        when(bili.comments(20, "third")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"125","like":1,"content":{"message":"第三页意见"}}]
                """), "fourth"));

        long id = tasks.create("评论里怎么说侧睡枕头？").id();
        var report = awaitReport(id);
        assertEquals(3, report.collectedComments());
        verify(bili, never()).comments(20, "fourth");
        assertEquals(1, report.noSubtitles());
        assertEquals(1, report.used());
        assertTrue(report.excluded().isEmpty());
        assertEquals(1, report.findings().size());
        var source = report.findings().getFirst().sources().getFirst();
        assertEquals(COMMENT_ID, source.id());
        assertNull(source.seconds());
        assertEquals("亚朵二代低枕承托挺稳，侧睡时感觉偏低。", source.commentText());
        assertEquals("https://www.bilibili.com/video/" + BVID + "/", source.url());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_call WHERE task_id=? AND operation='comment_analysis'",
                Integer.class, id));
        assertEquals(1, report.products().size());
        var product = report.products().getFirst();
        assertEquals("亚朵", product.brand());
        assertEquals("二代低枕", product.product());
        assertEquals(List.of(source), product.sources());
        // 只有一条评论有反馈，不够 2 个独立来源，不排名
        assertNull(product.rank());
        assertNull(product.score());
        assertEquals(2, product.feedbackCount());
        assertEquals(0, product.videoSources());
        assertEquals(1, product.commentSources());
        assertEquals(List.of("承托挺稳", "侧睡时感觉偏低"),
                product.reasons().stream().map(com.yellres.biliscout.service.ResearchData.ProductReason::quote).toList());

        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/tasks/" + id + "/followup"))
                .timeout(Duration.ofSeconds(12)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"question\":\"侧睡枕头会偏低吗？\"}")).build();
        var answer = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains(COMMENT_ID), answer.body());
        assertTrue(answer.body().contains("亚朵二代低枕承托挺稳，侧睡时感觉偏低。"), answer.body());
        assertFalse(answer.body().contains("证据无效"), answer.body());
        assertTrue(answer.body().contains("event:done"), answer.body());

        store.saveMaterial(BVID, new Material(List.of(), List.of(new Comment("123", 9, "更新的首批评论")), true));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM video_comment WHERE bvid=?", Integer.class, BVID));
        assertEquals(9, jdbc.queryForObject("SELECT likes FROM video_comment WHERE bvid=? AND comment_id='123'",
                Integer.class, BVID));
    }

    private void commentOnlyVideo() {
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"aid\":20}"));
        when(bili.comments(20, "")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","like":4,"content":{"message":"亚朵二代低枕承托挺稳，侧睡时感觉偏低。"}}]
                """), ""));
    }

    @Test
    void retriesSearchWithoutTimeRangeWhenBilibiliRejectsIt() throws Exception {
        when(bili.search(eq("侧睡 枕头"), anyInt(), longThat(after -> after > 0)))
                .thenReturn(JSON.readTree("{\"code\":-400,\"message\":\"请求错误\"}"));
        when(bili.search(eq("侧睡 枕头"), anyInt(), eq(0L))).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"枕头实测","play":800,"mid":1}]}}
                """));
        commentOnlyVideo();

        var report = awaitReport(tasks.create("时间筛选被拒时怎么办？").id());
        assertEquals(1, report.candidates());
        assertTrue(report.warnings().contains("B 站没有接受时间筛选，已改为本地按发布时间过滤。"),
                report.warnings().toString());
        // 被拒一次后，后面的搜索都不再带时间参数
        verify(bili, times(1)).search(eq("侧睡 枕头"), anyInt(), longThat(after -> after > 0));
    }

    @Test
    void searchesMorePagesWhenOldVideosAreFilteredOut() throws Exception {
        when(bili.search(eq("侧睡 枕头"), intThat(page -> page <= 2), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1yy411c7mE","title":"老视频","play":9,"mid":2,"pubdate":1600000000}]}}
                """));
        when(bili.search(eq("侧睡 枕头"), eq(3), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"枕头实测","play":800,"mid":1}]}}
                """));
        when(bili.search(eq("侧睡 枕头"), eq(4), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[]}}
                """));
        commentOnlyVideo();

        var report = awaitReport(tasks.create("老视频太多时多翻几页").id());
        assertEquals(1, report.candidates());
        assertTrue(report.warnings().contains("B 站返回了 1 个超出时间范围的视频，已跳过。"),
                report.warnings().toString());
        verify(bili).search(eq("侧睡 枕头"), eq(4), anyLong());
        verify(bili, never()).search(eq("侧睡 枕头"), eq(5), anyLong());
    }

    @Test
    void livePipelineUsesValidatedCitationsAndAppliesItsQuotaUnderConcurrency() throws Exception {
        when(bili.search(eq("侧睡 枕头"), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"枕头实测","play":800,"mid":1},
                {"bvid":"BV1yy411c7mE","title":"三年前的枕头评测","play":900,"mid":2,"pubdate":1600000000}]}}
                """));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"cid\":10,\"aid\":20}"));
        when(bili.tracks(BVID, 10)).thenReturn(JSON.readTree("""
                [{"lan":"zh-CN","subtitle_url":"https://fixture.hdslb.com/demo.json"}]
                """));
        when(bili.subtitle(anyString())).thenReturn(JSON.readTree("""
                [{"from":18,"to":26,"content":"对比时记录肩宽和枕头高度。"}]
                """));
        when(bili.comments(20, "")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","like":4,"content":{"message":"测试评论"}}]
                """), ""));

        long id = tasks.create("侧睡枕头怎么选？").id();
        try {
            assertEquals(id, tasks.create("侧睡枕头怎么选？").id());
        } finally {
            RELEASE.countDown();
        }
        var report = awaitReport(id);
        assertFalse(report.demo());
        assertEquals(1, report.candidates());
        // 默认只看近 180 天：时间范围传给了 B 站，半年前的视频在本地也被跳过
        long expectedAfter = System.currentTimeMillis() / 1000 - 180 * 86_400L;
        assertTrue(Math.abs(report.publishedAfter() - expectedAfter) < 600, "publishedAfter=" + report.publishedAfter());
        verify(bili, atLeastOnce()).search(eq("侧睡 枕头"), anyInt(), eq(report.publishedAfter()));
        assertTrue(report.warnings().contains("B 站返回了 1 个超出时间范围的视频，已跳过。"), report.warnings().toString());
        verify(bili, never()).detail("BV1yy411c7mE");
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
