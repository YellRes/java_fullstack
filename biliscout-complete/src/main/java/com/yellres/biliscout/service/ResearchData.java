package com.yellres.biliscout.service;

import java.util.List;

public final class ResearchData {
    private ResearchData() {}

    public record Cue(int page, double from, double to, String text) {}
    public record Comment(String id, long likes, String text) {}
    public record Material(List<Cue> cues, List<Comment> comments) {}
    public record Passage(String id, String bvid, String title, int page, int seconds, String text) {
        public Source source(boolean demo) {
            String url = demo ? null : "https://www.bilibili.com/video/" + bvid + "/?p=" + page + "&t=" + seconds;
            return new Source(id, title, seconds, url);
        }
    }
    public record Source(String id, String title, int seconds, String url) {}
    public record Claim(String text, List<Source> sources, String category) {
        public Claim(String text, List<Source> sources) { this(text, sources, null); }
    }
    public record Excluded(String title, String reason, Source source) {}
    public record Card(boolean ad, String reason, String evidence, List<Note> notes) {}
    public record Note(String text, List<String> ids, String category) {
        public Note(String text, List<String> ids) { this(text, ids, null); }
    }
    public record Report(boolean demo, String overview, List<Claim> findings, List<Excluded> excluded,
                         int candidates, int collected, int noSubtitles, int unavailable, int unreviewed,
                         int used, List<String> keywords, List<String> warnings) {}
}
