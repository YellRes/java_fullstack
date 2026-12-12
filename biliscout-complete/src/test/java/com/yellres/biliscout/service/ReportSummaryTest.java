package com.yellres.biliscout.service;

import com.yellres.biliscout.service.ResearchData.FeedbackEvidence;
import com.yellres.biliscout.service.ResearchData.Passage;
import com.yellres.biliscout.service.ResearchData.ProductEvidence;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ReportSummaryTest {
    @Test
    void mentionsTopicSupportsInsertedWordsAndBilingualBrandsWithoutCrossBrandLeakage() {
        String topic = "大疆 DJI Mini 4 Pro";
        assertTrue(ReportSummary.mentionsTopic("大疆DJI mini4pro开箱", topic));
        assertTrue(ReportSummary.mentionsTopic("大疆无人机DJI Mini 4 Pro买前必看20个特点", topic));
        assertTrue(ReportSummary.mentionsTopic("炸机的三大原因｜大疆Mini 4 Pro的避障可靠吗？", topic));
        assertTrue(ReportSummary.mentionsTopic("DJI Mini 4 Pro 测评", topic));
        assertFalse(ReportSummary.mentionsTopic("大疆 Air 3 长期评测", topic));

        assertFalse(ReportSummary.mentionsTopic("iPhone 18 Pro 评测", "小米 18 Pro"));
        assertTrue(ReportSummary.mentionsTopic("天国拯救2实测", "天国拯救 2"));
        assertFalse(ReportSummary.mentionsTopic("测试视频 2", "天国拯救 2"));
    }

    @Test
    void isRelatedReviewWorksWithOrWithoutRequiredContext() {
        assertTrue(ReportSummary.isRelatedReview(
                "【2026年双11电脑桌推荐】买桌子别只看价格", "电脑桌", List.of()));
        assertTrue(ReportSummary.isRelatedReview(
                "温差十几度？！【8款恒温水壶，对比横评】", "恒温水壶", List.of()));
        assertFalse(ReportSummary.isRelatedReview(
                "电脑桌组装教程", "电脑桌", List.of()));

        assertTrue(ReportSummary.isRelatedReview(
                "Mac 用户必备配件！贝尔金七合一扩展坞使用体验", "拓展坞", List.of("mac")));
        assertTrue(ReportSummary.isRelatedReview(
                "【建议收藏】静音/Mac/游戏 办公必看！2026矮轴键盘年度大横评", "键盘", List.of("办公室")));
        assertFalse(ReportSummary.isRelatedReview(
                "Windows 扩展坞横评", "拓展坞", List.of("mac")));
    }

    @Test
    void recommendationEvidenceSkipsGenericMaterialCategoriesAndMatchesOfficeContext() {
        var plan = new ResearchPipeline.AnalysisPlan(
                List.of(), "键盘", true, List.of("办公室"), List.of(), true);
        String p1 = "BV1-1";
        String p2 = "BV2-1";
        var passages = Map.of(
                p1, new Passage(p1, "BV1", "办公静音键盘横评", 1, 10, "K87 静音轴打字确实轻。"),
                p2, new Passage(p2, "BV2", "枕头横评", 1, 20, "乳胶枕睡了半个月实在不习惯。")
        );
        var officeKeyboard = new ProductEvidence("", "K87", List.of(p1),
                List.of(new FeedbackEvidence(p1, true, "K87 静音轴打字确实轻")));
        var genericMaterial = new ProductEvidence("", "乳胶枕", List.of(p2),
                List.of(new FeedbackEvidence(p2, false, "乳胶枕睡了半个月实在不习惯")));

        var verified = ResearchPipeline.recommendationEvidence(List.of(officeKeyboard, genericMaterial), passages, plan);
        assertEquals(1, verified.size());
        assertEquals("K87", verified.getFirst().product());
    }

    @Test
    void handlesTypoTopicCorrectionAndNonProductTravelQuestions() {
        assertTrue(ReportSummary.validTopic("防脱洗发水", "防脱水洗发水如何选"));
        assertTrue(ReportSummary.validTopic("防脱发洗发水", "防脱水洗发水如何选"));
        assertFalse(ReportSummary.validTopic("手机", "200元以内的情趣内衣"));

        assertTrue(ReportSummary.mentionsTopic("实测8款防脱洗发水，到底有没有用？", "防脱水洗发水"));
        assertFalse(ReportSummary.mentionsTopic("摩洛哥油保湿洗发水测评", "防脱水洗发水"));

        assertFalse(ReportSummary.wantsRecommendations("日本要去玩哪几个地方", "recommendation"));
        assertFalse(ReportSummary.wantsRecommendations("日本景点推荐", "recommendation"));
        assertFalse(ReportSummary.wantsRecommendations("防脱水洗发水如何选", "recommendation"));
        assertTrue(ReportSummary.wantsRecommendations("旅游用哪款相机更轻？", "recommendation"));
        assertTrue(ReportSummary.wantsRecommendations("冬天 300 以内的冲锋衣推荐", "recommendation"));
    }

    @Test
    void recognizesDualModelsJoinedByHeWithoutFalsePositivesOnAttributes() throws Exception {
        var json = new tools.jackson.databind.ObjectMapper();
        var twoModels = json.readTree("[\"大疆mini4 pro\", \"lito x1\"]");
        var empty = json.readTree("[]");
        assertEquals(List.of("大疆mini4 pro", "lito x1"),
                ReportSummary.targets(empty, twoModels, "大疆mini4 pro 和 lito x1"));
        assertTrue(ReportSummary.targets(empty, json.readTree("[\"DJI Mini 4 Pro\"]"),
                "大疆 Mini 4 Pro 长期使用有哪些优缺点，常见故障和用户反馈").isEmpty());
        assertTrue(ReportSummary.validMultiTargetKeyword("大疆mini4 pro lito x1 对比", List.of("大疆mini4 pro", "lito x1")));
        assertFalse(ReportSummary.validMultiTargetKeyword("大疆mini4 pro 评测", List.of("大疆mini4 pro", "lito x1")));
    }
}
