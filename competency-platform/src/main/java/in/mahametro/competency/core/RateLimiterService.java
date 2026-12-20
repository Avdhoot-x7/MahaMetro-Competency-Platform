package in.mahametro.competency.core;

import java.time.Instant;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Bounded in-memory sliding-window rate limiter protecting authentication,
 * public access requests, and cost-bearing BYOK LLM endpoints.
 */
@Service
public class RateLimiterService {

    private static final int MAX_BUCKETS = 10_000;
    private final ConcurrentHashMap<String, Deque<Instant>> buckets = new ConcurrentHashMap<>();
    private final boolean enabled;

    public RateLimiterService(@Value("${app.rate-limit.enabled:true}") boolean enabled) {
        this.enabled = enabled;
    }

    public boolean allow(String bucketKey, int maxRequests, long windowSeconds) {
        if (!enabled || bucketKey == null || bucketKey.isBlank()) {
            return true;
        }
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(Math.max(1L, windowSeconds));
        if (buckets.size() > MAX_BUCKETS) {
            buckets.entrySet().removeIf(entry -> {
                Deque<Instant> q = entry.getValue();
                synchronized (q) {
                    while (!q.isEmpty() && q.peekFirst().isBefore(cutoff)) {
                        q.pollFirst();
                    }
                    return q.isEmpty();
                }
            });
            if (buckets.size() > MAX_BUCKETS) {
                buckets.clear();
            }
        }

        Deque<Instant> deque = buckets.computeIfAbsent(bucketKey, k -> new ConcurrentLinkedDeque<>());
        synchronized (deque) {
            while (!deque.isEmpty() && deque.peekFirst().isBefore(cutoff)) {
                deque.pollFirst();
            }
            if (deque.size() >= maxRequests) {
                return false;
            }
            deque.addLast(now);
            return true;
        }
    }
}
