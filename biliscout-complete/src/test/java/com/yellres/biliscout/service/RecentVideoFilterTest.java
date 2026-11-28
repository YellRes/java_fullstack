package com.yellres.biliscout.service;

import com.yellres.biliscout.entity.Video;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RecentVideoFilterTest {
    private static Video published(Long pubdate) {
        var video = new Video();
        video.setBvid("BV1xx411c7mD");
        video.setPubdate(pubdate);
        return video;
    }

    @Test
    void skipsVideosPublishedBeforeTheWindow() {
        assertTrue(ResearchPipeline.tooOld(published(999L), 1000));
        assertFalse(ResearchPipeline.tooOld(published(1000L), 1000));
        assertFalse(ResearchPipeline.tooOld(published(2000L), 1000));
    }

    @Test
    void keepsVideosWithoutPublishTime() {
        assertFalse(ResearchPipeline.tooOld(published(null), 1000));
        assertFalse(ResearchPipeline.tooOld(published(0L), 1000));
    }

    @Test
    void noWindowKeepsEverything() {
        assertFalse(ResearchPipeline.tooOld(published(1L), 0));
    }
}
