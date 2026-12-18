package com.markseal.seal;

import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/** One version of a series' results: a mutable draft, or a sealed, immutable batch. */
public record Batch(
        UUID id,
        UUID seriesId,
        String seriesCode,
        String seriesTitle,
        String term,
        int version,
        Status status,
        UUID previousBatchId,
        byte[] previousRoot,
        byte[] root,
        Integer recordCount,
        String algorithm,
        String correctionReason,
        Instant createdAt,
        Instant sealedAt) {

    public enum Status { DRAFT, SEALED }

    public boolean sealed() {
        return status == Status.SEALED;
    }

    public String rootHex() {
        return root == null ? null : HexFormat.of().formatHex(root);
    }

    public String previousRootHex() {
        return previousRoot == null ? null : HexFormat.of().formatHex(previousRoot);
    }
}
