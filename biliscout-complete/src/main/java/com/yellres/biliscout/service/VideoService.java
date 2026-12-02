package com.yellres.biliscout.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import com.yellres.biliscout.bilibili.BilibiliClient;
import com.yellres.biliscout.bilibili.VideoConverter;
import com.yellres.biliscout.entity.Video;
import com.yellres.biliscout.exception.BilibiliApiException;
import com.yellres.biliscout.mapper.VideoMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class VideoService {
    private static final Logger log = LoggerFactory.getLogger(VideoService.class);
    private static final Duration SEARCH_TTL = Duration.ofMinutes(5);
    private final BilibiliClient bilibiliClient;
    private final VideoMapper videoMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final boolean redisEnabled;

    public VideoService(BilibiliClient bilibiliClient, VideoMapper videoMapper, StringRedisTemplate redis,
                        ObjectMapper json, @Value("${scout.redis}") boolean redisEnabled) {
        this.bilibiliClient = bilibiliClient;
        this.videoMapper = videoMapper;
        this.redis = redis;
        this.json = json;
        this.redisEnabled = redisEnabled;
    }

    public List<Video> searchAndSave(String keyword) {
        return searchAndSave(keyword, 1);
    }

    public List<Video> searchAndSave(String keyword, int page) {
        return searchAndSave(keyword, page, 0);
    }

    public List<Video> searchAndSave(String keyword, int page, long publishedAfter) {
        long start = System.nanoTime();
        String normalized = keyword.strip().replaceAll("\\s+", " ");
        String key = "biliscout:search:v1:" + ResearchPipeline.hash(page + "|" + publishedAfter + "|" + normalized);
        List<Video> videos = cachedSearch(key);
        boolean cacheHit = !videos.isEmpty();
        if (!cacheHit) videos = search(normalized, page, publishedAfter);
        videos.forEach(this::save);
        if (!cacheHit && !videos.isEmpty()) cacheSearch(key, videos);
        log.info("Bilibili search source={} page={} results={} elapsedMs={}", cacheHit ? "cache" : "live",
                page, videos.size(), Duration.ofNanos(System.nanoTime() - start).toMillis());
        return videos;
    }

    private List<Video> search(String keyword, int page, long publishedAfter) {
        JsonNode res = bilibiliClient.search(keyword, page, publishedAfter);
        int code = res.path("code").asInt();
        if (code != 0) throw new BilibiliApiException(code, "B 站搜索失败");
        List<Video> videos = new ArrayList<>();
        for (JsonNode item : res.path("data").path("result")) {
            Video video = VideoConverter.fromSearchItem(item);
            if (!video.getBvid().matches("BV[A-Za-z0-9]{10}")) continue;
            videos.add(video);
        }
        return videos;
    }

    private List<Video> cachedSearch(String key) {
        if (redisEnabled) {
            try {
                String payload = redis.opsForValue().get(key);
                if (payload != null) return new ArrayList<>(Arrays.asList(json.readValue(payload, Video[].class)));
            } catch (RuntimeException ignored) {
                log.debug("Bilibili search cache read unavailable");
            }
        }
        return List.of();
    }

    private void cacheSearch(String key, List<Video> videos) {
        if (redisEnabled) {
            try {
                redis.opsForValue().set(key, json.writeValueAsString(videos), SEARCH_TTL);
            } catch (RuntimeException ignored) {
                log.debug("Bilibili search cache write unavailable");
            }
        }
    }

    public void save(Video video) {
        long now = System.currentTimeMillis() / 1000;
        video.setCreatedAt(now);
        video.setUpdatedAt(now);
        videoMapper.upsert(video);
    }
}
