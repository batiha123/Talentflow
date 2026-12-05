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

    private final ConcurrentHashMap<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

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

        // Prevent unbounded memory growth
        if (buckets.size() > 5000) {
            buckets.entrySet().removeIf(entry -> {
                synchronized (entry.getValue()) {
                    return entry.getValue().isEmpty() || entry.getValue().peekLast() < cutoff;
                }
            });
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
