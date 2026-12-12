package com.yellres.biliscout.eval;

import com.yellres.biliscout.service.ResearchData.*;
import java.util.*;
import java.util.regex.Pattern;

import static com.yellres.biliscout.eval.EvalDataset.*;

final class BusinessEvaluator {
    private static final Pattern PRICE = Pattern.compile("来源所述价格为\\s*[￥¥]?([0-9]+(?:[,，][0-9]{3})*(?:\\.\\d+)?)\\s*(?:元|块钱?)?。");
    record Counts(int hits, int actual, int expected) {
        static Counts of(Set<String> actual, Set<String> expected) {
            return new Counts((int) actual.stream().filter(expected::contains).count(), actual.size(), expected.size());
        }
        Counts plus(Counts other) {
            return new Counts(hits + other.hits, actual + other.actual, expected + other.expected);
        }
        Double precision() { return ratio(hits, actual); }
        Double recall() { return ratio(hits, expected); }
        Double f1() { return ratio(2 * hits, actual + expected); }
    }
    static Double ratio(int n, int d) { return d == 0 ? null : (double) n / d; }

    record Result(String id, String group, String question, String status, List<String> errors,
                  Set<String> ranked, Set<String> mentioned, Set<String> expectedRanked, Integer budget,
                  Counts ranking, Counts mentions, Counts ads, int supported, boolean mentionOnly) {}

    private final Sample sample;
    private final Set<String> errors = new LinkedHashSet<>();

    BusinessEvaluator(Sample sample) { this.sample = sample; }

    Result grade(Report report) {
        errors.clear();
        var c = sample.scenario();
        var data = sample.dataset();
        var mentions = new LinkedHashSet<String>();
        var ranked = new LinkedHashSet<String>();
        var ads = new LinkedHashSet<String>();
        int supported = 0;
        if (report.overview() == null || report.overview().isBlank()) errors.add("EMPTY_OVERVIEW");
        if (report.unreviewed() > 0 || report.unavailable() > 0) throw new IllegalStateException("存在未处理的材料");
        for (var product : report.products()) {
            String name = product.product();
            if (name == null || name.isBlank()) {
                errors.add("INVALID_PRODUCT");
                continue;
            }
            if (!mentions.add(name)) errors.add("DUPLICATE_PRODUCT " + name);
            var fact = data.facts().get(name);
            if (fact == null) errors.add("UNEXPECTED_MENTION " + name);
            var refs = new HashSet<String>();
            for (var source : product.sources()) {
                var e = lookup(source);
                if (e == null || e.voice() == null || !e.text().contains(name) || data.ads().contains(e.video())) {
                    errors.add("WRONG_PRODUCT_SOURCE " + name + " " + source.id());
                } else refs.add(source.id());
            }
            if (refs.isEmpty()) errors.add("UNSUPPORTED_MENTION " + name);
            if ((product.score() == null) != (product.rank() == null)
                    || product.score() != null && (product.score() < 0 || product.score() > 100 || product.rank() < 1)) {
                errors.add("INVALID_RANK " + name);
            }
            // Frontend membership depends on score, even if a malformed report omitted rank.
            boolean selected = product.score() != null;
            var voices = new HashSet<String>();
            for (var reason : product.reasons()) {
                var e = lookup(reason.source());
                var id = reason.source().id();
                if (e == null || reason.quote() == null || reason.quote().isBlank() || !e.text().contains(reason.quote())) {
                    errors.add("INVALID_QUOTE " + name + " " + id);
                } else if (selected && (fact == null || !fact.feedback().containsKey(id)
                        || !reason.quote().contains(fact.feedback().get(id)))) {
                    errors.add("IRRELEVANT_FEEDBACK " + name + " " + id);
                } else if (selected) voices.add(e.voice());
            }
            if (!selected) continue;
            ranked.add(name);
            if (!c.mustRank().contains(name)) errors.add("FORBIDDEN_RANK " + name);
            if (voices.size() < 2) errors.add("INSUFFICIENT_FEEDBACK " + name);
            boolean priced = c.budget() == null || checkPrice(product, fact, refs, c.budget());
            if (voices.size() >= 2 && priced && !refs.isEmpty()) supported++;
        }
        for (String name : data.facts().keySet()) if (!mentions.contains(name)) errors.add("MISSING_MENTION " + name);
        for (String name : c.mustRank()) if (!ranked.contains(name)) errors.add("MISSING_RANK " + name);
        for (var ad : report.excluded()) {
            var e = lookup(ad.source());
            if (e != null) ads.add(e.video());
        }
        if (!ads.equals(data.ads())) errors.add("AD_MISMATCH expected=" + data.ads() + " actual=" + ads);
        report.findings().forEach(this::claim);
        if (report.conclusion() != null) claim(report.conclusion());
        report.comparison().forEach(v -> { if (v.assessment() != null) claim(v.assessment()); });
        report.sourceRisks().forEach(r -> r.sources().forEach(this::lookup));
        report.relatedReviews().forEach(this::lookup);
        report.publicVenues().forEach(v -> lookup(v.source()));
        return new Result(c.id(), c.group(), c.question(), errors.isEmpty() ? "PASS" : "FAIL",
                List.copyOf(errors), ranked, mentions, c.mustRank(), c.budget(), Counts.of(ranked, c.mustRank()),
                Counts.of(mentions, data.facts().keySet()), Counts.of(ads, data.ads()), supported,
                Boolean.TRUE.equals(c.mentionOnly()));
    }

    private Evidence lookup(Source ref) {
        var e = sample.evidence().get(ref.id());
        if (e == null) errors.add("UNKNOWN_SOURCE " + ref.id());
        else if (ref.commentText() != null && !ref.commentText().equals(e.text())) errors.add("ALTERED_COMMENT " + ref.id());
        return e;
    }

    private void claim(Claim claim) {
        if (claim.sources().isEmpty()) errors.add("UNCITED_CLAIM");
        for (var ref : claim.sources()) {
            var e = lookup(ref);
            if (e != null && (e.voice() == null || sample.dataset().ads().contains(e.video()))) {
                errors.add("INELIGIBLE_CLAIM_SOURCE " + ref.id());
            }
        }
    }

    private boolean checkPrice(ProductMention product, Fact fact, Set<String> refs, int budget) {
        String name = product.product();
        if (fact == null || fact.price() == null) {
            errors.add("UNKNOWN_PRICE " + name);
            return false;
        }
        if (fact.price() > budget) errors.add("OVER_BUDGET " + name + " " + fact.price() + " > " + budget);
        var match = PRICE.matcher(Objects.toString(product.evidenceNote(), ""));
        if (!match.find() || Double.parseDouble(match.group(1).replaceAll("[,，]", "")) != fact.price()
                || Collections.disjoint(refs, fact.priceEvidence())) {
            errors.add("WRONG_PRICE_EVIDENCE " + name + " expected=" + fact.price());
            return false;
        }
        return true;
    }
}
