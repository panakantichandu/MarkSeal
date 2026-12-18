package com.markseal.analytics;

import com.markseal.common.NotFoundException;
import com.markseal.common.UserInputException;
import com.markseal.ingest.Series;
import com.markseal.ingest.SeriesRepository;
import com.markseal.seal.Batch;
import com.markseal.seal.BatchRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class AnalyticsController {

    static final int MAX_TERMS = 12;
    static final int PAGE_SIZE = 50;

    private final AnalyticsQueries analytics;
    private final SeriesRepository seriesRepository;
    private final BatchRepository batches;

    public AnalyticsController(AnalyticsQueries analytics, SeriesRepository seriesRepository, BatchRepository batches) {
        this.analytics = analytics;
        this.seriesRepository = seriesRepository;
        this.batches = batches;
    }

    /** Trends across terms, over the latest sealed version of every series. */
    @GetMapping("/admin/analytics")
    public String trends(Model model) {
        model.addAttribute("terms", analytics.terms(MAX_TERMS));
        model.addAttribute("maxTerms", MAX_TERMS);
        return "admin/trends";
    }

    /** Statistics of the version students currently see, and unusual changes across corrections. */
    @GetMapping("/admin/series/{id}/analytics")
    public String series(@PathVariable UUID id, @RequestParam(required = false) String after, Model model) {
        Series series = seriesRepository.find(id).orElseThrow(() -> new NotFoundException("series"));
        model.addAttribute("series", series);
        model.addAttribute("unusualPoints", AnalyticsQueries.UNUSUAL_POINTS);
        Batch batch = batches.latestSealedForSeries(id).orElse(null);
        model.addAttribute("batch", batch);
        if (batch == null) {
            return "admin/analytics";
        }
        List<AnalyticsQueries.Change> page;
        try {
            page = analytics.unusualChanges(id, after, PAGE_SIZE + 1);
        } catch (UserInputException e) {
            throw new NotFoundException("page");
        }
        model.addAttribute("summary", analytics.summary(batch.id()));
        model.addAttribute("subjects", analytics.subjects(batch.id()));
        model.addAttribute("versionChanges", analytics.versionChanges(id));
        model.addAttribute("changes", page.subList(0, Math.min(PAGE_SIZE, page.size())));
        model.addAttribute("nextAfter", page.size() > PAGE_SIZE ? page.get(PAGE_SIZE - 1).cursor() : null);
        return "admin/analytics";
    }
}
