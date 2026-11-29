package com.yellres.biliscout.service;

import java.util.List;

public final class ResearchData {
    private ResearchData() {}

    public record Cue(int page, double from, double to, String text) {}
    public record Comment(String id, long likes, String text) {}
    public record Material(List<Cue> cues, List<Comment> comments, boolean commentPagesIncomplete) {
        public Material(List<Cue> cues, List<Comment> comments) {
            this(cues, comments, false);
        }
    }
    public record Passage(String id, String bvid, String title, int page, int seconds, String text) {
        // Video pages are one-based. Page zero stores a comment in the existing evidence snapshot.
        public boolean fromComment() { return page == 0; }

        public Source source(boolean demo) {
            String url = demo ? null : "https://www.bilibili.com/video/" + bvid + "/";
            if (fromComment()) return new Source(id, title, null, url, text);
            if (url != null) url += "?p=" + page + "&t=" + seconds;
            return new Source(id, title, seconds, url, null);
        }
    }
    public record Source(String id, String title, Integer seconds, String url, String commentText) {}
    public record Claim(String text, List<Source> sources, String category) {
        public Claim(String text, List<Source> sources) { this(text, sources, null); }
    }
    public record Excluded(String title, String reason, Source source) {}
    public record FeedbackEvidence(String id, boolean positive, String quote) {}
    public record ProductEvidence(String brand, String product, List<String> ids, List<FeedbackEvidence> feedback) {}
    public record ProductReason(boolean positive, String quote, Source source) {}
    // videoSources / commentSources：有反馈的独立来源数（一个视频或一条评论算一个），旧报告里为 null
    public record ProductMention(String brand, String product, List<Source> sources, Integer score, Integer rank,
                                 Integer feedbackCount, List<ProductReason> reasons,
                                 Integer videoSources, Integer commentSources) {
        public ProductMention {
            if (feedbackCount == null) feedbackCount = 0;
            if (reasons == null) reasons = List.of();
        }

        public ProductMention withRank(int rank) {
            return new ProductMention(brand, product, sources, score, rank, feedbackCount, reasons,
                    videoSources, commentSources);
        }

        ProductMention withoutRanking() {
            return new ProductMention(brand, product, sources, null, null, feedbackCount, reasons,
                    videoSources, commentSources);
        }

        int voices() {
            return (videoSources == null ? 0 : videoSources) + (commentSources == null ? 0 : commentSources);
        }
    }
    public record Card(boolean ad, String reason, String evidence, List<Note> notes, List<ProductEvidence> products) {
        public Card(boolean ad, String reason, String evidence, List<Note> notes) {
            this(ad, reason, evidence, notes, List.of());
        }
    }
    public record Note(String text, List<String> ids, String category) {
        public Note(String text, List<String> ids) { this(text, ids, null); }
    }
    public record Comparison(String name, Claim assessment) {}
    public record Report(boolean demo, String overview, List<Claim> findings, List<Excluded> excluded,
                         int candidates, int collected, int noSubtitles, int unavailable, int unreviewed,
                         int used, List<String> keywords, List<String> warnings, List<ProductMention> products,
                         Integer collectedComments, Long publishedAfter, Claim conclusion, List<Comparison> comparison,
                         List<Source> relatedReviews) {
        public Report {
            if (products == null) products = List.of();
            if (comparison == null) comparison = List.of();
            if (relatedReviews == null) relatedReviews = List.of();
        }
    }
}
