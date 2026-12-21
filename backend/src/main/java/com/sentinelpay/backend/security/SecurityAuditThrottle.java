package com.sentinelpay.backend.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounds audit writes caused by unauthenticated, attacker-controlled traffic
 * (for example invalid JWTs), so logging cannot be used as a memory/database DoS vector.
 */
@Component
public class SecurityAuditThrottle {

    private final long intervalSeconds;
    private final ConcurrentHashMap<String, Instant> lastWritten = new ConcurrentHashMap<>();

    public SecurityAuditThrottle(@Value("${app.security.audit.throttle-seconds:5}") long intervalSeconds) {
        if (intervalSeconds < 1) {
            throw new IllegalStateException("app.security.audit.throttle-seconds must be positive");
        }
        this.intervalSeconds = intervalSeconds;
    }

    public synchronized boolean allow(String key) {
        Instant now = Instant.now();
        Instant previous = lastWritten.get(key);
        if (previous != null && previous.plusSeconds(intervalSeconds).isAfter(now)) {
            return false;
        }
        lastWritten.put(key, now);
        if (lastWritten.size() > 1000) {
            lastWritten.entrySet().removeIf(entry -> entry.getValue().plusSeconds(intervalSeconds).isBefore(now));
        }
        return true;
    }
}
