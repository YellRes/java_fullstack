package com.yellres.biliscout.service;

import com.yellres.biliscout.entity.Video;
import com.yellres.biliscout.service.ResearchData.*;
import tools.jackson.databind.JsonNode;

import java.util.*;
import java.util.regex.Pattern;

final class SourceIntegrity {
    private static final int MIN_SENTIMENT_SAMPLE = 8;
    private static final int MAX_SENTIMENT_SAMPLE = 16;
    private static final Pattern DECORATION = Pattern.compile("[\\s\\p{P}\\p{S}]+",
            Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern TITLE_DISCLOSURE = Pattern.compile(
            "[【\\[（(](?:广告|品牌合作|商业合作|商业推广|赞助内容)[】\\]）)]");
    private static final Pattern DESCRIPTION_DISCLOSURE = Pattern.compile(
            "(?:本期|本条|本次视频|本视频)(?:内容)?\\s*(?:由"
                    + "(?:(?!谁|哪[家个款]|什么|没有|并非)[^\\p{P}\\n]){1,36}?(?:赞助(?:播出)?|冠名(?:播出)?|付费支持)"
                    + "|(?:为|是)(?:品牌)?(?:付费推广|商业推广|广告合作))(?=\\s*(?:[。！!，,；;\\n]|$))");

    private SourceIntegrity() {}

    record CommentCheck(List<Comment> sample, Set<String> repeatedIds, SourceRisk repeated) {}

    static CommentCheck comments(Video video, List<Comment> collected) {
        var groups = new LinkedHashMap<String, List<Comment>>();
        for (Comment comment : collected) {
            String text = DECORATION.matcher(comment.text().toLowerCase(Locale.ROOT)).replaceAll("");
            if (text.length() >= 10 && comment.authorId() > 0) {
                groups.computeIfAbsent(text, ignored -> new ArrayList<>()).add(comment);
            }
        }
        var repeatedIds = new HashSet<String>();
        var examples = new ArrayList<Source>();
        for (var group : groups.values()) {
            var authors = new LinkedHashMap<Long, Comment>();
            group.forEach(comment -> authors.putIfAbsent(comment.authorId(), comment));
            if (authors.size() < 3) continue;
            group.forEach(comment -> repeatedIds.add(comment.id()));
            if (examples.size() < 3) {
                authors.values().stream().limit(3 - examples.size())
                        .map(comment -> commentPassage(video, comment).source(false)).forEach(examples::add);
            }
        }
        SourceRisk repeated = repeatedIds.isEmpty() ? null : new SourceRisk(RiskKind.REPEATED_COMMENTS,
                video.getTitle(), "采集到 " + repeatedIds.size()
                + " 条跨账号重复文案，已从观点和推荐依据中剔除。", examples, null, null);

        var distinct = new ArrayList<Comment>();
        var seen = new HashSet<Long>();
        for (Comment comment : collected) {
            if (comment.authorId() <= 0 || seen.add(comment.authorId())) distinct.add(comment);
        }
        int sampleSize = Math.min(distinct.size(), MAX_SENTIMENT_SAMPLE);
        var sample = new ArrayList<Comment>(sampleSize);
        for (int i = 0; i < sampleSize; i++) sample.add(distinct.get(i * distinct.size() / sampleSize));
        return new CommentCheck(sample, repeatedIds, repeated);
    }

    static Passage commentPassage(Video video, Comment comment) {
        return new Passage(video.getBvid() + "-c-" + comment.id(), video.getBvid(),
                video.getTitle(), 0, 0, ResearchPipeline.clipped(comment.text(), 250));
    }

    static SourceRisk positiveOnly(Video video, List<Passage> sample, JsonNode positiveComments) {
        if (sample.size() < MIN_SENTIMENT_SAMPLE || !positiveComments.isArray()) return null;
        var allowed = new HashMap<String, Passage>();
        sample.forEach(passage -> allowed.put(passage.id(), passage));
        var positive = new HashSet<String>();
        for (JsonNode entry : positiveComments) {
            String id = entry.path("id").asString("");
            Passage passage = allowed.get(id);
            if (passage != null && hasQuote(passage.text(), entry.path("quote").asString("").strip())) {
                positive.add(id);
            }
        }
        if (positive.size() != sample.size()) return null;
        return new SourceRisk(RiskKind.POSITIVE_ONLY, video.getTitle(),
                "抽查的 " + sample.size() + " 条评论均为正面反馈，可能受刷评或热评排序影响，建议结合其他来源核对。",
                sample.stream().limit(2).map(passage -> passage.source(false)).toList(), null, null);
    }

    static Excluded disclosedPromotion(Video video, String description) {
        var title = TITLE_DISCLOSURE.matcher(video.getTitle());
        if (title.find()) {
            return new Excluded(video.getTitle(), "标题披露商业推广。", videoSource(video), "视频标题", title.group());
        }
        var intro = DESCRIPTION_DISCLOSURE.matcher(description);
        if (intro.find()) {
            return new Excluded(video.getTitle(), "简介披露赞助或商业推广。", videoSource(video), "视频简介", intro.group());
        }
        return null;
    }

    static SourceRisk suspectedPromotion(Video video, String title, String description, Map<String, Passage> subtitles,
                                         JsonNode promotion) {
        String id = promotion.path("sourceId").asString("");
        String quote = promotion.path("quote").asString("").strip();
        return switch (id) {
            case "title" -> promotionRisk(video, title, quote, "视频标题", videoSource(video));
            case "description" -> promotionRisk(video, description, quote, "视频简介", videoSource(video));
            default -> {
                Passage passage = subtitles.get(id);
                yield passage == null ? null : promotionRisk(video, passage.text(), quote, "字幕", passage.source(false));
            }
        };
    }

    private static SourceRisk promotionRisk(Video video, String text, String quote, String origin, Source source) {
        if (quote.length() < 4 || !hasQuote(text, quote)) return null;
        return new SourceRisk(RiskKind.SUSPECTED_PROMOTION, video.getTitle(),
                "发布者内容可能含有推广，建议核对原文及其他来源。", List.of(source), origin,
                ResearchPipeline.clipped(quote, 200));
    }

    private static boolean hasQuote(String text, String quote) {
        return quote.length() >= 2 && text.contains(quote);
    }

    private static Source videoSource(Video video) {
        return new Source(video.getBvid(), video.getTitle(), null,
                "https://www.bilibili.com/video/" + video.getBvid() + "/", null);
    }
}
