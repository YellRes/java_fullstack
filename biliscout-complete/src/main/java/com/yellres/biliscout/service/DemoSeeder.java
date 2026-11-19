package com.yellres.biliscout.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@Profile("demo")
@ConditionalOnProperty(name = "scout.demo.seed", havingValue = "true", matchIfMissing = true)
class DemoSeeder {
    private final ResearchTaskService tasks;

    DemoSeeder(ResearchTaskService tasks) {
        this.tasks = tasks;
    }

    @EventListener(ApplicationReadyEvent.class)
    void seed() {
        if (!tasks.history().isEmpty()) return;
        tasks.create("什么枕头适合侧睡？");
        tasks.create("手冲咖啡怎样控制研磨粗细？");
        tasks.create("办公室用什么键盘更安静？");
    }
}
