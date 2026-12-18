package com.markseal.ingest;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Result of reading one upload: every problem with its row, field and fix. Only the first
 * {@code maxErrors} problems are kept so memory does not depend on file size; the total is
 * always counted.
 */
public final class IngestReport implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * One problem. Row 1 is the header, so row 2 is the first data row, as in a spreadsheet.
     */
    public record RowError(long row, String field, String problem, String fix) implements Serializable {
    }

    private final int maxErrors;
    private final ArrayList<RowError> errors = new ArrayList<>();
    private long errorCount;
    private long rowsRead;
    private long rowsAccepted;
    private long trimmedCells;
    private boolean stoppedEarly;

    public IngestReport(int maxErrors) {
        this.maxErrors = maxErrors;
    }

    public void error(long row, String field, String problem, String fix) {
        errorCount++;
        if (errors.size() < maxErrors) {
            errors.add(new RowError(row, field, problem, fix));
        }
    }

    void rowRead() {
        rowsRead++;
    }

    void addAccepted(long count) {
        rowsAccepted += count;
    }

    void cellTrimmed() {
        trimmedCells++;
    }

    void markStoppedEarly() {
        stoppedEarly = true;
    }

    public boolean ok() {
        return errorCount == 0;
    }

    public List<RowError> errors() {
        return List.copyOf(errors);
    }

    public long errorCount() {
        return errorCount;
    }

    /** True if more problems were found than are listed. */
    public boolean truncated() {
        return errorCount > errors.size();
    }

    public long rowsRead() {
        return rowsRead;
    }

    /** Rows stored (initial upload) or changed (correction); zero when the upload was rejected. */
    public long rowsAccepted() {
        return ok() ? rowsAccepted : 0;
    }

    public long trimmedCells() {
        return trimmedCells;
    }

    /** True if reading stopped at a file-level problem, so later rows were not checked. */
    public boolean stoppedEarly() {
        return stoppedEarly;
    }
}
