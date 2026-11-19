package com.yellres.biliscout.bilibili;

import com.yellres.biliscout.entity.Video;

import tools.jackson.databind.JsonNode;

public class VideoConverter {
    // 搜索结果的一条 → Video；时间由调用方设置
    public static Video fromSearchItem(JsonNode item) {

        String originTitle = item.path("title").asString();
        String bvid = item.path("bvid").asString();
        // 左边是 B 站的字段名，不是我们的字段名
        Long play = item.path("play").asLong();
        Long like = item.path("like").asLong();

        Video video = new Video();
        video.setTitle(originTitle.replaceAll("<[^>]+>", ""));
        video.setBvid(bvid);
        video.setPlayCount(play);
        video.setLikeCount(like);
        video.setMid(item.path("mid").asLong());
        video.setAuthor(item.path("author").asString());
        video.setDescription(item.path("description").asString());
        video.setPubdate(item.path("pubdate").asLong());

        return video;
    }
}
