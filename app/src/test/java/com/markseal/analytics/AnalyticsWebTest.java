package com.markseal.analytics;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.markseal.IntegrationTest;
import com.markseal.ingest.Series;
import com.markseal.seal.SealService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@AutoConfigureMockMvc
class AnalyticsWebTest extends IntegrationTest {

    private static final RequestPostProcessor ADMIN = user(ADMIN_USERNAME).roles("ADMIN");

    @Autowired
    MockMvc mvc;
    @Autowired
    SealService sealService;

    @Test
    void analyticsIsForAdminsOnly() throws Exception {
        Series series = newSeries();
        mvc.perform(get("/admin/analytics")).andExpect(status().isFound()).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/admin/series/{id}/analytics", series.id())).andExpect(status().isFound())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void seriesPageShowsStatisticsAndUnusualChanges() throws Exception {
        Series series = newSeries();
        sealService.seal(ingest.uploadInitial(series.id(), csv("S1,Ann,X,Ex,35,100,40\nS2,Ben,X,Ex,70,100,40\n")).draftBatchId());
        sealService.seal(ingest.uploadCorrection(series.id(), csv("S1,Ann,X,Ex,41,100,40\n"), "Re-marked script S1").draftBatchId());

        String page = mvc.perform(get("/admin/series/{id}/analytics", series.id()).with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"subject-chart\"")))
                .andExpect(content().string(containsString("Re-marked script S1")))
                .andExpect(content().string(containsString("S1:2026-T1:X")))
                .andExpect(content().string(containsString("Crosses the pass mark")))
                .andReturn().getResponse().getContentAsString();

        // The Chart.js file the page refers to is really served, to anyone (it is a public library).
        Matcher script = Pattern.compile("src=\"(/webjars/chart\\.js/[^\"]+)\"").matcher(page);
        assertTrue(script.find(), "page loads Chart.js from this app");
        mvc.perform(get(script.group(1))).andExpect(status().isOk());
        mvc.perform(get("/js/analytics-page.js")).andExpect(status().isOk());

        mvc.perform(get("/admin/series/{id}/analytics", series.id()).param("after", "nonsense").with(ADMIN))
                .andExpect(status().isNotFound());
    }

    @Test
    void unsealedSeriesHasNothingToShow() throws Exception {
        Series series = newSeries();
        ingest.uploadInitial(series.id(), csv("S1,Ann,X,Ex,35,100,40\n"));
        mvc.perform(get("/admin/series/{id}/analytics", series.id()).with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Nothing is sealed in this series yet")))
                .andExpect(content().string(not(containsString("subject-chart"))));
    }

    @Test
    void trendsPageDrawsFromItsTable() throws Exception {
        String term = AnalyticsDatabaseTest.newestTerm();
        Series series = seriesRepository.create("W-" + term, "Trend", term);
        sealService.seal(ingest.uploadInitial(series.id(), csv("S1,Ann,X,Ex,35,100,40\n")).draftBatchId());
        mvc.perform(get("/admin/analytics").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-chart=\"line\"")))
                .andExpect(content().string(containsString("<td>" + term + "</td>")));
    }
}
