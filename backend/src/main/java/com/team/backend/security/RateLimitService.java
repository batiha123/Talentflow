package com.team.backend.security;

import com.team.backend.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RateLimitService {

    public static final int MAX_LOGIN_FAILURES = 5;
    private static final long LOCKOUT_DURATION_MS = 5 * 60 * 1000L; // 5 minutes

    private final ConcurrentHashMap<String, Deque<Long>> buckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LoginFailureState> loginFailures = new ConcurrentHashMap<>();

    private static final class LoginFailureState {
        int attempts = 0;
        long lockedUntilMs = 0L;
    }

    public void checkRateLimit(String bucketPrefix, HttpServletRequest request, int maxRequests, long windowSeconds) {
        String ip = extractClientIp(request);
        String key = bucketPrefix + ":" + ip;
        long now = System.currentTimeMillis();
        long cutoff = now - (windowSeconds * 1000L);

        Deque<Long> timestamps = buckets.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst() < cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequests) {
                throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Trop de requêtes effectuées. Veuillez patienter quelques minutes avant de réessayer."
                );
            }
            timestamps.addLast(now);
        }

        if (buckets.size() > 5000) {
            buckets.entrySet().removeIf(entry -> {
                synchronized (entry.getValue()) {
                    return entry.getValue().isEmpty() || entry.getValue().peekLast() < cutoff;
                }
            });
        }
    }

    public void assertLoginNotLocked(HttpServletRequest request, String normalizedEmail) {
        long now = System.currentTimeMillis();
        String ipKey = "ip:" + extractClientIp(request);
        String emailKey = normalizedEmail != null ? "email:" + normalizedEmail : null;

        checkLockKey(ipKey, now);
        if (emailKey != null) {
            checkLockKey(emailKey, now);
        }
    }

    public int recordFailedLogin(HttpServletRequest request, String normalizedEmail) {
        long now = System.currentTimeMillis();
        int ipAttempts = incrementFailure("ip:" + extractClientIp(request), now);
        int emailAttempts = normalizedEmail != null ? incrementFailure("email:" + normalizedEmail, now) : 0;
        return Math.max(ipAttempts, emailAttempts);
    }

    public void clearFailedLogins(HttpServletRequest request, String normalizedEmail) {
        loginFailures.remove("ip:" + extractClientIp(request));
        if (normalizedEmail != null) {
            loginFailures.remove("email:" + normalizedEmail);
        }
    }

    private void checkLockKey(String key, long now) {
        LoginFailureState state = loginFailures.get(key);
        if (state == null) return;
        synchronized (state) {
            if (state.lockedUntilMs > now) {
                long remainingSec = Math.max(1, (state.lockedUntilMs - now + 999) / 1000);
                long mins = remainingSec / 60;
                long secs = remainingSec % 60;
                String waitStr = mins > 0 ? (mins + " min " + secs + " s") : (secs + " s");
                throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Trop de tentatives de connexion échouées (" + MAX_LOGIN_FAILURES + "/" + MAX_LOGIN_FAILURES
                        + "). Connexion temporairement bloquée pendant " + waitStr + "."
                );
            } else if (state.lockedUntilMs > 0) {
                state.attempts = 0;
                state.lockedUntilMs = 0L;
            }
        }
    }

    private int incrementFailure(String key, long now) {
        LoginFailureState state = loginFailures.computeIfAbsent(key, k -> new LoginFailureState());
        synchronized (state) {
            if (state.lockedUntilMs > 0 && state.lockedUntilMs <= now) {
                state.attempts = 0;
                state.lockedUntilMs = 0L;
            }
            state.attempts++;
            if (state.attempts >= MAX_LOGIN_FAILURES) {
                state.lockedUntilMs = now + LOCKOUT_DURATION_MS;
            }
            return state.attempts;
        }
    }

    private String extractClientIp(HttpServletRequest request) {
        if (request == null) return "unknown";
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String remote = request.getRemoteAddr();
        return remote != null ? remote : "unknown";
    }
}
