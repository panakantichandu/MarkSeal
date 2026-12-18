package com.markseal.verify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    /** A clock the test can move. */
    private static final class TestClock extends Clock {
        long millis = 1_000_000_040_000L; // 20 s into a minute (1_000_000_020 s is a whole minute)

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }
    }

    @Test
    void limitsEachClientPerMinuteAndResetsNextMinute() {
        TestClock clock = new TestClock();
        RateLimiter limiter = new RateLimiter(3, 100, clock);
        for (int i = 0; i < 3; i++) {
            assertTrue(limiter.tryAcquire("a"));
        }
        assertFalse(limiter.tryAcquire("a"));
        assertTrue(limiter.tryAcquire("b"), "other clients are unaffected");
        assertEquals(40, limiter.secondsUntilReset());

        clock.millis += 40_000;
        assertTrue(limiter.tryAcquire("a"), "new minute");
    }

    @Test
    void memoryIsBoundedByMaxClients() {
        RateLimiter limiter = new RateLimiter(10, 2, new TestClock());
        assertTrue(limiter.tryAcquire("a"));
        assertTrue(limiter.tryAcquire("b"));
        assertFalse(limiter.tryAcquire("c"), "table full: new clients wait for the next minute");
        assertTrue(limiter.tryAcquire("a"), "known clients continue");
    }
}
