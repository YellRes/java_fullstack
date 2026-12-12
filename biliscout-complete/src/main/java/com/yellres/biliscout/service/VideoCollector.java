package com.yellres.biliscout.service;

import com.yellres.biliscout.bilibili.BilibiliClient;
import com.yellres.biliscout.exception.BilibiliApiException;
import com.yellres.biliscout.service.ResearchData.Comment;
import com.yellres.biliscout.service.ResearchData.Cue;
import com.yellres.biliscout.service.ResearchData.Material;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class VideoCollector {
    private static final int COMMENT_PAGE_LIMIT = 3;
    private final BilibiliClient client;

    public VideoCollector(BilibiliClient client) {
        this.client = client;
    }

    public Material collect(String bvid) {
        JsonNode detail = client.detail(bvid);
        String description = detail.path("desc").asString("");
        List<Cue> cues = new ArrayList<>();
        // shortcut: only the first part is sampled, expand to full multipart coverage if needed.
        long cid = detail.path("cid").asLong();
        if (cid > 0) {
            JsonNode track = chooseTrack(client.tracks(bvid, cid));
            if (track != null) {
                for (JsonNode row : client.subtitle(track.path("subtitle_url").asString())) {
                    String text = row.path("content").asString().strip();
                    double from = row.path("from").asDouble(-1);
                    double to = row.path("to").asDouble(-1);
                    if (!text.isBlank() && from >= 0 && to >= from && Double.isFinite(to)) {
                        cues.add(new Cue(1, from, to, text));
                    }
                }
            }
        }
        long aid = detail.path("aid").asLong();
        if (aid <= 0) return new Material(cues, List.of(), false, description);
        Map<String, Comment> comments = new LinkedHashMap<>();
        var visitedOffsets = new HashSet<String>();
        String offset = "";
        for (int page = 0; page < COMMENT_PAGE_LIMIT && visitedOffsets.add(offset); page++) {
            BilibiliClient.CommentPage batch;
            try {
                batch = client.comments(aid, offset);
            } catch (BilibiliApiException error) {
                if (page == 0 || Thread.currentThread().isInterrupted()) throw error;
                return new Material(cues, List.copyOf(comments.values()), true, description);
            }
            if (batch.replies().isEmpty()) break;
            for (JsonNode row : batch.replies()) {
                String id = row.path("rpid_str").asString(row.path("rpid").asString());
                String message = row.path("content").path("message").asString();
                if (id.matches("[0-9]{1,32}") && !message.isBlank()) {
                    long authorId = row.path("mid").asLong(row.path("member").path("mid").asLong());
                    comments.putIfAbsent(id, new Comment(id, row.path("like").asLong(), message, authorId));
                }
            }
            offset = batch.nextOffset();
            if (offset.isBlank()) break;
        }
        return new Material(cues, List.copyOf(comments.values()), false, description);
    }

    private JsonNode chooseTrack(JsonNode tracks) {
        JsonNode best = null;
        for (JsonNode item : tracks) {
            if (item.path("subtitle_url").asString().isBlank()) continue;
            String language = item.path("lan").asString();
            if (language.startsWith("zh")) return item;
            if (best == null || language.contains("zh")) best = item;
        }
        return best;
    }
}
