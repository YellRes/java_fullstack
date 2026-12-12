package com.yellres.biliscout.service;

import com.yellres.biliscout.entity.Video;
import com.yellres.biliscout.eval.EvalDataset.Clip;
import com.yellres.biliscout.repository.ResearchStore;
import com.yellres.biliscout.service.ResearchData.*;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** No labels, credentials, network, cache or database enter this adapter. */
public final class EvalPipelineReplay {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static Report run(String question, List<Clip> clips, JsonNode replay) {
        var store = mock(ResearchStore.class);
        var videos = mock(VideoService.class);
        var collector = mock(VideoCollector.class);
        var results = new ArrayList<Video>();
        for (var clip : clips) {
            var video = new Video();
            video.setBvid(clip.id());
            video.setTitle(clip.title());
            results.add(video);
            var comments = new ArrayList<Comment>();
            if (clip.comments() != null) {
                for (String text : clip.comments()) comments.add(new Comment("" + (comments.size() + 1), 0, text));
            }
            int start = Objects.requireNonNullElse(clip.seconds(), 0);
            var cues = clip.text() == null ? List.<Cue>of() : List.of(new Cue(1, start, start + 3, clip.text()));
            when(collector.collect(clip.id())).thenReturn(new Material(cues, comments));
        }
        when(videos.searchAndSave(anyString(), eq(1), anyLong())).thenReturn(results);
        var ai = mock(AiGateway.class);
        when(ai.model()).thenReturn("offline-replay");
        when(ai.ask(anyLong(), anyString(), anyString(), any())).thenAnswer(call -> {
            String op = call.getArgument(1);
            return switch (op) {
                case "rewrite" -> replay.required("rewrite");
                case "ranking_evidence" -> reviews(replay, JSON.valueToTree(call.getArgument(3)));
                default -> throw new AssertionError("缺少回放 " + op);
            };
        });
        when(ai.askWithModel(anyLong(), anyString(), anyString(), any())).thenAnswer(call -> {
            JsonNode input = JSON.valueToTree(call.getArgument(3));
            return new AiGateway.Answer(extract(replay, input), "offline-replay");
        });
        var pipeline = new ResearchPipeline(store, videos, collector, ai, mock(VectorIndex.class),
                mock(PublicVenueDirectory.class), JSON, null, false, false);
        try {
            pipeline.run(1L, question, 0);
            var report = ArgumentCaptor.forClass(Report.class);
            verify(store).complete(eq(1L), report.capture(), anyList());
            return report.getValue();
        } finally {
            pipeline.shutdown();
        }
    }

    // Replay keyed by model name, since production may reorder candidate batches.
    private static JsonNode reviews(JsonNode replay, JsonNode input) {
        var output = JSON.createObjectNode();
        int i = 0;
        for (var candidate : input.required("candidates")) {
            String name = candidate.required("product").asString();
            var row = replay.path("review").path(name);
            if (!row.isObject()) throw new AssertionError("缺失核验回放 " + name);
            var review = JSON.createObjectNode();
            row.properties().forEach(entry -> review.set(entry.getKey(), entry.getValue()));
            review.put("product", name);
            output.set(Integer.toString(i++), review);
        }
        return output;
    }

    private static JsonNode extract(JsonNode replay, JsonNode input) {
        var products = JSON.createArrayNode();
        for (var passage : input.required("passages")) {
            String id = passage.required("id").asString();
            for (var name : replay.path("mentions").path(id)) {
                products.addObject().put("product", name.asString()).putArray("ids").add(id);
            }
            var name = replay.path("extract").path(id);
            if (name.isString()) {
                var product = products.addObject().put("product", name.asString());
                product.putArray("ids").add(id);
                product.putArray("feedback").addObject().put("id", id)
                        .put("quote", passage.required("text").asString()).put("stance", "positive");
            }
        }
        return JSON.createObjectNode().set("products", products);
    }
}
