package com.yellres.biliscout.service;

import java.util.List;

public final class ResearchData {
    private ResearchData() {}

    public record Cue(int page, double from, double to, String text) {}
    public record Comment(String id, long likes, String text, long authorId) {
        public Comment(String id, long likes, String text) { this(id, likes, text, 0); }
    }
    public record Material(List<Cue> cues, List<Comment> comments, boolean commentPagesIncomplete, String description) {
        public Material(List<Cue> cues, List<Comment> comments) {
            this(cues, comments, false);
        }
        public Material(List<Cue> cues, List<Comment> comments, boolean commentPagesIncomplete) {
            this(cues, comments, commentPagesIncomplete, "");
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
    public record PublicVenue(String name, String area, String detail, String publishedOn, Source source) {}
    public record Claim(String text, List<Source> sources, String category) {
        public Claim(String text, List<Source> sources) { this(text, sources, null); }
    }
    public record Excluded(String title, String reason, Source source, String origin, String quote) {
        public Excluded(String title, String reason, Source source) { this(title, reason, source, null, null); }
    }
    public enum RiskKind { POSITIVE_ONLY, REPEATED_COMMENTS, SUSPECTED_PROMOTION }
    public record SourceRisk(RiskKind kind, String title, String reason, List<Source> sources, String origin, String quote) {}
    public record FeedbackEvidence(String id, boolean positive, String quote) {}
    public record ProductEvidence(String brand, String product, List<String> ids, List<FeedbackEvidence> feedback) {}
    public record ProductReason(boolean positive, String quote, Source source) {}
    // videoSources / commentSources：有反馈的独立来源数（一个视频或一条评论算一个），旧报告里为 null
    public record ProductMention(String brand, String product, List<Source> sources, Integer score, Integer rank,
                                 Integer feedbackCount, List<ProductReason> reasons,
                                 Integer videoSources, Integer commentSources, String evidenceNote) {
        public ProductMention {
            if (feedbackCount == null) feedbackCount = 0;
            if (reasons == null) reasons = List.of();
        }

        public ProductMention withRank(int rank) {
            return new ProductMention(brand, product, sources, score, rank, feedbackCount, reasons,
                    videoSources, commentSources, evidenceNote);
        }

        ProductMention withoutRanking() {
            return new ProductMention(brand, product, sources, null, null, feedbackCount, reasons,
                    videoSources, commentSources, evidenceNote);
        }

        ProductMention withEvidenceNote(String note) {
            return new ProductMention(brand, product, sources, score, rank, feedbackCount, reasons,
                    videoSources, commentSources, note);
        }

        int voices() {
            return (videoSources == null ? 0 : videoSources) + (commentSources == null ? 0 : commentSources);
        }
    }
    public record Card(boolean ad, String reason, String evidence, List<Note> notes, List<ProductEvidence> products,
                       List<ProductEvidence> mentions, String adQuote, List<SourceRisk> sourceRisks) {
        public Card(boolean ad, String reason, String evidence, List<Note> notes) {
            this(ad, reason, evidence, notes, List.of(), List.of(), null, List.of());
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
                         List<Source> relatedReviews, List<SourceRisk> sourceRisks, List<PublicVenue> publicVenues) {
        public Report {
            if (products == null) products = List.of();
            if (comparison == null) comparison = List.of();
            if (relatedReviews == null) relatedReviews = List.of();
            if (sourceRisks == null) sourceRisks = List.of();
            if (publicVenues == null) publicVenues = List.of();
        }
    }
}
