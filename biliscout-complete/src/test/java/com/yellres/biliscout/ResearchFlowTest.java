package com.yellres.biliscout;

import com.yellres.biliscout.repository.ResearchStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("demo")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ResearchFlowTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired ResearchStore store;
    @Autowired JdbcTemplate jdbc;
    private static final String PASSWORD = "long demo passphrase";
    private static final String MINIMUM_PASSWORD = "d3m0!";
    private final HttpClient client = browser();
    private final String username = "测试用户-" + java.util.UUID.randomUUID();

    @BeforeEach
    void signIn() throws Exception {
        assertEquals(201, credentials(client, "/register", username, PASSWORD).statusCode());
    }

    private HttpClient browser() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    private HttpResponse<String> credentials(HttpClient browser, String path, String name, String password)
            throws Exception {
        return accountRequest(browser, path, java.util.Map.of("name", name, "password", password));
    }

    private HttpResponse<String> accountRequest(HttpClient browser, String path, Object payload) throws Exception {
        return browser.send(request("/api/account" + path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void usernameWorksAcrossBrowsersAndEveryTaskEndpointChecksOwnership() throws Exception {
        var stranger = browser();
        var unauthenticated = stranger.send(request("/api/tasks").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, unauthenticated.statusCode());
        assertEquals(400, credentials(stranger, "/register", "other-" + username,
                MINIMUM_PASSWORD.substring(1)).statusCode());
        assertEquals(201, credentials(stranger, "/register", "other-" + username, MINIMUM_PASSWORD).statusCode());

        var created = post("/api/tasks", "什么枕头适合侧睡？");
        assertEquals(201, created.statusCode(), created.body());
        long id = json.readTree(created.body()).path("data").path("id").asLong();
        get("/api/tasks/" + id + "/events");

        for (String path : java.util.List.of("", "/report", "/events")) {
            var response = stranger.send(request("/api/tasks/" + id + path).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(404, response.statusCode(), response.body());
        }

        var followup = stranger.send(request("/api/tasks/" + id + "/followup")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"question\":\"怎么比较肩宽？\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, followup.statusCode(), followup.body());
        var history = stranger.send(request("/api/tasks").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(0, json.readTree(history.body()).path("data").size());

        var logout = client.send(request("/api/account/logout").POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, logout.statusCode(), logout.body());
        assertEquals(401, get("/api/tasks/" + id).statusCode());
        var newBrowser = browser();
        var wrongPassword = credentials(newBrowser, "", username, "different passphrase");
        assertEquals(401, wrongPassword.statusCode(), wrongPassword.body());
        assertTrue(wrongPassword.headers().allValues("Set-Cookie").isEmpty());
        assertEquals(400, accountRequest(newBrowser, "", java.util.Map.of("name", username)).statusCode());
        var signedIn = credentials(newBrowser, "", "  " + username + "  ", PASSWORD);
        assertEquals(200, signedIn.statusCode(), signedIn.body());
        assertFalse(json.readTree(signedIn.body()).path("data").has("email"));
        var report = newBrowser.send(request("/api/tasks/" + id + "/report").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, report.statusCode(), report.body());
    }

    @Test
    void oldAccountMustBeActivatedAndOldCookiesCannotBeReused() throws Exception {
        String legacyName = "old-" + username;
        jdbc.update("INSERT INTO scout_account (display_name) VALUES (?)", legacyName);
        long legacyId = jdbc.queryForObject("SELECT id FROM scout_account WHERE display_name = ?",
                Long.class, legacyName);
        String legacyQuestion = "旧账号的测试任务 " + username;
        jdbc.update("INSERT INTO research_task (question, status, created_at) VALUES (?, 'DONE', CURRENT_TIMESTAMP)",
                legacyQuestion);
        jdbc.update("""
                INSERT INTO scout_account_task (task_id, account_id)
                SELECT id, ? FROM research_task WHERE question = ?
                """, legacyId, legacyQuestion);
        String oldCookie = "c".repeat(43);
        jdbc.update("INSERT INTO scout_session (token_hash, account_id, expires_at) VALUES (?, ?, ?)",
                tokenHash(oldCookie), legacyId, java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(3600)));
        var legacyRequest = request("/api/tasks").header("Cookie", "BS_SESSION=" + oldCookie).GET().build();

        assertEquals(401, browser().send(legacyRequest, HttpResponse.BodyHandlers.ofString()).statusCode());
        var newBrowser = browser();
        assertEquals(401, credentials(newBrowser, "", legacyName, PASSWORD).statusCode());
        assertEquals(409, credentials(newBrowser, "/register", legacyName, PASSWORD).statusCode());

        String code = "a".repeat(43);
        var activation = java.util.Map.of("credentials", java.util.Map.of("name", legacyName, "password", MINIMUM_PASSWORD),
                "code", code);
        assertEquals(401, accountRequest(newBrowser, "/activate", activation).statusCode());
        jdbc.update("INSERT INTO scout_account_activation VALUES (?, ?, ?)", legacyId, tokenHash(code),
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(3600)));
        assertEquals(401, accountRequest(newBrowser, "/activate", activation).statusCode());
        jdbc.update("UPDATE scout_account_activation SET expires_at = ? WHERE account_id = ?",
                java.sql.Timestamp.from(java.time.Instant.now().plusSeconds(3600)), legacyId);

        var shortPassword = java.util.Map.of("credentials",
                java.util.Map.of("name", legacyName, "password", MINIMUM_PASSWORD.substring(1)), "code", code);
        assertEquals(400, accountRequest(newBrowser, "/activate", shortPassword).statusCode());
        var activated = accountRequest(newBrowser, "/activate", activation);
        assertEquals(200, activated.statusCode(), activated.body());
        assertEquals(legacyId, json.readTree(activated.body()).path("data").path("id").asLong());
        var history = newBrowser.send(request("/api/tasks").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, history.statusCode(), history.body());
        assertEquals(legacyQuestion, json.readTree(history.body()).path("data").path(0).path("question").asText());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM scout_account_activation WHERE account_id = ?",
                Integer.class, legacyId));
        assertEquals(401, accountRequest(browser(), "/activate", activation).statusCode());
        assertEquals(401, browser().send(legacyRequest, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(200, credentials(browser(), "", legacyName, MINIMUM_PASSWORD).statusCode());
    }

    private static String tokenHash(String token) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
    }

    @Test
    void createsReportAndStreamsCitedFollowupOnOfflineMaterial() throws Exception {
        var created = post("/api/tasks", "什么枕头适合侧睡？");
        assertEquals(201, created.statusCode(), created.body());
        long id = json.readTree(created.body()).path("data").path("id").asLong();
        String events = get("/api/tasks/" + id + "/events").body();
        assertTrue(events.contains("event:task"), events);
        assertTrue(events.contains("DONE"), events);

        var body = get("/api/tasks/" + id + "/report");
        assertEquals(200, body.statusCode(), body.body());
        JsonNode report = json.readTree(body.body()).path("data");
        assertTrue(report.path("demo").asBoolean());
        assertEquals(4, report.path("collected").asInt());
        assertEquals(1, report.path("noSubtitles").asInt());
        assertEquals(1, report.path("excluded").size());
        assertEquals(2, report.path("used").asInt());
        assertEquals(15, report.path("findings").path(0).path("sources").path(0).path("seconds").asInt());
        assertEquals(4, store.topComments(1).size());

        var answer = post("/api/tasks/" + id + "/followup", "怎么比较肩宽？");
        assertEquals(200, answer.statusCode(), answer.body());
        assertTrue(answer.body().contains("event:claim"), answer.body());
        assertTrue(answer.body().contains("\"seconds\":15"), answer.body());
        assertTrue(answer.body().contains("event:done"), answer.body());

        var irrelevant = post("/api/tasks/" + id + "/followup", "火星有哪些陨石坑？");
        assertTrue(irrelevant.body().contains("event:insufficient"), irrelevant.body());
        assertFalse(irrelevant.body().contains("event:claim"));
    }

    @Test
    void validatesUserInputAndMissingTasks() throws Exception {
        assertEquals(400, post("/api/tasks", "   ").statusCode());
        assertEquals(404, get("/api/tasks/99999999").statusCode());
        var crossSite = client.send(request("/api/config").header("Origin", "https://example.org").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(403, crossSite.statusCode());
    }

    private HttpResponse<String> post(String path, String question) throws Exception {
        return client.send(request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(java.util.Map.of("question", question))))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(12));
    }
}
