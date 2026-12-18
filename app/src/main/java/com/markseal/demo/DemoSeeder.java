package com.markseal.demo;

import com.markseal.ingest.IngestReport;
import com.markseal.ingest.IngestService;
import com.markseal.ingest.Series;
import com.markseal.ingest.SeriesRepository;
import com.markseal.seal.Batch;
import com.markseal.seal.BatchRepository;
import com.markseal.seal.SealService;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads the synthetic demo results through the normal upload and sealing code: four terms of
 * 250 students x 5 subjects (5,000 records), plus one sealed correction of the last term so the
 * "unusual changes" view has data. Safe to run on every start: finished steps are skipped, and an
 * interrupted run is completed.
 */
public class DemoSeeder {

    static final String CODE_PREFIX = "DEMO-BSC-CS-";
    static final int CORRECTED_ROWS = 12;
    static final String CORRECTION_REASON =
            "Synthetic demo data: " + CORRECTED_ROWS + " scripts re-marked after moderation.";

    private static final Logger log = LoggerFactory.getLogger(DemoSeeder.class);

    private final SeriesRepository seriesRepository;
    private final BatchRepository batches;
    private final IngestService ingest;
    private final SealService sealService;

    public DemoSeeder(SeriesRepository seriesRepository, BatchRepository batches, IngestService ingest,
                      SealService sealService) {
        this.seriesRepository = seriesRepository;
        this.batches = batches;
        this.ingest = ingest;
        this.sealService = sealService;
    }

    /** Returns the number of batches sealed by this call (0 when everything was already seeded). */
    public int seed() {
        int sealed = 0;
        int last = DemoData.TERMS.size() - 1;
        for (int t = 0; t <= last; t++) {
            String term = DemoData.TERMS.get(t);
            Series series = seriesRepository.findByCode(CODE_PREFIX + term)
                    .orElseGet(() -> seriesRepository.create(CODE_PREFIX + term,
                            "B.Sc. Computer Science, " + term + " (synthetic demo data)", term));
            Optional<Batch> latest = batches.latestForSeries(series.id());
            if (latest.isEmpty() || (!latest.get().sealed() && latest.get().version() == 1)) {
                UUID draft = check(ingest.uploadInitial(series.id(), csv(DemoData.term(t))));
                sealService.seal(draft);
                sealed++;
                latest = batches.latestForSeries(series.id());
            }
            if (t == last) {
                Batch current = latest.orElseThrow();
                if (current.sealed() && current.version() == 1) {
                    UUID draft = check(ingest.uploadCorrection(series.id(),
                            csv(DemoData.correction(t, CORRECTED_ROWS)), CORRECTION_REASON));
                    sealService.seal(draft);
                    sealed++;
                } else if (!current.sealed()) {
                    sealService.seal(current.id()); // a correction draft left by an interrupted run
                    sealed++;
                }
            }
        }
        log.info("Demo data: {} batches sealed ({} terms present).", sealed, DemoData.TERMS.size());
        return sealed;
    }

    private static InputStream csv(List<DemoData.Row> rows) {
        return new ByteArrayInputStream(DemoData.csv(rows).getBytes(StandardCharsets.UTF_8));
    }

    /** The generated data is valid by construction; a rejected upload is a bug, so fail loudly. */
    private static UUID check(IngestService.Outcome outcome) {
        IngestReport report = outcome.report();
        if (!report.ok() || outcome.draftBatchId() == null) {
            throw new IllegalStateException("Demo data was rejected: " + report.errors());
        }
        return outcome.draftBatchId();
    }
}
