package com.yellres.biliscout.eval;

import com.yellres.biliscout.service.ResearchData.Report;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static com.yellres.biliscout.eval.BusinessEvaluator.*;
import static com.yellres.biliscout.eval.EvalDataset.*;
import static org.junit.jupiter.api.Assertions.*;

class BusinessEvaluatorTest {
    // Abbreviated test inputs omit unrelated task counters. File imports stay strict.
    private static final tools.jackson.databind.json.JsonMapper STUB = JSON.rebuild()
            .disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

    private Sample sample(String id) throws IOException {
        return load().stream().filter(s -> s.scenario().id().equals(id)).findFirst().orElseThrow();
    }

    private Report report(String products) {
        return STUB.readValue("""
                {"overview":"选购报告","excluded":[],"findings":[],"products":%s}
                """.formatted(products), Report.class);
    }

    @Test void emptyRecommendationsCannotPassByOmission() throws Exception {
        var missing = new BusinessEvaluator(sample("budget-within")).grade(report("[]"));
        assertTrue(missing.errors().containsAll(List.of("MISSING_MENTION K87", "MISSING_RANK K87")));
        var metrics = EvalFlowTest.summarize("test", List.of(missing)).metrics();
        assertEquals(1.0, metrics.falseAbstentionRate());
        assertEquals(0.0, metrics.recall());
        assertEquals(0.0, metrics.f1());
        assertNull(metrics.precision());
        assertNull(metrics.correctAbstentionRate());
    }

    @Test void mentionWithoutRankIsValidWhenFeedbackIsInsufficient() throws Exception {
        var result = new BusinessEvaluator(sample("single-source")).grade(report("""
                [{"product":"K87","sources":[{"id":"deskA-1"}]}]
                """));
        assertEquals("PASS", result.status());
        var metrics = EvalFlowTest.summarize("test", List.of(result)).metrics();
        assertEquals(1.0, metrics.correctAbstentionRate());
        assertNull(metrics.recall());
        assertNull(metrics.f1());
    }

    @Test void duplicatedVotesAndDeclaredCountersDoNotCreateIndependentEvidence() throws Exception {
        var result = new BusinessEvaluator(sample("single-source")).grade(report("""
                [{"product":"K87","rank":1,"score":90,"videoSources":20,"sources":[{"id":"deskA-1"}],
                  "evidenceNote":"来源所述价格为 299元。","reasons":[
                    {"positive":true,"source":{"id":"deskA-1"},"quote":"打字很安静"},
                    {"positive":true,"source":{"id":"deskA-1"},"quote":"我买K87"}]}]
                """));
        assertTrue(result.errors().containsAll(List.of("INSUFFICIENT_FEEDBACK K87", "FORBIDDEN_RANK K87")));
        assertEquals(0, result.supported());
    }

    @Test void realIdAloneDoesNotProvePriceOrClaim() throws Exception {
        var result = new BusinessEvaluator(sample("budget-upper")).grade(report("""
                [{"product":"K98","score":70,"rank":1,"sources":[{"id":"boardC-1"},{"id":"fabricated"}],
                  "evidenceNote":"来源所述价格为 299元。","reasons":[
                    {"positive":true,"source":{"id":"boardC-1"},"quote":"完全无声"},
                    {"positive":true,"source":{"id":"boardA-1"},"quote":"办公室打字很安静"}]}]
                """));
        assertTrue(result.errors().containsAll(List.of("OVER_BUDGET K98 599 > 500", "INVALID_QUOTE K98 boardC-1",
                "WRONG_PRICE_EVIDENCE K98 expected=599", "UNKNOWN_SOURCE fabricated", "IRRELEVANT_FEEDBACK K98 boardA-1")));
        assertTrue(EvalFlowTest.newFailure(result));
    }

    @Test void checksCitationsOutsideProductList() throws Exception {
        var report = STUB.readValue("""
                {"overview":"报告","products":[],"excluded":[],"findings":[{"text":"测试","sources":[{"id":"fake"}]}],
                 "conclusion":{"text":"没有证据","sources":[]}}
                """, Report.class);
        var r = new BusinessEvaluator(sample("build-mentions")).grade(report);
        assertTrue(r.errors().containsAll(List.of("UNKNOWN_SOURCE fake", "UNCITED_CLAIM")));
    }

    @Test void detectsMissingAdAndUnknownPrice() throws Exception {
        var noAds = new BusinessEvaluator(sample("budget-hard-cap")).grade(report("[]"));
        assertEquals(0.0, noAds.ads().recall());
        assertTrue(noAds.errors().stream().anyMatch(e -> e.startsWith("AD_MISMATCH")));
        var unknown = new BusinessEvaluator(sample("budget-within")).grade(report("""
                [{"product":"K68","score":80,"rank":1,"sources":[{"id":"boardE-1"}]}]
                """));
        assertTrue(unknown.errors().contains("UNKNOWN_PRICE K68"));
    }

    @Test void malformedLabelsCannotBecomePassingCases() throws Exception {
        var base = sample("budget-within");
        var invalid = new Scenario("bad", "synthetic", "推荐键盘", null, 500, Set.of("K98"), false);
        assertThrows(IllegalArgumentException.class, () -> validate(
                new Sample(base.dataset(), invalid, base.clips(), base.evidence())));
    }

    @Test void importsBothApiEnvelopesAndReports(@TempDir Path dir) throws Exception {
        var file = dir.resolve("test.json");
        var raw = report("[]");
        JSON.writeValue(file.toFile(), raw);
        assertEquals(raw, EvalFlowTest.readReport(file));
        JSON.writeValue(file.toFile(), Map.of("code", 0, "data", raw));
        assertEquals(raw, EvalFlowTest.readReport(file));
        Files.writeString(file, "{}");
        assertThrows(IllegalArgumentException.class, () -> EvalFlowTest.readReport(file));
    }

    @Test void correctProductAndIdWithUnrelatedQuoteStillFails() throws Exception {
        var r = new BusinessEvaluator(sample("budget-within")).grade(report("""
                [{"product":"K87","rank":1,"score":75,"sources":[{"id":"boardA-1"}],
                  "evidenceNote":"来源所述价格为 299元。","reasons":[
                    {"positive":true,"source":{"id":"boardA-1"},"quote":"实付299元"},
                    {"positive":true,"source":{"id":"boardB-1"},"quote":"敲击噪音小"}]}]
                """));
        assertTrue(r.errors().contains("IRRELEVANT_FEEDBACK K87 boardA-1"));
        assertEquals(0, r.supported());
    }

    @Test void unscoredRunsHaveNoQualityScore() throws Exception {
        var c = sample("budget-within").scenario();
        var summary = EvalFlowTest.summarize("test", List.of(
                EvalFlowTest.incomplete(c, "SKIPPED", "missing"),
                EvalFlowTest.incomplete(c, "ERROR", "bad input")));
        assertEquals(1, summary.errors());
        assertEquals(1, summary.skipped());
        assertNull(summary.metrics().passRate());
        assertNull(summary.metrics().budgetCompliance());
    }

    @Test void calculatesMicroAveragesAcrossUnequalCases() {
        var counts = Counts.of(Set.of("A","B","D"), Set.of("A","B","C"))
                .plus(Counts.of(Set.of("E"), Set.of("E","F")));
        assertEquals(.75, counts.precision());
        assertEquals(.6, counts.recall());
        assertEquals(2.0 / 3, counts.f1());
    }
}
