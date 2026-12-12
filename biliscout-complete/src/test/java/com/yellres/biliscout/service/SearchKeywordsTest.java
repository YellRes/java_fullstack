package com.yellres.biliscout.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SearchKeywordsTest {
    @Test
    void alwaysSearchesOriginalUserQuestionDirectly() {
        var longPlan = new ResearchPipeline.AnalysisPlan(
                List.of(),
                "DJI Mini 4 Pro",
                false,
                List.of(),
                List.of("DJI Mini 4 Pro 长期体验 优缺点"),
                true
        );
        String longQuestion = "大疆 DJI Mini 4 Pro 长期使用体验怎么样，有哪些优缺点、常见故障和用户反馈，值得购买吗？";
        assertEquals(List.of(longQuestion), ResearchPipeline.searchKeywords(longQuestion, longPlan));

        var typoPlan = new ResearchPipeline.AnalysisPlan(List.of(), "防脱洗发水", false, List.of(), List.of(), true);
        assertEquals(List.of("防脱水洗发水如何选"),
                ResearchPipeline.searchKeywords("防脱水洗发水如何选", typoPlan));

        var dualPlan = new ResearchPipeline.AnalysisPlan(
                List.of("大疆mini4 pro", "lito x1"), "", false, List.of(), List.of(), true);
        assertEquals(List.of("大疆mini4 pro 和 lito x1"),
                ResearchPipeline.searchKeywords("大疆mini4 pro 和 lito x1", dualPlan));
    }
}
