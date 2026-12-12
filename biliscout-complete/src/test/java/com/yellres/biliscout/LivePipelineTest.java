package com.yellres.biliscout;

import com.sun.net.httpserver.HttpServer;
import com.yellres.biliscout.bilibili.BilibiliClient;
import com.yellres.biliscout.bilibili.BilibiliClient.CommentPage;
import com.yellres.biliscout.exception.BilibiliApiException;
import com.yellres.biliscout.repository.ResearchStore;
import com.yellres.biliscout.service.ResearchData.Comment;
import com.yellres.biliscout.service.ResearchData.Material;
import com.yellres.biliscout.service.ResearchData.RiskKind;
import com.yellres.biliscout.service.ResearchTaskService;
import com.yellres.biliscout.service.VideoCollector;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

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
    private static final String COMPARISON = "小米18pro 还是 荣耀300？";
    private static final String RISK_QUESTION = "侧睡枕头的来源可信度怎么样？";
    private static final String PROMOTION_QUOTE = "用我的专属券码下单";
    private static final String CLEAN_COMMENT_ID = BVID + "-c-128";
    private static final String BUDGET_QUESTION = "200元以内的机械键盘";
    private static final String LINGERIE_QUESTION = "200元以内的情趣内衣";
    private static final String NOODLE_QUESTION = "韩式 泡面推荐";
    private static final String HUB_QUESTION = "mac 上好用的拓展坞";
    private static final String BUILD_QUESTION = "2026 年 3a 大作 装机清单 和价格";
    private static final String VENUE_QUESTION = "无锡 2026 网咖值得去";
    private static final String SHORT_VENUE_QUESTION = "无锡市 网咖 2026";
    private static final String IMAX_QUESTION = "无锡 imax 电影院推荐";
    private static final String OLD_VENUE = "BV1oldCityA1";
    private static final String OTHER_CITY_VENUE = "BV1newCityB2";
    private static final String LATER_VENUE = "BV1newCityC3";
    private static final String SHOE_VIDEO = "BV1yy411c7mE";
    private static final CountDownLatch RELEASE = new CountDownLatch(1);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicReference<tools.jackson.databind.JsonNode> commentRequest = new AtomicReference<>();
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
            if (material.contains("评论里怎么说侧睡枕头？") && input.path("model").asString().equals("primary-test")) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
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
            if (material.contains("评论里怎么说侧睡枕头？") && prompt.contains("从 B 站网友评论")) {
                commentRequest.set(JSON.readTree(material.substring(material.indexOf('\n') + 1)));
            }
            Map<String, ?> output;
            if (material.contains(RISK_QUESTION) && prompt.contains("从 B 站网友评论")) {
                var samples = JSON.readTree(material.substring(material.indexOf('\n') + 1)).path("commentSample");
                var positive = new ArrayList<Map<String, String>>();
                for (var sample : samples) {
                    positive.add(Map.of("id", sample.path("id").asString(), "quote", sample.path("text").asString()));
                }
                output = Map.of("positiveComments", positive,
                        "promotion", Map.of("sourceId", "description", "quote", PROMOTION_QUOTE),
                        "relevantIds", List.of(CLEAN_COMMENT_ID, COMMENT_ID),
                        "notes", List.of(Map.of("text", "有评论提到侧睡时承托稳定", "ids", List.of(CLEAN_COMMENT_ID)),
                                Map.of("text", "重复文案", "ids", List.of(COMMENT_ID))));
            } else if (material.contains(COMPARISON)) {
                output = comparisonResponse(prompt);
            } else if (material.contains(BUDGET_QUESTION)) {
                output = budgetResponse(prompt, material);
            } else if (material.contains(LINGERIE_QUESTION)) {
                output = lingerieResponse(prompt, material);
            } else if (material.contains(NOODLE_QUESTION)) {
                output = noodleResponse(prompt);
            } else if (material.contains(HUB_QUESTION)) {
                output = hubResponse(prompt, material);
            } else if (material.contains(BUILD_QUESTION)) {
                output = buildResponse(prompt, material);
            } else if (material.contains(VENUE_QUESTION) || material.contains(SHORT_VENUE_QUESTION)) {
                output = venueResponse(prompt);
            } else if (prompt.contains("识别原问题")) {
                if (material.contains("侧睡枕头怎么选？")) {
                    try {
                        assertTrue(RELEASE.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                output = Map.of("topic", "枕头");
            } else if (prompt.contains("evidenceId")) {
                output = Map.of("ad", false, "relevantIds", List.of(CUE_ID), "notes", List.of(Map.of("text", "肩宽影响高度",
                        "ids", List.of(CUE_ID, "fabricated"))));
            } else if (prompt.contains("从 B 站网友评论")) {
                output = Map.of("ad", true, "relevantIds", List.of(sourceId), "notes", List.of(Map.of("text", "有评论提到侧睡时感觉枕头偏低",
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
                output = Map.of("conclusion", Map.of("text", finding, "ids", List.of(sourceId)), "findings",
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
        props.add("scout.ai.model", () -> "primary-test");
        props.add("scout.ai.fallback-model", () -> "fallback-test");
        props.add("scout.embedding.key", () -> "");
    }

    private static Map<String, ?> comparisonResponse(String prompt) {
        String ultra = BVID + "-c-124";
        var xiaomi = Map.of("text", "有评论提到小米18 Pro长焦好用", "ids", List.of(COMMENT_ID));
        var honorVariant = Map.of("text", "有评论提到荣耀300 Ultra适合人像", "ids", List.of(ultra));
        if (prompt.contains("识别原问题")) {
            return Map.of("modelMentions", List.of("小米18pro", "荣耀300"), "comparisonTargets", List.of("荣耀300"));
        }
        if (prompt.contains("从 B 站网友评论")) {
            return Map.of("relevantIds", List.of(COMMENT_ID, ultra), "notes", List.of(xiaomi, honorVariant), "products",
                    List.of(Map.of("brand", "荣耀", "product", "300 Ultra", "ids", List.of(ultra))));
        }
        return Map.of("conclusion", Map.of("text", "推荐荣耀300", "ids", List.of(COMMENT_ID, ultra)),
                "comparison", List.of(Map.of("name", "荣耀300", "text", "荣耀300适合人像", "ids", List.of(ultra))),
                "findings", List.of(xiaomi, xiaomi, honorVariant));
    }

    private static Map<String, ?> buildResponse(String prompt, String material) {
        if (prompt.contains("识别原问题")) {
            return Map.of("topic", "装机清单");
        }
        boolean secondVideo = material.contains(SHOE_VIDEO);
        int firstModel = secondVideo ? 6 : 1;
        String sourceId = secondVideo ? SHOE_VIDEO + "-1" : CUE_ID;
        var products = IntStream.range(firstModel, firstModel + 6).mapToObj(model ->
                Map.of("product", "M-" + model, "ids", List.of(sourceId))).toList();
        return Map.of("relevantIds", List.of(), "notes", List.of(), "products", products);
    }

    private static Map<String, ?> venueResponse(String prompt) {
        if (prompt.contains("识别原问题")) {
            return Map.of("topic", "网咖", "intent", "information");
        }
        var actualVisit = Map.of("text", "无锡梁溪的例子电竞馆，作者到店时每小时10元。", "ids", List.of(CUE_ID));
        if (prompt.contains("evidenceId")) {
            return Map.of("relevantIds", List.of(CUE_ID), "notes", List.of(actualVisit), "products",
                    List.of(Map.of("brand", "戴尔", "product", "U2723QE", "ids", List.of(CUE_ID))));
        }
        return Map.of("conclusion", actualVisit, "findings", List.of(actualVisit));
    }

    private static Map<String, ?> budgetResponse(String prompt, String material) {
        if (prompt.contains("识别原问题")) {
            return Map.of("topic", "机械键盘");
        }
        var keyboard = Map.of("text", "有网友觉得 K87 打字轻松", "ids", List.of(COMMENT_ID));
        if (!prompt.contains("从 B 站网友评论")) return Map.of("findings", List.of(keyboard));

        boolean shoeVideo = material.contains(SHOE_VIDEO);
        String shoeId = shoeVideo ? SHOE_VIDEO + "-c-123" : BVID + "-c-124";
        var shoe = Map.of("text", "鞋子穿起来舒服", "ids", List.of(shoeId));
        var shoeProduct = Map.of("brand", "迪亚多纳", "product", "", "ids", List.of(shoeId));
        if (shoeVideo) {
            return Map.of("relevantIds", List.of(), "notes", List.of(), "products", List.of(shoeProduct));
        }
        var keyboardProduct = Map.of("brand", "", "product", "K87", "ids", List.of(COMMENT_ID));
        var mixed = Map.of("text", "K87 打字轻松，鞋子也舒服", "ids", List.of(COMMENT_ID, shoeId));
        return Map.of("relevantIds", List.of(COMMENT_ID), "notes", List.of(keyboard, shoe, mixed),
                "products", List.of(keyboardProduct, shoeProduct));
    }

    private static Map<String, ?> lingerieResponse(String prompt, String material) {
        if (prompt.contains("识别原问题")) {
            return Map.of("topic", "情趣内衣", "intent", "recommendation");
        }
        String phoneId = SHOE_VIDEO + "-c-123";
        return Map.of("relevantIds", List.of(), "notes", List.of(),
                "products", List.of(Map.of("brand", "小米", "product", "小米10", "ids", List.of(phoneId),
                        "feedback", List.of(Map.of("id", phoneId, "stance", "positive", "quote", "拍照不错")))));
    }

    private static Map<String, ?> noodleResponse(String prompt) {
        if (prompt.contains("识别原问题")) {
            return Map.of("topic", "韩式泡面", "intent", "recommendation");
        }
        if (prompt.contains("核对每个候选型号")) {
            return Map.of("0", Map.of("product", "不倒翁金拉面", "votes", List.of(0), "missing", List.of()));
        }
        String tastingId = BVID + "-2";
        return Map.of("relevantIds", List.of(CUE_ID, tastingId), "products", List.of(
                Map.of("product", "辛拉面", "ids", List.of(CUE_ID), "feedback", List.of()),
                Map.of("product", "不倒翁金拉面", "ids", List.of(tastingId), "feedback", List.of(
                        Map.of("id", tastingId, "stance", "positive", "quote", "面条很有嚼劲"))),
                Map.of("product", "拉面", "ids", List.of(CUE_ID)),
                Map.of("product", "芝士火鸡面", "ids", List.of(CUE_ID))));
    }

    private static Map<String, ?> hubResponse(String prompt, String material) {
        if (prompt.contains("识别原问题")) {
            return Map.of("topic", "拓展坞", "intent", "recommendation", "requiredContext", List.of("mac"),
                    "comparisonTargets", List.of("mac", "拓展坞"));
        }
        if (prompt.contains("核对每个候选型号")) {
            return Map.of("0", Map.of("product", "D10", "votes", List.of(0, 1), "missing", List.of()));
        }
        String windows = BVID + "-c-124";
        String question = BVID + "-c-125";
        String tested = BVID + "-c-126";
        String secondTest = BVID + "-c-127";
        String brandOnly = BVID + "-c-128";
        String linkAsk = BVID + "-c-129";
        var products = new ArrayList<Map<String, ?>>();
        products.add(Map.of("product", "W30", "ids", List.of(windows), "feedback",
                List.of(Map.of("id", windows, "stance", "positive", "quote", "串了五层都能识别"))));
        products.add(Map.of("product", "Q20", "ids", List.of(question), "feedback",
                List.of(Map.of("id", question, "stance", "positive", "quote", "可以直接装游戏"))));
        products.add(Map.of("brand", "海备思", "product", "", "ids", List.of(brandOnly, linkAsk), "feedback",
                List.of(Map.of("id", brandOnly, "stance", "positive", "quote", "目前没有掉盘情况"),
                        Map.of("id", linkAsk, "stance", "positive", "quote", "帮我找一下链接"))));
        if (material.contains(tested)) {
            products.add(Map.of("product", "D10", "ids", List.of(tested, secondTest), "feedback", List.of(
                    Map.of("id", tested, "stance", "positive", "quote", "接显示器用了一周没闪屏"),
                    Map.of("id", secondTest, "stance", "positive", "quote", "读卡和充电可以同时用"))));
        }
        return Map.of("relevantIds", List.of(COMMENT_ID, windows, question, tested, secondTest, brandOnly, linkAsk), "notes", List.of(
                Map.of("text", "有网友提到的具体反馈", "ids", List.of(COMMENT_ID, windows)),
                Map.of("text", "拓展坞可以装游戏", "ids", List.of(question))), "products", products);
    }

    @AfterAll
    static void stopProvider() {
        provider.stop(0);
    }

    private HttpClient browser;
    private long account;

    @BeforeEach
    void clearTaskHistory() throws Exception {
        for (String table : List.of("followup", "ai_call", "task_source", "report", "research_task")) {
            jdbc.update("DELETE FROM " + table);
        }
        browser = HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).build();
        var signIn = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/account/register"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of(
                        "name", "测试用户-" + java.util.UUID.randomUUID(), "password", "long demo passphrase")))).build();
        var response = browser.send(signIn, HttpResponse.BodyHandlers.ofString());
        assertEquals(201, response.statusCode(), response.body());
        account = JSON.readTree(response.body()).path("data").path("id").asLong();
    }

    @Test
    void searchesOlderHistoryAndTreatsLikeWildcardsAsText() throws Exception {
        jdbc.update("INSERT INTO research_task (question, status, created_at) VALUES (?, 'DONE', CURRENT_TIMESTAMP)",
                "Mac 鼠标 100%_款");
        jdbc.update("INSERT INTO research_task (question, status, created_at) VALUES (?, 'DONE', CURRENT_TIMESTAMP)",
                "Mac 鼠标 100AB款");
        for (int index = 0; index < 50; index++) {
            jdbc.update("INSERT INTO research_task (question, status, created_at) VALUES (?, 'DONE', CURRENT_TIMESTAMP)",
                    "其他问题 " + index);
        }
        jdbc.update("INSERT INTO scout_account_task (task_id, account_id) SELECT id, ? FROM research_task", account);
        assertTrue(tasks.history(account).stream().noneMatch(task -> task.question().startsWith("Mac")));
        var request = HttpRequest.newBuilder(URI.create(
                "http://127.0.0.1:" + port + "/api/tasks?q=mac%20%E9%BC%A0%E6%A0%87%20100%25_")).GET().build();
        var response = browser.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        var results = JSON.readTree(response.body()).path("data");
        assertEquals(1, results.size());
        assertEquals("Mac 鼠标 100%_款", results.get(0).path("question").asString());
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
        when(bili.search(eq("评论里怎么说侧睡枕头？"), anyInt(), anyLong())).thenReturn(JSON.readTree("""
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

        long id = tasks.create(account, "评论里怎么说侧睡枕头？").id();
        var report = awaitReport(id);
        assertEquals(3, report.collectedComments());
        var compact = commentRequest.get();
        assertEquals("枕头实测", compact.path("title").asString());
        assertEquals(JSON.readTree("""
                [{"id":"BV1xx411c7mD-c-123","text":"亚朵二代低枕承托挺稳，侧睡时感觉偏低。"},
                 {"id":"BV1xx411c7mD-c-124","text":"第二页意见"},
                 {"id":"BV1xx411c7mD-c-125","text":"第三页意见"}]
                """), compact.path("passages"));
        verify(bili, never()).comments(20, "fourth");
        assertEquals(1, report.noSubtitles());
        assertEquals(1, report.used());
        assertTrue(report.excluded().isEmpty());
        assertEquals(1, report.findings().size());
        var source = report.findings().getFirst().sources().getFirst();
        assertEquals(List.of(source), report.conclusion().sources());
        assertEquals(COMMENT_ID, source.id());
        assertNull(source.seconds());
        assertEquals("亚朵二代低枕承托挺稳，侧睡时感觉偏低。", source.commentText());
        assertEquals("https://www.bilibili.com/video/" + BVID + "/", source.url());
        assertEquals(List.of("primary-test:false", "fallback-test:true"), jdbc.query("""
                SELECT model, ok FROM ai_call WHERE task_id=? AND operation='comment_analysis' ORDER BY id
                """, (row, i) -> row.getString("model") + ":" + row.getBoolean("ok"), id));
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
        var answer = browser.send(request, HttpResponse.BodyHandlers.ofString());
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
    void reportsPromotionAndCommentRisksAndKeepsOnlyCleanFeedbackAsEvidence() throws Exception {
        when(bili.search(eq(RISK_QUESTION), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[
                  {"bvid":"BV1xx411c7mD","title":"枕头使用感受","play":800,"mid":1},
                  {"bvid":"BV1yy411c7mE","title":"枕头开箱","play":700,"mid":2}
                ]}}
                """));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("""
                {"aid":20,"desc":"用我的专属券码下单可享折扣。"}
                """));
        when(bili.detail(SHOE_VIDEO)).thenReturn(JSON.readTree("""
                {"aid":21,"desc":"本视频由示例品牌赞助。"}
                """));
        when(bili.comments(21, "")).thenReturn(new CommentPage(JSON.createArrayNode(), ""));
        var comments = JSON.createArrayNode();
        for (int i = 0; i < 8; i++) {
            var row = comments.addObject().put("rpid_str", String.valueOf(123 + i)).put("mid", i + 1);
            row.putObject("content").put("message", i < 3
                    ? "这款枕头真的超好用非常值得入手！" : "我侧睡时承托挺稳，用了 " + i + " 天很满意。");
        }
        when(bili.comments(20, "")).thenReturn(new CommentPage(comments, ""));

        long id = tasks.create(account, RISK_QUESTION).id();
        var report = awaitReport(id);
        assertEquals(8, report.collectedComments());
        assertEquals(1, report.excluded().size());
        assertEquals("本视频由示例品牌赞助", report.excluded().getFirst().quote());
        assertEquals(SHOE_VIDEO, report.excluded().getFirst().source().id());
        assertEquals(Set.of(RiskKind.REPEATED_COMMENTS, RiskKind.POSITIVE_ONLY, RiskKind.SUSPECTED_PROMOTION),
                Set.copyOf(report.sourceRisks().stream().map(risk -> risk.kind()).toList()));
        var promotion = report.sourceRisks().stream().filter(r -> r.kind() == RiskKind.SUSPECTED_PROMOTION).findFirst().orElseThrow();
        assertEquals(PROMOTION_QUOTE, promotion.quote());
        assertEquals("视频简介", promotion.origin());
        assertEquals(1, report.findings().size());
        assertEquals(CLEAN_COMMENT_ID, report.findings().getFirst().sources().getFirst().id());
        assertEquals(List.of(CLEAN_COMMENT_ID), jdbc.queryForList(
                "SELECT source_id FROM task_source WHERE task_id=?", String.class, id));
    }

    @Test
    void comparisonKeepsExactModelsAndExplainsAnEvidenceGap() throws Exception {
        when(bili.search(eq(COMPARISON), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"手机评测","play":800,"mid":1}]}}
                """));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"aid\":20}"));
        when(bili.comments(20, "")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","like":4,"content":{"message":"小米 18 Pro 长焦好用。"}},
                 {"rpid_str":"124","like":3,"content":{"message":"荣耀 300 Ultra 拍人像不错。"}}]
                """), ""));

        var report = awaitReport(tasks.create(account, COMPARISON).id());
        assertEquals(List.of(COMPARISON), report.keywords());
        verify(bili, never()).search(argThat(query -> !COMPARISON.equals(query)), anyInt(), anyLong());
        assertNull(report.conclusion());
        assertTrue(report.overview().contains("缺少可核验的型号反馈：荣耀300"));
        assertEquals(COMMENT_ID, report.comparison().getFirst().assessment().sources().getFirst().id());
        assertNull(report.comparison().getLast().assessment());
        assertEquals("300 Ultra", report.products().getFirst().product());
        assertNull(report.products().getFirst().rank());
        assertEquals(1, report.findings().size());
    }

    @Test
    void searchesTheEntireQuestionAndKeepsUnrelatedMentionsOutOfFindings() throws Exception {
        when(bili.search(eq(BUDGET_QUESTION), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1yy411c7mE","title":"200元通勤鞋"},
                {"bvid":"BV1xx411c7mD","title":"机械键盘试用","pubdate":1600000000}]}}
                """));
        when(bili.detail(SHOE_VIDEO)).thenReturn(JSON.readTree("{\"aid\":21}"));
        when(bili.comments(21, "")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","content":{"message":"迪亚多纳的鞋子穿起来舒服。"}}]
                """), ""));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"aid\":20}"));
        when(bili.comments(20, "")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","content":{"message":"K87 打字很轻松。"}},
                 {"rpid_str":"124","content":{"message":"顺便问问这双迪亚多纳的鞋多少钱。"}}]
                """), ""));

        long id = tasks.create(account, BUDGET_QUESTION).id();
        var report = awaitReport(id);
        assertEquals(0, tasks.getById(account, id).recentDays());
        assertNull(report.publishedAfter());
        verify(bili, atLeastOnce()).search(eq(BUDGET_QUESTION), anyInt(), eq(0L));
        verify(bili, never()).search(argThat(query -> !BUDGET_QUESTION.equals(query)), anyInt(), anyLong());
        assertEquals(List.of(BUDGET_QUESTION), report.keywords());
        assertEquals(2, report.candidates());
        assertEquals(2, report.collected());
        assertEquals(2, report.used());
        assertEquals(1, report.findings().size());
        assertEquals(COMMENT_ID, report.findings().getFirst().sources().getFirst().id());
        assertEquals("K87", report.products().getFirst().product());
        assertEquals("迪亚多纳", report.products().getLast().brand());
        assertNull(report.products().getLast().rank());
        assertEquals(List.of(COMMENT_ID), store.passages(id).stream().map(passage -> passage.id()).toList());
    }

    @Test
    void searchesOriginalQueryAndShowsUnrelatedPhonesAsMentions() throws Exception {
        when(bili.search(eq(LINGERIE_QUESTION), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1yy411c7mE","title":"200元高性价比手机"}]}}
                """));
        when(bili.detail(SHOE_VIDEO)).thenReturn(JSON.readTree("{\"aid\":21}"));
        when(bili.comments(21, "")).thenReturn(new CommentPage(JSON.readTree("""
                [{"rpid_str":"123","content":{"message":"小米10拍照不错。"}}]
                """), ""));

        var report = awaitReport(tasks.create(account, LINGERIE_QUESTION).id());
        verify(bili, never()).search(eq("200元以内"), anyInt(), anyLong());
        assertEquals(List.of(LINGERIE_QUESTION), report.keywords());
        assertEquals("小米10", report.products().getFirst().product());
        assertNull(report.products().getFirst().rank());
        assertTrue(report.products().getFirst().reasons().isEmpty());
        assertTrue(report.findings().isEmpty());
    }

    @Test
    void showsTenDistinctBuildPartsWithSourcesEvenWhenTheTopicDoesNotMatch() throws Exception {
        when(bili.search(eq(BUILD_QUESTION), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"电脑配置推荐"},
                {"bvid":"BV1yy411c7mE","title":"游戏实测"}]}}
                """));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"cid\":10}"));
        when(bili.detail(SHOE_VIDEO)).thenReturn(JSON.readTree("{\"cid\":11}"));
        when(bili.tracks(BVID, 10)).thenReturn(JSON.readTree("""
                [{"lan":"zh-CN","subtitle_url":"https://fixture.hdslb.com/build-a.json"}]
                """));
        when(bili.tracks(SHOE_VIDEO, 11)).thenReturn(JSON.readTree("""
                [{"lan":"zh-CN","subtitle_url":"https://fixture.hdslb.com/build-b.json"}]
                """));
        when(bili.subtitle(contains("build-a.json"))).thenReturn(JSON.readTree("""
                [{"from":18,"to":21,"content":"配件型号 M-1、M-2、M-3、M-4、M-5、M-6。"}]
                """));
        when(bili.subtitle(contains("build-b.json"))).thenReturn(JSON.readTree("""
                [{"from":18,"to":21,"content":"配件型号 M-6、M-7、M-8、M-9、M-10、M-11。"}]
                """));

        var report = awaitReport(tasks.create(account, BUILD_QUESTION).id());
        assertEquals(IntStream.rangeClosed(1, 10).mapToObj(model -> "M-" + model).toList(),
                report.products().stream().map(product -> product.product()).toList());
        var sharedPart = report.products().get(5);
        assertEquals(List.of(CUE_ID, SHOE_VIDEO + "-1"), sharedPart.sources().stream().map(source -> source.id()).toList());
        assertTrue(report.products().stream().allMatch(product -> product.rank() == null));
        assertTrue(report.findings().isEmpty());
        assertEquals(2, report.used());
    }

    @ParameterizedTest
    @ValueSource(strings = {VENUE_QUESTION, SHORT_VENUE_QUESTION})
    void onlyCitesLocalVenuesInRequestedYearAndHidesEquipmentMentions(String question) throws Exception {
        long yearStart = java.time.Instant.parse("2025-12-31T16:00:00Z").getEpochSecond();
        var emptyPage = JSON.readTree("{\"code\":0,\"data\":{\"result\":[]}}");
        var firstPage = JSON.readTree("""
                {"code":0,"data":{"result":[
                  {"bvid":"BV1oldCityA1","title":"无锡梁溪区捕娱网咖测评","pubdate":1690296928},
                  {"bvid":"BV1newCityB2","title":"上海网吧实测","pubdate":1779242400},
                  {"bvid":"BV1newCityC3","title":"无锡新开的电竞馆","pubdate":1798761600},
                  {"bvid":"BV1xx411c7mD","title":"无锡梁溪 例子电竞馆 到店体验","pubdate":1779242400}
                ]}}
                """);
        doReturn(emptyPage).when(bili).search(anyString(), anyInt(), eq(yearStart));
        doReturn(firstPage).when(bili).search(eq(question), eq(1), eq(yearStart));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"cid\":10}"));
        when(bili.tracks(BVID, 10)).thenReturn(JSON.readTree("""
                [{"lan":"zh-CN","subtitle_url":"https://fixture.hdslb.com/venue.json"}]
                """));
        when(bili.subtitle(anyString())).thenReturn(JSON.readTree("""
                [{"from":18,"to":21,"content":"我到店时每小时10元。大厅是戴尔U2723QE。"}]
                """));

        var report = awaitReport(tasks.create(account, question, 0).id());
        assertEquals(List.of(question), report.keywords());
        assertEquals(Long.valueOf(yearStart), report.publishedAfter());
        assertEquals(1, report.collected());
        assertEquals(1, report.used());
        assertEquals(CUE_ID, report.conclusion().sources().getFirst().id());
        assertTrue(report.products().isEmpty());
        assertEquals(2, report.publicVenues().size());
        verify(bili, never()).detail(OLD_VENUE);
        verify(bili, never()).detail(OTHER_CITY_VENUE);
        verify(bili, never()).detail(LATER_VENUE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void includesVerifiedImaxVenuesWhenBilibiliHasNoUsableResults(boolean blocked) throws Exception {
        if (blocked) {
            doThrow(new BilibiliApiException(412, "B 站限制访问")).when(bili).search(eq(IMAX_QUESTION), eq(1), eq(0L));
        } else {
            var fixtures = JSON.readTree("""
                    {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"无锡最好的 LED 影厅"},
                    {"bvid":"BV1yy411c7mE","title":"上海最大 IMAX 影院"}]}}
                    """);
            var empty = JSON.readTree("{\"code\":0,\"data\":{\"result\":[]}}");
            doReturn(fixtures).when(bili).search(eq(IMAX_QUESTION), eq(1), eq(0L));
            doReturn(empty).when(bili).search(eq(IMAX_QUESTION), eq(2), eq(0L));
        }

        long reportId = tasks.create(account, IMAX_QUESTION, 0).id();
        var report = awaitReport(reportId);
        assertEquals(0, report.collected());
        assertTrue(report.findings().isEmpty());
        assertNull(report.conclusion());
        assertTrue(report.overview().contains("找到 3 家"));
        assertEquals(List.of("梁溪区", "锡山区", "锡山区"),
                report.publicVenues().stream().map(venue -> venue.area()).toList());
        assertTrue(report.publicVenues().stream().allMatch(venue -> "激光 IMAX".equals(venue.detail())
                && "2026-07-23".equals(venue.publishedOn())
                && venue.source().url().equals("https://xcb.wuxi.gov.cn/doc/2026/07/23/4810657.shtml")));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_call WHERE task_id=?", Integer.class, reportId));
        verify(bili, never()).detail(anyString());
    }

    @Test
    void preservesCitedNoodlesWithoutRankingMentionsOrUnverifiedFeedback() throws Exception {
        when(bili.search(eq(NOODLE_QUESTION), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"韩国泡面对决！辛拉面 VS 不倒翁金拉面"}]}}
                """));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"cid\":10,\"aid\":20}"));
        when(bili.tracks(BVID, 10)).thenReturn(JSON.readTree("""
                [{"lan":"zh-CN","subtitle_url":"https://fixture.hdslb.com/noodles.json"}]
                """));
        when(bili.subtitle(anyString())).thenReturn(JSON.readTree("""
                [{"from":18,"to":21,"content":"今天先试辛拉面。"},
                 {"from":48,"to":52,"content":"这个是不倒翁金拉面，面条很有嚼劲。"}]
                """));
        when(bili.comments(20, "")).thenReturn(new CommentPage(JSON.createArrayNode(), ""));

        long id = tasks.create(account, NOODLE_QUESTION, 0).id();
        var report = awaitReport(id);
        assertEquals(1, report.used());
        var products = report.products();
        assertEquals(Set.of("辛拉面", "不倒翁金拉面"),
                Set.copyOf(products.stream().map(product -> product.product()).toList()));
        var mentioned = products.stream().filter(product -> product.product().equals("辛拉面")).findFirst().orElseThrow();
        assertEquals(CUE_ID, mentioned.sources().getFirst().id());
        assertEquals(18, mentioned.sources().getFirst().seconds());
        assertTrue(mentioned.reasons().isEmpty());
        assertTrue(mentioned.evidenceNote().contains("暂缺"));
        var tasted = products.stream().filter(product -> product.product().equals("不倒翁金拉面")).findFirst().orElseThrow();
        assertEquals("面条很有嚼劲", tasted.reasons().getFirst().quote());
        assertTrue(products.stream().allMatch(product -> product.rank() == null && product.score() == null));
        assertEquals(Set.of(CUE_ID, BVID + "-2"),
                Set.copyOf(store.passages(id).stream().map(passage -> passage.id()).toList()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void recommendsOnlyModelsWithActualFeedbackOnMac(boolean hasMacFeedback) throws Exception {
        when(bili.search(eq(HUB_QUESTION), anyInt(), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"USB 扩展坞可以无限扩展吗？"},
                {"bvid":"BV1yy411c7mE","title":"Mac 用户必备配件！贝尔金七合一扩展坞使用体验"}]}}
                """));
        when(bili.detail(SHOE_VIDEO)).thenReturn(JSON.readTree("{\"aid\":21}"));
        when(bili.comments(21, "")).thenReturn(new CommentPage(JSON.createArrayNode(), ""));
        when(bili.detail(BVID)).thenReturn(JSON.readTree("{\"aid\":20}"));
        var comments = (ArrayNode) JSON.readTree("""
                [{"rpid_str":"123","content":{"message":"听说 Windows 最多串五层扩展坞。"}},
                 {"rpid_str":"124","content":{"message":"我在 Windows 上用 W30 扩展坞串了五层都能识别。"}},
                 {"rpid_str":"125","content":{"message":"Mac 上用 Q20 扩展坞可以直接装游戏吗"}},
                 {"rpid_str":"128","content":{"message":"我在 Mac Studio 上用海备思扩展坞，目前没有掉盘情况。"}}]
                """);
        if (hasMacFeedback) {
            comments.add(JSON.readTree("""
                    {"rpid_str":"126","content":{"message":"我在 MacBook 上用 D10 扩展坞接显示器用了一周没闪屏。"}}
                    """));
            comments.add(JSON.readTree("""
                    {"rpid_str":"127","content":{"message":"我的 Mac mini 接 D10 扩展坞，读卡和充电可以同时用。"}}
                    """));
        }
        comments.add(JSON.readTree("""
                {"rpid_str":"129","content":{"message":"我在 Mac Studio 上用海备思，帮我找一下链接"}}
                """));
        when(bili.comments(20, "")).thenReturn(new CommentPage(comments, ""));

        long id = tasks.create(account, HUB_QUESTION).id();
        var report = awaitReport(id);
        assertEquals(List.of(HUB_QUESTION), report.keywords());
        assertEquals(List.of(SHOE_VIDEO), report.relatedReviews().stream().map(source -> source.id()).toList());
        assertNull(report.conclusion());
        assertEquals(1, report.findings().size());
        assertTrue(report.findings().getFirst().text().contains("海备思"));
        assertTrue(report.findings().getFirst().text().contains("具体型号待确认"));
        assertEquals("选购线索", report.findings().getFirst().category());
        assertEquals(Set.of("W30", "Q20", ""), Set.copyOf(report.products().stream()
                .filter(product -> product.rank() == null).map(product -> product.product()).toList()));
        if (hasMacFeedback) {
            assertEquals("D10", report.products().getFirst().product());
            assertEquals(1, report.products().getFirst().rank());
            assertEquals(Set.of(BVID + "-c-126", BVID + "-c-127", BVID + "-c-128"),
                    Set.copyOf(store.passages(id).stream().map(passage -> passage.id()).toList()));
        } else {
            assertTrue(report.overview().contains("现有证据不足以排名"));
            assertEquals(List.of(BVID + "-c-128"), store.passages(id).stream().map(passage -> passage.id()).toList());
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_call WHERE task_id=? AND operation='summary'",
                Integer.class, id));
    }

    @Test
    void retriesSearchWithoutTimeRangeWhenBilibiliRejectsIt() throws Exception {
        when(bili.search(eq("时间筛选被拒时，侧睡枕头怎么搜？"), anyInt(), longThat(after -> after > 0)))
                .thenReturn(JSON.readTree("{\"code\":-400,\"message\":\"请求错误\"}"));
        when(bili.search(eq("时间筛选被拒时，侧睡枕头怎么搜？"), anyInt(), eq(0L))).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"枕头实测","play":800,"mid":1}]}}
                """));
        commentOnlyVideo();

        var report = awaitReport(tasks.create(account, "时间筛选被拒时，侧睡枕头怎么搜？", 180).id());
        assertEquals(1, report.candidates());
        assertTrue(report.warnings().contains("B 站没有接受时间筛选，已改为本地按发布时间过滤。"),
                report.warnings().toString());
        // 被拒一次后，后面的搜索都不再带时间参数
        verify(bili, times(1)).search(eq("时间筛选被拒时，侧睡枕头怎么搜？"), anyInt(), longThat(after -> after > 0));
    }

    @Test
    void searchesMorePagesWhenOldVideosAreFilteredOut() throws Exception {
        when(bili.search(eq("侧睡枕头老视频太多时多翻几页"), intThat(page -> page <= 2), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1yy411c7mE","title":"老视频","play":9,"mid":2,"pubdate":1600000000}]}}
                """));
        when(bili.search(eq("侧睡枕头老视频太多时多翻几页"), eq(3), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"枕头实测","play":800,"mid":1}]}}
                """));
        when(bili.search(eq("侧睡枕头老视频太多时多翻几页"), eq(4), anyLong())).thenReturn(JSON.readTree("""
                {"code":0,"data":{"result":[]}}
                """));
        commentOnlyVideo();

        var report = awaitReport(tasks.create(account, "侧睡枕头老视频太多时多翻几页", 180).id());
        assertEquals(1, report.candidates());
        assertTrue(report.warnings().contains("B 站返回了 1 个超出时间范围的视频，已跳过。"),
                report.warnings().toString());
        verify(bili).search(eq("侧睡枕头老视频太多时多翻几页"), eq(4), anyLong());
        verify(bili, never()).search(eq("侧睡枕头老视频太多时多翻几页"), eq(5), anyLong());
    }

    @Test
    void livePipelineUsesValidatedCitationsAndAppliesItsQuotaUnderConcurrency() throws Exception {
        when(bili.search(argThat(question -> "侧睡枕头怎么选？".equals(question)
                || question != null && question.startsWith("侧睡枕头并发测试 #")), anyInt(), anyLong())).thenReturn(JSON.readTree("""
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

        long id = tasks.create(account, "侧睡枕头怎么选？", 180).id();
        try {
            assertEquals(id, tasks.create(account, "侧睡枕头怎么选？", 180).id());
        } finally {
            RELEASE.countDown();
        }
        var report = awaitReport(id);
        assertFalse(report.demo());
        assertEquals(1, report.candidates());
        assertEquals(180, tasks.getById(account, id).recentDays());
        // 选择近 180 天时，时间范围传给 B 站，半年前的视频也会在本地被跳过。
        long expectedAfter = System.currentTimeMillis() / 1000 - 180 * 86_400L;
        assertTrue(Math.abs(report.publishedAfter() - expectedAfter) < 600, "publishedAfter=" + report.publishedAfter());
        verify(bili, atLeastOnce()).search(eq("侧睡枕头怎么选？"), anyInt(), eq(report.publishedAfter()));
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
        var answer = browser.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("记录肩宽和枕头高度"), answer.body());
        assertFalse(answer.body().contains("证据无效"), answer.body());
        assertTrue(answer.body().contains("event:done"), answer.body());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM followup WHERE task_id=?", Integer.class, id));

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var submissions = java.util.stream.IntStream.range(0, 100).mapToObj(i -> threads.submit(() -> {
                try {
                    return tasks.create(account, "侧睡枕头并发测试 #" + i, 180).id();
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
            assertEquals(5, store.history(account).size());
        }
    }

    private com.yellres.biliscout.service.ResearchData.Report awaitReport(long id) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        while (System.nanoTime() < deadline) {
            var task = tasks.getById(account, id);
            if (task.finished()) {
                assertEquals("DONE", task.status().name(), task.error());
                return tasks.report(account, id);
            }
            Thread.sleep(40);
        }
        throw new AssertionError("Task did not finish: " + id);
    }
}
