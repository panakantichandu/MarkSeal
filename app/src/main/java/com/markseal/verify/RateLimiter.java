package com.markseal.verify;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Fixed one-minute window per client address, held in memory. This is correct only while the
 * app runs as a single instance. Memory is bounded: at most {@code maxClients} addresses are
 * tracked per window; once full, new addresses are refused until the window ends.
 */
@Component
public class RateLimiter {

    private final int perMinute;
    private final int maxClients;
    private final Clock clock;
    private final Map<String, Integer> counts = new HashMap<>();
    private long window = Long.MIN_VALUE;

    public RateLimiter(@Value("${markseal.verify.requests-per-minute}") int perMinute,
                       @Value("${markseal.verify.max-tracked-clients}") int maxClients,
                       Clock clock) {
        this.perMinute = perMinute;
        this.maxClients = maxClients;
        this.clock = clock;
    }

    /** True if this client may make another request in the current minute. */
    public synchronized boolean tryAcquire(String client) {
        long now = clock.millis() / 60_000;
        if (now != window) {
            counts.clear();
            window = now;
        }
        Integer used = counts.get(client);
        if (used == null) {
            if (counts.size() >= maxClients) {
                return false;
            }
            counts.put(client, 1);
            return true;
        }
        if (used >= perMinute) {
            return false;
        }
        counts.put(client, used + 1);
        return true;
    }

    /** Seconds until the current window ends, for the Retry-After header. */
    public long secondsUntilReset() {
        return 60 - (clock.millis() / 1000) % 60;
    }
}
