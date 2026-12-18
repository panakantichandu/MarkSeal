package com.markseal.analytics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.markseal.IntegrationTest;
import com.markseal.common.UserInputException;
import com.markseal.ingest.Series;
import com.markseal.seal.SealService;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Hand-checkable numbers. Subject X has a maximum of 100 (pass 40), subject Y a maximum of 50
 * (pass 20), so the queries must compare percentages, not raw marks.
 */
class AnalyticsDatabaseTest extends IntegrationTest {

    // Percentages: X = 80, 30, 50, 90; Y = 80, 20, 50, 40 (D1 is exactly on the pass mark).
    private static final String VERSION_1 = """
            A1,Ann,X,Ex,80,100,40
            A1,Ann,Y,Why,40,50,20
            B1,Ben,X,Ex,30,100,40
            B1,Ben,Y,Why,10,50,20
            C1,Cal,X,Ex,50,100,40
            C1,Cal,Y,Why,25,50,20
            D1,Dee,X,Ex,90,100,40
            D1,Dee,Y,Why,20,50,20
            """;

    // B1 X 30 -> 45: crosses the pass mark and moves 15 points.
    // C1 X 50 -> 52: ordinary.
    // A1 Y 40 -> 35: 80% -> 70%, exactly 10 points: unusual.
    // D1 Y 20 -> 19.5: 40% -> 39%, crosses the pass mark.
    // C1 Y: name corrected only; not a mark change.
    private static final String CORRECTION = """
            B1,Ben,X,Ex,45,100,40
            C1,Cal,X,Ex,52,100,40
            A1,Ann,Y,Why,35,50,20
            D1,Dee,Y,Why,19.5,50,20
            C1,Cal Smith,Y,Why,25,50,20
            """;

    @Autowired
    AnalyticsQueries analytics;
    @Autowired
    SealService sealService;

    /** A term code that sorts after every earlier one, so it is the newest term in the trends. */
    static String newestTerm() {
        return "ZZ" + String.format("%012x", System.currentTimeMillis()) + "-" + (int) (Math.random() * 1000);
    }

    private Series series(String term) {
        return seriesRepository.create("A-" + UUID.randomUUID().toString().substring(0, 13), "Analytics", term);
    }

    private UUID sealVersion1(Series series, String rows) {
        return sealService.seal(ingest.uploadInitial(series.id(), csv(rows)).draftBatchId()).id();
    }

    @Test
    void summaryAndSubjectsUsePercentagesOfTheMaximum() {
        UUID batch = sealVersion1(series("2026-T1"), VERSION_1);

        AnalyticsQueries.Summary summary = analytics.summary(batch);
        assertEquals(8, summary.records());
        assertEquals(4, summary.students());
        assertEquals(new BigDecimal("75.0"), summary.passRate());
        assertEquals(new BigDecimal("55.0"), summary.averagePercent());
        assertEquals(new BigDecimal("50.0"), summary.medianPercent());

        // Same pass rate, so the lower average (Y) is the harder subject and comes first.
        assertEquals(List.of(
                new AnalyticsQueries.SubjectStats("Y", "Why", 4, new BigDecimal("75.0"), new BigDecimal("47.5"), new BigDecimal("45.0")),
                new AnalyticsQueries.SubjectStats("X", "Ex", 4, new BigDecimal("75.0"), new BigDecimal("62.5"), new BigDecimal("65.0"))),
                analytics.subjects(batch));
    }

    @Test
    void unusualChangesAreFoundAndPagedByKeyset() {
        Series series = series("2026-T1");
        sealVersion1(series, VERSION_1);
        sealService.seal(ingest.uploadCorrection(series.id(), csv(CORRECTION), "Re-marked after moderation").draftBatchId());

        assertEquals(List.of(new AnalyticsQueries.VersionChanges(2, "Re-marked after moderation", 4, 3)),
                analytics.versionChanges(series.id()));

        List<AnalyticsQueries.Change> all = analytics.unusualChanges(series.id(), null, 10);
        assertEquals(List.of("A1:2026-T1:Y", "B1:2026-T1:X", "D1:2026-T1:Y"),
                all.stream().map(AnalyticsQueries.Change::recordId).toList());
        AnalyticsQueries.Change a = all.get(0);
        assertEquals(new BigDecimal("40.00"), a.before());
        assertEquals(new BigDecimal("35.00"), a.after());
        assertEquals(false, a.crossesPass());
        assertEquals(true, a.largeMove());
        assertEquals(true, all.get(1).crossesPass());
        assertEquals(true, all.get(1).largeMove());
        assertEquals(true, all.get(2).crossesPass());
        assertEquals(false, all.get(2).largeMove());

        List<AnalyticsQueries.Change> first = analytics.unusualChanges(series.id(), null, 2);
        assertEquals(all.subList(0, 2), first);
        assertEquals(all.subList(2, 3), analytics.unusualChanges(series.id(), first.get(1).cursor(), 2));
        assertEquals(List.of(), analytics.unusualChanges(series.id(), all.get(2).cursor(), 2));
        assertThrows(UserInputException.class, () -> analytics.unusualChanges(series.id(), "x:y", 2));
    }

    @Test
    void seriesWithoutCorrectionsHasNoChanges() {
        Series series = series("2026-T1");
        sealVersion1(series, VERSION_1);
        assertEquals(List.of(), analytics.versionChanges(series.id()));
        assertEquals(List.of(), analytics.unusualChanges(series.id(), null, 10));
    }

    @Test
    void termTrendsUseTheLatestSealedVersionOfEachSeries() {
        String term = newestTerm();
        Series corrected = series(term);
        sealVersion1(corrected, VERSION_1);
        sealService.seal(ingest.uploadCorrection(corrected.id(), csv(CORRECTION), "Re-marked after moderation").draftBatchId());
        sealVersion1(series(term), "E1,Eve,X,Ex,100,100,40\nF1,Fay,X,Ex,0,100,40\n");
        ingest.uploadInitial(series(term).id(), csv("G1,Gus,X,Ex,1,100,40\n")); // an unsealed draft: ignored

        List<AnalyticsQueries.TermStats> terms = analytics.terms(12);
        AnalyticsQueries.TermStats newest = terms.getLast();
        // v2 percentages 80, 70, 45, 20, 52, 50, 90, 39 and 100, 0.
        assertEquals(new AnalyticsQueries.TermStats(term, 2, 10, new BigDecimal("70.0"), new BigDecimal("54.6"),
                new BigDecimal("51.0")), newest);
        for (int i = 1; i < terms.size(); i++) {
            assertEquals(-1, Integer.signum(terms.get(i - 1).term().compareTo(terms.get(i).term())), "oldest first");
        }
        assertEquals(1, analytics.terms(1).size());
        assertEquals(term, analytics.terms(1).getFirst().term());
    }
}
