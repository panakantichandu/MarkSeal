package com.markseal.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class LoginThrottleTest {

    /** 80 s into a 15-minute window: 999 999 980 000 mod 900 000 = 80 000. */
    private final AtomicLong now = new AtomicLong(999_999_980_000L);
    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now.get());
        }
    };

    @Test
    void blocksAnAddressAfterTheLimitUntilTheWindowEnds() {
        LoginThrottle throttle = new LoginThrottle(3, 15, 100, clock);
        for (int i = 0; i < 3; i++) {
            assertFalse(throttle.blocked("10.0.0.1"));
            throttle.failed("10.0.0.1");
        }
        assertTrue(throttle.blocked("10.0.0.1"));
        assertFalse(throttle.blocked("10.0.0.2"), "other addresses are unaffected");
        assertEquals(820, throttle.secondsUntilReset());

        now.addAndGet(820_000);
        assertFalse(throttle.blocked("10.0.0.1"), "a new window starts afresh");
    }

    @Test
    void successClearsTheAddressFailures() {
        LoginThrottle throttle = new LoginThrottle(3, 15, 100, clock);
        throttle.failed("10.0.0.1");
        throttle.failed("10.0.0.1");
        throttle.succeeded("10.0.0.1");
        throttle.failed("10.0.0.1");
        throttle.failed("10.0.0.1");
        assertFalse(throttle.blocked("10.0.0.1"));
    }

    @Test
    void addressesBeyondTheTrackingLimitShareOneBudget() {
        LoginThrottle throttle = new LoginThrottle(2, 15, 1, clock);
        throttle.failed("10.0.0.1");               // tracked on its own
        throttle.failed("10.0.0.2");               // map full: counted as "other addresses"
        throttle.failed("10.0.0.3");
        assertTrue(throttle.blocked("10.0.0.4"), "untracked addresses share the overflow budget");
        assertFalse(throttle.blocked("10.0.0.1"));
    }
}
