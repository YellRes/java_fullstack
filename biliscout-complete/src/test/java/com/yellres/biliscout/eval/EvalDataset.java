package com.yellres.biliscout.eval;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class EvalDataset {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    static final Path ROOT = Path.of("evals");

    public record Clip(String id, String title, String text, Integer seconds, List<String> comments) {}
    record Evidence(String video, String text, String voice) {}
    record Fact(Integer price, Set<String> priceEvidence, Map<String, String> feedback) {}
    record Scenario(String id, String group, String question, String replay, Integer budget,
                    Set<String> mustRank, Boolean mentionOnly) {}
    record Dataset(String fixture, Map<String, Fact> facts, Set<String> ads, List<Scenario> cases) {
        Dataset {
            ads = ads == null ? Set.of() : ads;
        }
    }
    record Sample(Dataset dataset, Scenario scenario, List<Clip> clips, Map<String, Evidence> evidence) {
        String replayName() {
            return scenario.replay() == null ? dataset.fixture() : scenario.replay();
        }
    }

    static List<Sample> load() throws IOException {
        var result = new ArrayList<Sample>();
        var ids = new HashSet<String>();
        try (var files = Files.list(ROOT.resolve("datasets"))) {
            for (var file : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                var data = JSON.readValue(file.toFile(), Dataset.class);
                var clips = List.of(JSON.readValue(asset("fixtures", data.fixture()).toFile(), Clip[].class));
                var evidence = index(clips);
                for (var scenario : data.cases()) {
                    require(ids.add(scenario.id()), "重复案例 " + scenario.id());
                    var sample = new Sample(data, scenario, clips, evidence);
                    validate(sample);
                    result.add(sample);
                }
            }
        }
        require(!result.isEmpty(), "没有评估案例");
        return result;
    }

    static Path asset(String folder, String name) {
        require(name.matches("[a-z0-9-]+"), "非法资源名 " + name);
        return ROOT.resolve(folder).resolve(name + ".json");
    }

    private static Map<String, Evidence> index(List<Clip> clips) {
        var sources = new LinkedHashMap<String, Evidence>();
        for (var clip : clips) {
            var video = clip.id();
            require(!sources.containsKey(video) && !clip.title().isBlank(), "视频 ID 重复或缺少标题 " + video);
            sources.put(video, new Evidence(video, clip.title(), null));
            if (clip.text() != null) {
                require(clip.comments() == null && !clip.text().isBlank() && clip.text().length() <= 450, video);
                sources.put(video + "-1", new Evidence(video, clip.text(), video));
            } else {
                require(clip.comments() != null && !clip.comments().isEmpty(), video);
                for (int i = 0; i < clip.comments().size(); i++) {
                    String id = video + "-c-" + (i + 1);
                    String text = clip.comments().get(i);
                    require(!text.isBlank() && text.length() <= 250, id);
                    sources.put(id, new Evidence(video, text, id));
                }
            }
        }
        return sources;
    }

    static void validate(Sample sample) {
        var c = sample.scenario();
        var data = sample.dataset();
        var evidence = sample.evidence();
        require(c.id().matches("[a-z0-9-]+") && !c.question().isBlank()
                && Set.of("real", "synthetic", "regression").contains(c.group()), c.id());
        require(c.mustRank() != null && data.facts().keySet().containsAll(c.mustRank()), c.id());
        require(!Boolean.TRUE.equals(c.mentionOnly()) || c.mustRank().isEmpty(), c.id());
        require(data.ads().stream().allMatch(id -> sample.clips().stream().anyMatch(v -> v.id().equals(id))), c.id());
        data.facts().forEach((name, fact) -> {
            var refs = new HashSet<>(fact.feedback().keySet());
            if (fact.price() != null) {
                require(fact.priceEvidence() != null && !fact.priceEvidence().isEmpty(), name);
                refs.addAll(fact.priceEvidence());
                for (String id : fact.priceEvidence()) {
                    require(evidence.containsKey(id) && evidence.get(id).text().matches(
                            "(?s).*(?<![0-9])" + fact.price() + "元.*"), c.id() + " 价格证据 " + id);
                }
            } else require(fact.priceEvidence() == null || fact.priceEvidence().isEmpty(), name);
            require(evidence.values().stream().anyMatch(e -> e.voice() != null && e.text().contains(name)), name);
            for (String id : refs) {
                var e = evidence.get(id);
                require(e != null && e.voice() != null && e.text().contains(name)
                        && !data.ads().contains(e.video()), c.id() + " 错误证据 " + id);
            }
            fact.feedback().forEach((id, quote) -> require(!quote.isBlank() && evidence.get(id).text().contains(quote),
                    c.id() + " 反馈摘录不在原文 " + id));
            if (c.mustRank().contains(name)) {
                require(c.budget() == null || fact.price() != null && fact.price() <= c.budget(), c.id());
                require(fact.feedback().keySet().stream().map(id -> evidence.get(id).voice()).distinct().count() >= 2,
                        c.id() + " 期望排名缺少独立来源 " + name);
            }
        });
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException("评估数据无效 " + message);
    }
}
