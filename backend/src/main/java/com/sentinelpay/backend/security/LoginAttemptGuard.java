package com.sentinelpay.backend.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small in-process guard against online password guessing. Keys include the normalized
 * email and the client address so an attacker cannot lock out an unrelated account.
 * This is intentionally dependency-free; a multi-instance deployment should replace the
 * map with shared storage.
 */
@Component
public class LoginAttemptGuard {

    private final int maxAttempts;
    private final long windowSeconds;
    private final long lockoutSeconds;
    private final ConcurrentHashMap<String, Attempt> attempts = new ConcurrentHashMap<>();

    public LoginAttemptGuard(
            @Value("${app.security.login.max-attempts:5}") int maxAttempts,
            @Value("${app.security.login.window-seconds:900}") long windowSeconds,
            @Value("${app.security.login.lockout-seconds:300}") long lockoutSeconds
    ) {
        if (maxAttempts < 1) {
            throw new IllegalStateException("app.security.login.max-attempts must be positive");
        }
        if (windowSeconds < 1 || lockoutSeconds < 1) {
            throw new IllegalStateException("login window and lockout durations must be positive");
        }
        this.maxAttempts = maxAttempts;
        this.windowSeconds = windowSeconds;
        this.lockoutSeconds = lockoutSeconds;
    }

    public synchronized boolean isBlocked(String key) {
        Attempt attempt = active(key);
        return attempt != null && attempt.lockedUntil != null && attempt.lockedUntil.isAfter(Instant.now());
    }

    public synchronized void recordFailure(String key) {
        Instant now = Instant.now();
        Attempt attempt = active(key);
        if (attempt == null) {
            attempt = new Attempt(now);
            attempts.put(key, attempt);
        }
        attempt.failures++;
        attempt.lastSeen = now;
        if (attempt.failures >= maxAttempts) {
            attempt.lockedUntil = now.plusSeconds(lockoutSeconds);
            attempt.failures = 0;
        }
        prune(now);
    }

    public synchronized void recordSuccess(String key) {
        attempts.remove(key);
    }

    private Attempt active(String key) {
        Attempt attempt = attempts.get(key);
        if (attempt == null) {
            return null;
        }
        Instant now = Instant.now();
        if ((attempt.lockedUntil != null && !attempt.lockedUntil.isAfter(now))
                || attempt.lastSeen.plusSeconds(windowSeconds).isBefore(now)) {
            attempts.remove(key);
            return null;
        }
        return attempt;
    }

    private void prune(Instant now) {
        if (attempts.size() < 1000) {
            return;
        }
        attempts.entrySet().removeIf(entry -> {
            Attempt attempt = entry.getValue();
            return attempt.lastSeen.plusSeconds(Math.max(windowSeconds, lockoutSeconds)).isBefore(now);
        });
    }

    private static final class Attempt {
        private int failures;
        private Instant lastSeen;
        private Instant lockedUntil;

        private Attempt(Instant lastSeen) {
            this.lastSeen = lastSeen;
        }
    }
}
