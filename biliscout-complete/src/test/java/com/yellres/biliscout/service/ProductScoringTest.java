package com.yellres.biliscout.service;

import com.yellres.biliscout.service.ResearchData.FeedbackEvidence;
import com.yellres.biliscout.service.ResearchData.Passage;
import com.yellres.biliscout.service.ResearchData.ProductEvidence;
import com.yellres.biliscout.service.ResearchData.ProductMention;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProductScoringTest {
    private final Map<String, Passage> passages = new LinkedHashMap<>();

    private String video(String bvid, int part) {
        String id = bvid + "-" + part;
        passages.put(id, new Passage(id, bvid, "视频" + bvid, 1, part * 10, "字幕" + id));
        return id;
    }

    private String comment(String bvid, String commentId) {
        String id = bvid + "-c-" + commentId;
        passages.put(id, new Passage(id, bvid, "视频" + bvid, 0, 0, "评论" + id));
        return id;
    }

    private static ProductEvidence product(String brand, String model, Object... idAndStance) {
        var ids = new ArrayList<String>();
        var feedback = new ArrayList<FeedbackEvidence>();
        for (int i = 0; i < idAndStance.length; i += 2) {
            String id = (String) idAndStance[i];
            if (!ids.contains(id)) ids.add(id);
            feedback.add(new FeedbackEvidence(id, (Boolean) idAndStance[i + 1], "反馈" + i + id));
        }
        return new ProductEvidence(brand, model, ids, feedback);
    }

    private ProductMention find(List<ProductMention> result, String model) {
        return result.stream().filter(p -> p.product().equals(model)).findFirst().orElseThrow();
    }

    @Test
    void oneVideoPraisingManyTimesCountsAsOneSourceAndIsNotRanked() {
        String a = video("BV1", 1), b = video("BV1", 2), c = video("BV1", 3), d = video("BV1", 4);
        var result = ResearchPipeline.productMentions(
                List.of(product("甲", "A1", a, true, b, true, c, true, d, true)), passages, false);
        var mention = result.getFirst();
        assertEquals(4, mention.feedbackCount());
        assertEquals(1, mention.videoSources());
        assertEquals(0, mention.commentSources());
        assertNull(mention.score());
        assertNull(mention.rank());
    }

    @Test
    void ranksByIndependentSourcesNotSentenceCount() {
        // 乙：一个视频夸 4 句 + 一条评论夸 → 2 个好评来源 → (2+1)/(2+2) = 75
        var loud = product("乙", "B1", video("BV2", 1), true, video("BV2", 2), true,
                video("BV2", 3), true, video("BV2", 4), true, comment("BV2", "1"), true);
        // 丙：两个视频夸、一条评论骂 → 2 好 1 坏 → (2+1)/(3+2) = 60
        var spread = product("丙", "C1", video("BV3", 1), true, video("BV4", 1), true,
                comment("BV3", "2"), false);
        var result = ResearchPipeline.productMentions(List.of(spread, loud), passages, false);

        var b = find(result, "B1");
        assertEquals(75, b.score());
        assertEquals(1, b.rank());
        assertEquals(1, b.videoSources());
        assertEquals(1, b.commentSources());

        var c = find(result, "C1");
        assertEquals(60, c.score());
        assertEquals(2, c.rank());
        assertEquals(2, c.videoSources());
        assertEquals(1, c.commentSources());
    }

    @Test
    void mixedSourceCountsBothWaysAndTieBreaksBySourceCount() {
        // 丁：一个视频有好有坏 + 一条评论好 → 好 2 坏 1 → 60，2 个来源
        var mixed = product("丁", "D1", video("BV5", 1), true, video("BV5", 2), false, comment("BV5", "3"), true);
        // 戊：两个视频好、一个视频坏 → 同样 60，但有 3 个来源
        var wider = product("戊", "E1", video("BV6", 1), true, video("BV7", 1), true, video("BV8", 1), false);
        var result = ResearchPipeline.productMentions(List.of(mixed, wider), passages, false);

        var d = find(result, "D1");
        var e = find(result, "E1");
        assertEquals(60, d.score());
        assertEquals(60, e.score());
        assertEquals(1, d.rank());
        assertEquals(1, e.rank());
        // 同分并列，来源多的（戊，3 个）排在前面
        assertEquals("E1", result.getFirst().product());
        assertEquals(2, d.videoSources() + d.commentSources());
    }

    @Test
    void modelWithoutBrandMergesIntoTheOnlyBrandedGroup() {
        // 视频 A 说「亚朵 二代低枕」，视频 B 只说「二代低枕」→ 合成一组，2 个来源，可以排名
        var branded = product("亚朵", "二代低枕", video("BV12", 1), true);
        var bare = product("", "二代 低枕", video("BV13", 1), true);
        var result = ResearchPipeline.productMentions(List.of(branded, bare), passages, false);
        assertEquals(1, result.size());
        var merged = result.getFirst();
        assertEquals("亚朵", merged.brand());
        assertEquals(2, merged.videoSources());
        assertEquals(75, merged.score());
        assertEquals(1, merged.rank());
    }

    @Test
    void brandWrittenIntoModelStillMerges() {
        // 一个写成「亚朵 / 亚朵二代低枕」，一个写成「亚朵 / 二代低枕」，还有一个没写品牌
        var full = product("亚朵", "亚朵二代低枕", video("BV17", 1), true);
        var plain = product("亚朵", "二代低枕", video("BV18", 1), false);
        var bare = product("", "二代低枕", video("BV19", 1), true);
        var result = ResearchPipeline.productMentions(List.of(full, plain, bare), passages, false);
        assertEquals(1, result.size());
        assertEquals(3, result.getFirst().videoSources());
        assertEquals("亚朵二代低枕", result.getFirst().product());
    }

    @Test
    void modelWithoutBrandStaysApartWhenTwoBrandsShareIt() {
        // 两个品牌都有「Pro」，分不清是哪家的，不合并
        var a = product("甲", "Pro", video("BV14", 1), true);
        var b = product("乙", "Pro", video("BV15", 1), true);
        var bare = product("", "pro", video("BV16", 1), true);
        var result = ResearchPipeline.productMentions(List.of(a, b, bare), passages, false);
        assertEquals(3, result.size());
    }

    @Test
    void unrankedProductsGoLast() {
        var single = product("己", "F1", comment("BV9", "4"), true);
        var ranked = product("庚", "G1", video("BV10", 1), false, video("BV11", 1), false);
        var result = ResearchPipeline.productMentions(List.of(single, ranked), passages, false);
        assertEquals("G1", result.get(0).product());
        assertEquals(25, result.get(0).score());
        assertEquals("F1", result.get(1).product());
        assertNull(result.get(1).score());
    }
}
