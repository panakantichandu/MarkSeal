package com.markseal.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.markseal.IntegrationTest;
import com.markseal.analytics.AnalyticsQueries;
import com.markseal.ingest.Series;
import com.markseal.seal.Batch;
import com.markseal.seal.BatchRepository;
import com.markseal.seal.SealService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

class DemoSeederTest extends IntegrationTest {

    @Autowired
    BatchRepository batches;
    @Autowired
    SealService sealService;
    @Autowired
    AnalyticsQueries analytics;
    @Autowired
    ApplicationContext context;

    @Test
    void seedsFiveThousandRecordsAndACorrectionOnceOnly() {
        DemoSeeder seeder = new DemoSeeder(seriesRepository, batches, ingest, sealService);
        seeder.seed(); // seals 5 batches on an empty database, fewer if an earlier run already seeded
        assertEquals(0, seeder.seed(), "a second run changes nothing");

        long firstVersions = 0;
        for (String term : DemoData.TERMS) {
            Series series = seriesRepository.findByCode(DemoSeeder.CODE_PREFIX + term).orElseThrow();
            assertEquals(term, series.term());
            Batch latest = batches.latestForSeries(series.id()).orElseThrow();
            assertTrue(latest.sealed());
            Batch first = batches.pageForSeries(series.id(), 2, 1).getFirst();
            assertEquals(1, first.version());
            firstVersions += first.recordCount();
        }
        assertEquals(5000, firstVersions);

        Series last = seriesRepository.findByCode(DemoSeeder.CODE_PREFIX + DemoData.TERMS.getLast()).orElseThrow();
        Batch correction = batches.latestForSeries(last.id()).orElseThrow();
        assertEquals(2, correction.version());
        assertEquals(DemoSeeder.CORRECTION_REASON, correction.correctionReason());
        List<AnalyticsQueries.VersionChanges> changes = analytics.versionChanges(last.id());
        assertEquals(List.of(new AnalyticsQueries.VersionChanges(2, DemoSeeder.CORRECTION_REASON, 12, 8)), changes);
    }

    @Test
    void notSeededUnlessSwitchedOn() {
        assertTrue(context.getBeansOfType(DemoSeeder.class).isEmpty());
    }
}
