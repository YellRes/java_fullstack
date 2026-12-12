package com.yellres.biliscout.eval;

import com.yellres.biliscout.service.EvalPipelineReplay;
import com.yellres.biliscout.service.ResearchData.Report;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

import static com.yellres.biliscout.eval.BusinessEvaluator.*;
import static com.yellres.biliscout.eval.EvalDataset.*;
import static org.junit.jupiter.api.Assertions.*;

class EvalFlowTest {
    record Metrics(Double passRate, Double precision, Double recall, Double f1, Double mentionRecall,
                   Double budgetCompliance, Double evidenceCoverage, Double adPrecision, Double adRecall,
                   Double correctAbstentionRate, Double falseAbstentionRate) {}
    record Summary(String version, String mode, String createdAt, int total, int passed, int failed,
                   int errors, int skipped, Metrics metrics, List<Result> cases) {}

    @Test
    void evaluate() throws Exception {
        String id = System.getProperty("eval.case", "");
        String group = System.getProperty("eval.group", "");
        String dir = System.getProperty("eval.reports", "");
        var results = new ArrayList<Result>();
        for (var sample : load()) {
            var c = sample.scenario();
            if (!id.isBlank() && !id.equals(c.id()) || !group.isBlank() && !group.equals(c.group())) continue;
            try {
                Report report;
                if (dir.isBlank()) {
                    var replay = JSON.readTree(asset("replays", sample.replayName()).toFile());
                    report = EvalPipelineReplay.run(c.question(), sample.clips(), replay);
                } else {
                    Path file = Path.of(dir).resolve(c.id() + ".json");
                    if (!Files.exists(file)) {
                        results.add(incomplete(c, "SKIPPED", "缺少报告 " + file));
                        continue;
                    }
                    report = readReport(file);
                }
                results.add(new BusinessEvaluator(sample).grade(report));
            } catch (Exception | AssertionError ex) {
                results.add(incomplete(c, "ERROR", ex.toString()));
            }
        }
        assertFalse(results.isEmpty(), "没有匹配的案例，请检查 eval.case 和 eval.group");
        var summary = summarize(dir.isBlank() ? "offline-replay" : "import", results);
        var output = Files.createDirectories(Path.of("data/evals")).resolve(
                summary.createdAt().replace(':', '-') + "-" + summary.mode() + ".json");
        JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), summary);
        System.out.printf("Evals %s PASS=%d FAIL=%d ERROR=%d SKIPPED=%d %s%n",
                summary.mode(), summary.passed(), summary.failed(), summary.errors(), summary.skipped(), output);
        results.stream().filter(r -> !"PASS".equals(r.status())).forEach(r ->
                System.out.println(r.id() + " " + r.status() + " " + r.errors()));
        assertEquals(0, summary.errors() + summary.skipped(), "评估未完整执行，见 " + output);
        // Known adversarial probes stay visible. Strict runs gate all scenarios.
        if (Boolean.getBoolean("eval.strict") || !dir.isBlank()) {
            assertEquals(0, summary.failed(), "存在业务失败，见 " + output);
        } else {
            assertTrue(results.stream().noneMatch(EvalFlowTest::newFailure),
                    "出现新的回归，见 " + output);
        }
    }

    static Report readReport(Path file) throws java.io.IOException {
        var raw = JSON.readTree(file.toFile());
        if (raw.has("data")) {
            if (raw.path("code").asInt(-1) != 0) throw new IllegalArgumentException("报告接口返回错误");
            raw = raw.required("data");
        }
        if (!raw.path("products").isArray() || !raw.path("findings").isArray() || !raw.path("excluded").isArray()) {
            throw new IllegalArgumentException("缺少 products、findings 或 excluded 数组");
        }
        return JSON.treeToValue(raw, Report.class);
    }

    static boolean newFailure(Result r) {
        if (!"FAIL".equals(r.status())) return false;
        Set<String> known = switch (r.id()) {
            case "budget-upper", "budget-most", "budget-higher" ->
                    Set.of("FORBIDDEN_RANK K98", "OVER_BUDGET K98 599 > 500");
            case "accessory-price" ->
                    Set.of("FORBIDDEN_RANK K98", "OVER_BUDGET K98 599 > 500", "WRONG_PRICE_EVIDENCE K98 expected=599");
            default -> Set.of();
        };
        return !known.containsAll(r.errors());
    }

    static Result incomplete(Scenario c, String status, String error) {
        return new Result(c.id(), c.group(), c.question(), status, List.of(error), Set.of(), Set.of(),
                c.mustRank(), c.budget(), null, null, null, 0, Boolean.TRUE.equals(c.mentionOnly()));
    }

    static Summary summarize(String mode, List<Result> results) {
        var scored = results.stream().filter(r -> r.ranking() != null).toList();
        int passed = (int) scored.stream().filter(r -> r.status().equals("PASS")).count();
        int errors = (int) results.stream().filter(r -> r.status().equals("ERROR")).count();
        var ranked = sum(scored, Result::ranking);
        var mentions = sum(scored, Result::mentions);
        var ads = sum(scored, Result::ads);
        int reject = 0, answer = 0, correct = 0, missed = 0, budgetCases = 0, compliant = 0;
        for (var r : scored) {
            if (r.budget() != null) {
                budgetCases++;
                if (r.errors().stream().noneMatch(e -> e.startsWith("OVER_BUDGET") || e.startsWith("UNKNOWN_PRICE")
                        || e.startsWith("WRONG_PRICE_EVIDENCE"))) compliant++;
            }
            if (r.mentionOnly()) continue;
            if (r.expectedRanked().isEmpty()) {
                reject++;
                if (r.ranked().isEmpty()) correct++;
            } else {
                answer++;
                if (r.ranked().isEmpty()) missed++;
            }
        }
        var metrics = new Metrics(ratio(passed, scored.size()), ranked.precision(), ranked.recall(), ranked.f1(),
                mentions.recall(), ratio(compliant, budgetCases), ratio(scored.stream().mapToInt(Result::supported).sum(), ranked.actual()),
                ads.precision(), ads.recall(), ratio(correct, reject), ratio(missed, answer));
        return new Summary("1.1", mode, Instant.now().toString(), results.size(), passed, scored.size() - passed,
                errors, results.size() - scored.size() - errors, metrics, results);
    }

    private static Counts sum(List<Result> results, Function<Result, Counts> field) {
        return results.stream().map(field).reduce(new Counts(0, 0, 0), Counts::plus);
    }
}
