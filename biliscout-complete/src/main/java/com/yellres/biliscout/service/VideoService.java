package com.yellres.biliscout.service;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import com.yellres.biliscout.bilibili.BilibiliClient;
import com.yellres.biliscout.bilibili.VideoConverter;
import com.yellres.biliscout.entity.Video;
import com.yellres.biliscout.exception.BilibiliApiException;
import com.yellres.biliscout.mapper.VideoMapper;
import tools.jackson.databind.JsonNode;

@Service
public class VideoService {
    private final BilibiliClient bilibiliClient;
    private final VideoMapper videoMapper;

    public VideoService(BilibiliClient bilibiliClient, VideoMapper videoMapper) {
        this.bilibiliClient = bilibiliClient;
        this.videoMapper = videoMapper;
    }

    public List<Video> searchAndSave(String keyword) {
        return searchAndSave(keyword, 1);
    }

    public List<Video> searchAndSave(String keyword, int page) {
        return searchAndSave(keyword, page, 0);
    }

    public List<Video> searchAndSave(String keyword, int page, long publishedAfter) {
        JsonNode res = bilibiliClient.search(keyword, page, publishedAfter);
        int code = res.path("code").asInt();
        if (code != 0) throw new BilibiliApiException(code, "B 站搜索失败");
        List<Video> videos = new ArrayList<>();
        for (JsonNode item : res.path("data").path("result")) {
            Video video = VideoConverter.fromSearchItem(item);
            if (!video.getBvid().matches("BV[A-Za-z0-9]{10}")) continue;
            save(video);
            videos.add(video);
        }
        return videos;
    }

    public void save(Video video) {
        long now = System.currentTimeMillis() / 1000;
        video.setCreatedAt(now);
        video.setUpdatedAt(now);
        videoMapper.upsert(video);
    }
}
