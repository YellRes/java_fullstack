package com.yellres.biliscout;

import com.yellres.biliscout.repository.ResearchStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
    private final HttpClient client = HttpClient.newHttpClient();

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
