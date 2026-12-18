package com.markseal.common;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Limits password guessing: counts failed sign-ins per client address in a fixed window and
 * refuses further attempts from an address that reached the limit, until the window ends.
 *
 * <p>Per address, not per username: there is only one admin account, and locking the account
 * itself would let anyone lock the admin out. Held in memory, so correct for a single instance.
 * Memory is bounded: past {@code maxClients} addresses, further addresses share one budget.
 */
@Component
public class LoginThrottle {

    static final String OVERFLOW = "(other addresses)";

    private final int maxFailures;
    private final long windowMillis;
    private final int maxClients;
    private final Clock clock;
    private final Map<String, Integer> failures = new HashMap<>();
    private long window = Long.MIN_VALUE;

    public LoginThrottle(@Value("${markseal.login.max-failures}") int maxFailures,
                         @Value("${markseal.login.window-minutes}") int windowMinutes,
                         @Value("${markseal.login.max-tracked-clients}") int maxClients,
                         Clock clock) {
        this.maxFailures = maxFailures;
        this.windowMillis = windowMinutes * 60_000L;
        this.maxClients = maxClients;
        this.clock = clock;
    }

    /** True if this address may not try to sign in now. */
    public synchronized boolean blocked(String client) {
        roll();
        return failures.getOrDefault(key(client), 0) >= maxFailures;
    }

    public synchronized void failed(String client) {
        roll();
        failures.merge(key(client), 1, Integer::sum);
    }

    public synchronized void succeeded(String client) {
        roll();
        failures.remove(client);
    }

    /** Seconds until the current window ends, for the Retry-After header. */
    public synchronized long secondsUntilReset() {
        return (windowMillis - clock.millis() % windowMillis + 999) / 1000;
    }

    private String key(String client) {
        return failures.containsKey(client) || failures.size() < maxClients ? client : OVERFLOW;
    }

    private void roll() {
        long now = clock.millis() / windowMillis;
        if (now != window) {
            failures.clear();
            window = now;
        }
    }
}
