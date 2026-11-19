package com.yellres.biliscout.controller;

import com.yellres.biliscout.common.Result;
import com.yellres.biliscout.dto.CreateResearchTaskRequest;
import com.yellres.biliscout.repository.ResearchStore.TaskView;
import com.yellres.biliscout.service.FollowupService;
import com.yellres.biliscout.service.ResearchData.Report;
import com.yellres.biliscout.service.ResearchPipeline;
import com.yellres.biliscout.service.ResearchTaskService;
import jakarta.annotation.PreDestroy;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@RestController
@RequestMapping("/api")
public class ResearchTaskController {
    private final ResearchTaskService tasks;
    private final ResearchPipeline pipeline;
    private final FollowupService followup;
    private final java.util.concurrent.ScheduledThreadPoolExecutor progress =
            (java.util.concurrent.ScheduledThreadPoolExecutor) Executors.newScheduledThreadPool(1);

    public ResearchTaskController(ResearchTaskService tasks, ResearchPipeline pipeline, FollowupService followup) {
        this.tasks = tasks;
        this.pipeline = pipeline;
        this.followup = followup;
        progress.setRemoveOnCancelPolicy(true);
    }

    @GetMapping("/config")
    public Result<Map<String, Boolean>> config() {
        return new Result<>(0, "success", Map.of("demo", pipeline.demo(), "ready", pipeline.ready()));
    }

    @GetMapping("/tasks")
    public Result<List<TaskView>> history() {
        return new Result<>(0, "success", tasks.history());
    }

    @GetMapping("/tasks/{id}")
    public Result<TaskView> get(@PathVariable long id) {
        return new Result<>(0, "success", tasks.getById(id));
    }

    @PostMapping(value = "/tasks", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Result<TaskView>> create(@Valid @RequestBody CreateResearchTaskRequest request) {
        TaskView saved = tasks.create(request.question());
        return ResponseEntity.created(URI.create("/api/tasks/" + saved.id()))
                .body(new Result<>(0, "success", saved));
    }

    @GetMapping("/tasks/{id}/report")
    public Result<Report> report(@PathVariable long id) {
        return new Result<>(0, "success", tasks.report(id));
    }

    @PostMapping(value = "/tasks/{id}/followup", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter followup(@PathVariable long id, @Valid @RequestBody CreateResearchTaskRequest request) {
        return followup.answer(id, request.question().strip());
    }

    @GetMapping(value = "/tasks/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable long id) {
        TaskView initial = tasks.getById(id);
        SseEmitter emitter = new SseEmitter(120_000L);
        try {
            emitter.send(SseEmitter.event().name("task").data(initial));
        } catch (java.io.IOException e) {
            emitter.completeWithError(e);
            return emitter;
        }
        if (initial.finished()) {
            emitter.complete();
            return emitter;
        }
        var last = new AtomicReference<>(initial);
        var job = progress.scheduleWithFixedDelay(() -> {
            try {
                TaskView current = tasks.getById(id);
                if (!current.equals(last.getAndSet(current))) emitter.send(SseEmitter.event().name("task").data(current));
                if (current.finished()) emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
        }, 700, 700, TimeUnit.MILLISECONDS);
        emitter.onError(error -> job.cancel(false));
        emitter.onCompletion(() -> job.cancel(false));
        emitter.onTimeout(() -> job.cancel(false));
        return emitter;
    }

    @PreDestroy
    void shutdown() {
        progress.shutdownNow();
    }
}
