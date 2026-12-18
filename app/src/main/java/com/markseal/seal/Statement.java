package com.markseal.seal;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * The public seal statement committed to GitHub. Field order is fixed. Hashes are lowercase hex;
 * {@code previousRoot} is null for version 1; {@code sealedAt} is ISO-8601 UTC.
 */
@JsonPropertyOrder({"format", "batchId", "seriesCode", "version", "recordCount", "algorithm", "root",
        "previousRoot", "sealedAt"})
public record Statement(
        String format,
        UUID batchId,
        String seriesCode,
        int version,
        int recordCount,
        String algorithm,
        String root,
        String previousRoot,
        String sealedAt) {

    public static final String FORMAT = "markseal-statement/1";

    static Statement of(Batch batch) {
        if (!batch.sealed()) {
            throw new IllegalArgumentException("only a sealed batch has a statement");
        }
        return new Statement(FORMAT, batch.id(), batch.seriesCode(), batch.version(), batch.recordCount(),
                batch.algorithm(), batch.rootHex(), batch.previousRootHex(),
                DateTimeFormatter.ISO_INSTANT.format(batch.sealedAt()));
    }
}
