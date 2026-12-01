package com.yellres.biliscout.service;

import com.yellres.biliscout.repository.ResearchStore;
import com.yellres.biliscout.service.ResearchData.Claim;
import com.yellres.biliscout.service.ResearchData.Passage;
import jakarta.annotation.PreDestroy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
public class FollowupService {
    private final ResearchStore store;
    private final ResearchTaskService tasks;
    private final VectorIndex vectors;
    private final AiGateway ai;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(4));

    public FollowupService(ResearchStore store, ResearchTaskService tasks, VectorIndex vectors, AiGateway ai) {
        this.store = store;
        this.tasks = tasks;
        this.vectors = vectors;
        this.ai = ai;
    }

    public SseEmitter answer(long account, long task, String question) {
        boolean demo = tasks.report(account, task).demo();
        SseEmitter emitter = new SseEmitter(120_000L);
        try {
            executor.execute(() -> stream(task, question, demo, emitter));
        } catch (RejectedExecutionException e) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "追问队列已满，请稍后重试");
        }
        return emitter;
    }

    private void stream(long task, String question, boolean demo, SseEmitter emitter) {
        try {
            send(emitter, "status", "正在检索报告来源");
            List<Passage> passages = store.passages(task);
            Map<String, Passage> available = new HashMap<>();
            passages.forEach(p -> available.put(p.id(), p));
            List<Passage> selected = List.of();
            String method = "关键词";
            if (!demo && ai.embeddingsConfigured() && !passages.isEmpty()) {
                try {
                    selected = vectors.search(task, question).stream().map(available::get)
                            .filter(java.util.Objects::nonNull).toList();
                    if (!selected.isEmpty()) method = "向量";
                } catch (Exception e) {
                    send(emitter, "status", "向量检索暂不可用，正在按关键词查找");
                }
            }
            if (selected.isEmpty()) selected = keywordSearch(question, passages);
            send(emitter, "retrieval", method);
            List<Claim> claims = new ArrayList<>();
            if (selected.isEmpty()) {
                send(emitter, "insufficient", "在纳入报告的来源里没有找到足够相关的材料。");
            } else if (demo) {
                for (Passage passage : selected.stream().limit(3).toList()) {
                    Claim claim = new Claim(passage.text(), List.of(passage.source(true)));
                    send(emitter, "claim", claim);
                    claims.add(claim);
                }
            } else {
                Map<String, Passage> sources = new HashMap<>();
                selected.forEach(p -> sources.put(p.id(), p));
                ai.stream(task, """
                        根据检索材料回答问题。最多 5 段，每段各占一行，格式为 {"text":"短答","ids":["来源ID"]}。
                        page 为 0 的材料来自网友评论，转述时注明是网友反馈。其余材料来自视频字幕。
                        逐行输出 JSON，不要数组、Markdown 或代码围栏。
                        证据不足则输出 {"insufficient":true}，不要用常识补齐。
                        """, Map.of("question", question, "passages", selected), row -> {
                    if (claims.size() >= 5) return;
                    ResearchPipeline.parseNote(row, sources.keySet()).ifPresent(note -> {
                        Claim claim = ResearchPipeline.claim(note, sources, false);
                        send(emitter, "claim", claim);
                        claims.add(claim);
                    });
                });
                if (claims.isEmpty()) send(emitter, "insufficient", "材料不足以给出可核验的回答。");
            }
            store.saveFollowup(task, question, method, demo ? "offline" : ai.model(),
                    AiGateway.FOLLOWUP_PROMPT, selected, claims);
            send(emitter, "done", "完成");
        } catch (UncheckedIOException ignored) {
            // The browser closed the connection.
        } catch (RuntimeException e) {
            try {
                send(emitter, "failure", "追问失败，请稍后重试。");
            } catch (UncheckedIOException ignored) {
                // The browser closed the connection.
            }
        } finally {
            emitter.complete();
        }
    }

    private static List<Passage> keywordSearch(String question, List<Passage> passages) {
        var terms = new java.util.HashSet<String>();
        for (String word : question.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (word.length() < 2) continue;
            if (word.codePoints().allMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)) {
                for (int i = 0; i + 1 < word.length(); i++) terms.add(word.substring(i, i + 2));
            } else {
                terms.add(word);
            }
        }
        terms.removeAll(List.of("怎么", "什么", "如何", "是否", "有没有", "有没", "没有", "视频", "请问", "有人", "提到", "哪些", "可以", "这个"));
        record Match(Passage passage, long score) {}
        return passages.stream().map(p -> {
                    String text = p.text().toLowerCase(Locale.ROOT);
                    return new Match(p, terms.stream().filter(text::contains).count());
                }).filter(m -> m.score() > 0).sorted(Comparator.comparingLong(Match::score).reversed())
                .limit(8).map(Match::passage).toList();
    }

    static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, org.springframework.http.MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
