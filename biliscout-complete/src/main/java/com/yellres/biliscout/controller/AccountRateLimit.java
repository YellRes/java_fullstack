package com.yellres.biliscout.controller;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

@Component
class AccountRateLimit {
    private static final int WINDOW_SECONDS = 60;
    private static final int SOURCE_LIMIT = 60;
    private static final int ACCOUNT_LIMIT = 8;
    private static final int GLOBAL_LIMIT = 240;

    private final Map<String, Integer> attempts = new HashMap<>();
    private long currentWindow = -1;
    private int total;

    synchronized void check(String peerAddress, String name) {
        long now = Instant.now().getEpochSecond();
        long window = Math.floorDiv(now, WINDOW_SECONDS);
        if (window != currentWindow) {
            attempts.clear();
            currentWindow = window;
            total = 0;
        }

        // Use the actual connection peer. Forwarded client addresses are untrusted here.
        String peer = "peer:" + peerAddress;
        String account = "name:" + name.toLowerCase(Locale.ROOT);
        int peerCount = attempts.getOrDefault(peer, 0);
        int accountCount = attempts.getOrDefault(account, 0);
        if (total >= GLOBAL_LIMIT || peerCount >= SOURCE_LIMIT || accountCount >= ACCOUNT_LIMIT) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "尝试次数过多，请稍后再试。");
        }
        attempts.put(peer, peerCount + 1);
        attempts.put(account, accountCount + 1);
        total++;
    }
}
