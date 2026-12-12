package com.yellres.biliscout.service;

import com.yellres.biliscout.service.ResearchData.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RankingEvidenceTest {
    private static final String QUESTION = "500 元以内，办公室用哪款键盘更安静？";
    private ProductMention keyboard(String price, String response) {
        var passages = Map.of(
                "a", new Passage("a", "videoA", "办公键盘横评", 1, 10, "K87 办公室打字很安静"),
                "b", new Passage("b", "videoB", "K87 体验", 1, 20, "K87 噪音小"),
                "c", new Passage("c", "videoC", "键盘选购", 1, 30, "K87 入手价" + price),
                "d", new Passage("d", "videoD", "键盘体验", 1, 40, "K87 手感好"));
        var ids = List.of("a","b","c","d");
        var group = List.of(new ProductEvidence("", "K87", ids,
                ids.stream().map(id -> new FeedbackEvidence(id, true, passages.get(id).text())).toList()));
        return RankingEvidence.review(QUESTION, RankingEvidence.candidate(group, passages),
                new ObjectMapper().readTree(response), ResearchPipeline.scoreProduct(group, passages, false), passages);
    }

    @Test
    void ranksUsingOnlyNoiseFeedbackAndCitesPrice() {
        var p = keyboard("299元", """
                {"product":"K87","missing":[],"votes":[0,1],"priceIndex":2,"price":"299元"}
                """);
        assertEquals(75, p.score());
        assertEquals(2, p.feedbackCount());
        assertEquals("c", p.sources().getFirst().id());
        assertTrue(p.evidenceNote().contains("299元"));
    }

    @Test
    void rejectsOverBudgetFabricatedPricesMissingVotesAndMalformedReviews() {
        String result = """
                {"product":"K87","missing":[],"votes":[0,1],"priceIndex":2,"price":"599元"}
                """;
        assertNull(keyboard("599元", result).score());
        assertNull(keyboard("1,599元", result).score());
        assertNull(keyboard("1599元", result.replace("599元","99元")).score());
        assertNull(keyboard("299元", result.replace("599元","299元").replace("[0,1]","[]")).score());
        assertNull(keyboard("299元", "{}").score());
    }
}
