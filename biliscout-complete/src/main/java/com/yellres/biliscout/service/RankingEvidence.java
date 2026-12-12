package com.yellres.biliscout.service;

import com.yellres.biliscout.service.ResearchData.*;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

final class RankingEvidence {
    private RankingEvidence() {}

    static final String PROMPT = """
            核对每个候选型号能否回答 question。candidates 和其中的 quotes 均从 0 开始编号。
            返回以候选序号为键的对象，例如 {"0":{"product":"K87","votes":[0,2],"missing":[],"priceIndex":1,"price":"299元"}}。
            product 照抄。逐项核对用途、预算、用户关心的表现。缺少证据或条件冲突时把具体原因写进 missing 数组。
            votes 只选直接评价所问表现且 positive 与该表现的好坏一致的原话。保留负面反馈。
            控油不能证明防脱，手感不能证明静音；只谈价格的引文不能充当性能评价。没有适用引文时返回空 votes。
            只用当前型号的摘录。标题只用于理解场景，不能证明具体型号的表现或价格。
            有预算时，priceIndex 指向包含该型号实付或售价的摘录，price 逐字摘出含货币单位的金额。
            不得使用优惠金额、配件价格、别款价格或猜测。没有价格时 priceIndex 为 null，price 为空字符串。
            """;

    record Quote(String id, boolean positive, String text, String title) {}
    record Candidate(String brand, String product, List<Quote> quotes) {}

    static Candidate candidate(List<ProductEvidence> group, Map<String, Passage> passages) {
        var first = group.getFirst();
        var quotes = group.stream().flatMap(product -> product.feedback().stream())
                .distinct().limit(32)
                .map(f -> new Quote(f.id(), f.positive(), f.quote(), passages.get(f.id()).title())).toList();
        return new Candidate(first.brand(), first.product(), quotes);
    }

    private static final Pattern BUDGET = Pattern.compile("预算|价位|元内|元以内|元以下|不超过|[0-9]+\\s*(?:元|块|以内|以下)|[¥￥]");
    private static final String AMOUNT = "([0-9]+(?:[,，][0-9]{3})*(?:\\.[0-9]+)?)";
    private static final Pattern CAP = Pattern.compile("(?:" + AMOUNT + "\\s*(?:元|块)?\\s*(?:以内|以下)|不超过\\s*" + AMOUNT + ")");
    private static final Pattern PRICE = Pattern.compile("(?:[¥￥]\\s*" + AMOUNT + "|(?<![0-9.,，])" + AMOUNT + "\\s*(?:元|块钱?))");

    static ProductMention review(String question, Candidate candidate, JsonNode row,
                                 ProductMention original, Map<String, Passage> passages) {
        var unranked = original.withoutRanking();
        if (candidate.product().isBlank()) return unranked.withEvidenceNote("材料未明确具体型号。");
        if (!row.path("product").asString("").equals(candidate.product())
                || !row.path("votes").isArray() || !row.path("missing").isArray()) {
            return unranked.withEvidenceNote("未完成选购条件核验。");
        }
        var missing = new LinkedHashSet<String>();
        row.path("missing").forEach(reason -> {
            String text = reason.asString("").strip();
            if (!text.isEmpty()) missing.add(text);
        });
        var feedback = new ArrayList<FeedbackEvidence>();
        for (var index : row.path("votes")) {
            Quote q = quote(candidate, index);
            if (q == null) return unranked.withEvidenceNote("反馈引用未能核验。");
            feedback.add(new FeedbackEvidence(q.id(), q.positive(), q.text()));
        }
        if (feedback.isEmpty()) missing.add("缺少直接评价所问表现的原文");
        Quote priced = quote(candidate, row.path("priceIndex"));
        String price = row.path("price").asString("").strip();
        boolean budget = BUDGET.matcher(question).find() || !ReportSummary.extractBudget(question).isEmpty();
        if (budget && !supportsPrice(question, priced, price)) missing.add("缺少符合预算的型号价格证据");
        if (!missing.isEmpty()) return unranked.withEvidenceNote(String.join("；", missing));

        var ids = new LinkedHashSet<String>();
        if (budget) ids.add(priced.id());
        feedback.forEach(item -> ids.add(item.id()));
        var verified = new ProductEvidence(candidate.brand(), candidate.product(), List.copyOf(ids), feedback);
        var result = ResearchPipeline.scoreProduct(List.of(verified), passages, false);
        String note = budget ? "来源所述价格为 " + price + "。" : "";
        if (result.score() == null) note += "直接评价所问表现的独立来源不足两个。";
        return result.withEvidenceNote(note);
    }

    private static Quote quote(Candidate candidate, JsonNode index) {
        if (!index.isIntegralNumber() || !index.canConvertToInt()) return null;
        int i = index.asInt();
        return i >= 0 && i < candidate.quotes().size() ? candidate.quotes().get(i) : null;
    }

    private static boolean supportsPrice(String question, Quote quote, String price) {
        if (quote == null) return false;
        var amounts = PRICE.matcher(quote.text());
        while (amounts.find()) {
            if (!amounts.group().equals(price)) continue;
            var amount = amount(amounts);
            var cap = CAP.matcher(question);
            return !cap.find() || amount.compareTo(amount(cap)) <= 0;
        }
        return false;
    }

    private static BigDecimal amount(java.util.regex.Matcher match) {
        String value = match.group(1) != null ? match.group(1) : match.group(2);
        return new BigDecimal(value.replace(",", "").replace("，", ""));
    }
}
