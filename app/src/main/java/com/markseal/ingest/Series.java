package com.markseal.ingest;

import java.time.Instant;
import java.util.UUID;

/** A set of results published together, such as one programme's end-of-term results. */
public record Series(UUID id, String code, String title, String term, Instant createdAt) {
}
