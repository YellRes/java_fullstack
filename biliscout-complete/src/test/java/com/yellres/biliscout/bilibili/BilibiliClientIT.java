package com.yellres.biliscout.bilibili;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.*;

class BilibiliClientIT {
    private static final BilibiliClient client = new BilibiliClient(RestClient.builder(), "");

    @Test
    void testClient() {
        WbiKeys keys = client.fetchWbiKeys();
        assertEquals(32, keys.imgKey().length());
        assertEquals(32, keys.subKey().length());
    }

    @Test
    void testSearch() {
        JsonNode result = client.search("侧睡 枕头");
        assertEquals(0, result.path("code").asInt(), result.path("message").asString());
        JsonNode videos = result.path("data").path("result");
        assertTrue(videos.isArray() && !videos.isEmpty(), "B 站搜索应至少返回一条视频");
        String bvid = videos.path(0).path("bvid").asString();
        assertTrue(bvid.matches("BV[A-Za-z0-9]{10}"));
        var material = new com.yellres.biliscout.service.VideoCollector(client).collect(bvid);
        System.out.printf("Anonymous Bilibili sample: subtitles=%d, comments=%d%n",
                material.cues().size(), material.comments().size());
    }
}
