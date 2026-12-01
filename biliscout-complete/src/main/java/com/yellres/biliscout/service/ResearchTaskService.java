package com.yellres.biliscout.service;

import com.yellres.biliscout.entity.ResearchTask;
import com.yellres.biliscout.entity.TaskStatus;
import com.yellres.biliscout.exception.TaskNotFoundException;
import com.yellres.biliscout.repository.ResearchStore;
import com.yellres.biliscout.repository.ResearchStore.TaskView;
import com.yellres.biliscout.service.ResearchData.Report;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
public class ResearchTaskService {
    private final ResearchStore store;
    private final ResearchPipeline pipeline;
    private final long dailyLimit;
    private final int defaultRecentDays;
    private final ThreadPoolExecutor queue = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(5));

    public ResearchTaskService(ResearchStore store, ResearchPipeline pipeline,
                               @Value("${scout.daily-limit}") long dailyLimit,
                               @Value("${scout.recent-days:0}") int defaultRecentDays) {
        this.store = store;
        this.pipeline = pipeline;
        this.dailyLimit = dailyLimit;
        this.defaultRecentDays = Math.max(0, defaultRecentDays);
    }

    @PostConstruct
    void recover() {
        store.recoverInterrupted();
    }

    @PreDestroy
    void shutdown() {
        queue.shutdownNow();
    }

    public TaskView getById(long account, long id) {
        return store.task(account, id).orElseThrow(() -> new TaskNotFoundException(id));
    }

    public List<TaskView> history(long account) {
        return store.history(account);
    }

    public List<TaskView> searchHistory(long account, String query) {
        return store.searchHistory(account, query);
    }

    public Report report(long account, long id) {
        getById(account, id);
        return store.report(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "报告尚未生成"));
    }

    public TaskView create(long account, String input) {
        return create(account, input, null);
    }

    public synchronized TaskView create(long account, String input, Integer recentDays) {
        String question = input.strip();
        int days = recentDays == null ? defaultRecentDays : recentDays;
        String key = ResearchPipeline.hash(account + "|" + days + "|" + question.toLowerCase(Locale.ROOT).replaceAll("\\s+", " "));
        var active = store.active(account, key);
        if (active.isPresent()) return active.get();
        if (!pipeline.ready()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "请配置 DEEPSEEK_API_KEY");
        if (!pipeline.demo()) {
            var localZone = ZoneId.of("Asia/Shanghai");
            var startOfDay = LocalDate.now(localZone).atStartOfDay(localZone).withZoneSameInstant(ZoneOffset.UTC);
            if (store.countSince(startOfDay.toLocalDateTime()) >= dailyLimit) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "今日研究次数已用完");
            }
        }
        if (queue.getQueue().remainingCapacity() == 0) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "队列已满，请等待已有任务");
        }

        ResearchTask task = new ResearchTask();
        task.setQuestion(question);
        task.setStatus(TaskStatus.QUEUED);
        task.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        TaskView saved = store.create(account, task, key, days);
        try {
            queue.execute(() -> pipeline.run(saved.id(), question, days));
        } catch (RejectedExecutionException e) {
            store.fail(saved.id(), "后台暂不可用，请重新提交");
        }
        return getById(account, saved.id());
    }
}
