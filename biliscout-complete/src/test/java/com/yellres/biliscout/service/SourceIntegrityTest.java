package com.yellres.biliscout.service;

import com.yellres.biliscout.entity.Video;
import com.yellres.biliscout.service.ResearchData.Comment;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class SourceIntegrityTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void requiresEverySampleToHaveAVerifiablePositiveQuote() {
        Video video = video("枕头长期使用体验");
        List<Comment> comments = IntStream.rangeClosed(1, 8)
                .mapToObj(i -> new Comment(Integer.toString(i), 0, "用了 " + i + " 天，承托很稳。", i))
                .toList();
        var sample = SourceIntegrity.comments(video, comments).sample().stream()
                .map(comment -> SourceIntegrity.commentPassage(video, comment)).toList();
        var positive = json.createArrayNode();
        sample.forEach(passage -> positive.addObject().put("id", passage.id()).put("quote", "承托很稳"));
        assertNotNull(SourceIntegrity.positiveOnly(video, sample, positive));
        assertNull(SourceIntegrity.positiveOnly(video, sample.subList(0, 7), positive));
        positive.remove(7);
        positive.addObject().put("id", sample.getLast().id()).put("quote", "虚构好评");
        assertNull(SourceIntegrity.positiveOnly(video, sample, positive));
    }

    @Test
    void identicalCommentsFromOneKnownAccountDoNotCountAsCoordination() {
        Video video = video("枕头长期使用体验");
        String text = "这款枕头真的超好用非常值得入手！";
        var check = SourceIntegrity.comments(video, List.of(new Comment("1", 0, text, 10),
                new Comment("2", 0, text, 10), new Comment("3", 0, text)));
        assertTrue(check.repeatedIds().isEmpty());
        assertNull(check.repeated());
    }

    @Test
    void distinguishesDisclosureFromADenialAndRejectsAnInventedPromotionQuote() {
        assertNotNull(SourceIntegrity.disclosedPromotion(video("【品牌合作】枕头开箱"), ""));
        Video video = video("枕头长期使用体验");
        assertNull(SourceIntegrity.disclosedPromotion(video, "本视频没有赞助。"));
        assertNull(SourceIntegrity.disclosedPromotion(video, "本视频由谁赞助？"));
        var promotion = json.createObjectNode().put("sourceId", "description").put("quote", "专属券码下单");
        assertNull(SourceIntegrity.suspectedPromotion(video, video.getTitle(), "自费购买，长期使用。", Map.of(), promotion));
    }

    private static Video video(String title) {
        var video = new Video();
        video.setBvid("BV1xx411c7mD");
        video.setTitle(title);
        return video;
    }
}
