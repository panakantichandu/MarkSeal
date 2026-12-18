package com.markseal.ingest;

import com.markseal.common.NotFoundException;
import com.markseal.common.SpreadsheetSafeCsv;
import com.markseal.common.UserInputException;
import com.markseal.seal.Batch;
import com.markseal.seal.BatchRepository;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AdminSeriesController {

    static final String LAST_REPORT = "markseal.lastReport";
    private static final int PAGE_SIZE = 20;

    private final SeriesRepository seriesRepository;
    private final BatchRepository batches;
    private final IngestService ingest;

    public AdminSeriesController(SeriesRepository seriesRepository, BatchRepository batches, IngestService ingest) {
        this.seriesRepository = seriesRepository;
        this.batches = batches;
        this.ingest = ingest;
    }

    @GetMapping("/admin")
    public String index(@RequestParam(required = false) String after, Model model) {
        List<Series> page = seriesRepository.page(after, PAGE_SIZE + 1);
        model.addAttribute("series", page.subList(0, Math.min(PAGE_SIZE, page.size())));
        model.addAttribute("nextAfter", page.size() > PAGE_SIZE ? page.get(PAGE_SIZE - 1).code() : null);
        return "admin/index";
    }

    @PostMapping("/admin/series")
    public String create(@RequestParam String code, @RequestParam String title, @RequestParam String term,
                         RedirectAttributes redirect) {
        try {
            Series series = seriesRepository.create(code, title, term);
            return "redirect:/admin/series/" + series.id();
        } catch (UserInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/admin";
        }
    }

    @GetMapping("/admin/series/{id}")
    public String series(@PathVariable UUID id, @RequestParam(required = false) Integer before, Model model) {
        Series series = seriesRepository.find(id).orElseThrow(() -> new NotFoundException("series"));
        List<Batch> versions = batches.pageForSeries(id, before, PAGE_SIZE + 1);
        Batch latest = before == null && !versions.isEmpty() ? versions.getFirst() : batches.latestForSeries(id).orElse(null);
        model.addAttribute("series", series);
        model.addAttribute("versions", versions.subList(0, Math.min(PAGE_SIZE, versions.size())));
        model.addAttribute("nextBefore", versions.size() > PAGE_SIZE ? versions.get(PAGE_SIZE - 1).version() : null);
        model.addAttribute("canUpload", latest == null || (!latest.sealed() && latest.version() == 1));
        model.addAttribute("canCorrect", latest != null && latest.sealed());
        model.addAttribute("columns", String.join(",", CsvMarksReader.COLUMNS));
        return "admin/series";
    }

    @PostMapping("/admin/series/{id}/uploads")
    public String upload(@PathVariable UUID id, @RequestParam("file") MultipartFile file, HttpSession session,
                         Model model, RedirectAttributes redirect) throws IOException {
        if (file.isEmpty()) {
            redirect.addFlashAttribute("error", "Choose a CSV file to upload.");
            return "redirect:/admin/series/" + id;
        }
        try (InputStream in = file.getInputStream()) {
            return showReport(id, ingest.uploadInitial(id, in), session, model);
        } catch (UserInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/admin/series/" + id;
        }
    }

    @PostMapping("/admin/series/{id}/corrections")
    public String correct(@PathVariable UUID id, @RequestParam("file") MultipartFile file, @RequestParam String reason,
                          HttpSession session, Model model, RedirectAttributes redirect) throws IOException {
        if (file.isEmpty()) {
            redirect.addFlashAttribute("error", "Choose a CSV file with the corrected rows.");
            return "redirect:/admin/series/" + id;
        }
        try (InputStream in = file.getInputStream()) {
            return showReport(id, ingest.uploadCorrection(id, in, reason), session, model);
        } catch (UserInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/admin/series/" + id;
        }
    }

    @PostMapping("/admin/batches/{id}/discard")
    public String discard(@PathVariable UUID id, RedirectAttributes redirect) {
        Batch batch = batches.find(id).orElseThrow(() -> new NotFoundException("batch"));
        try {
            ingest.discardDraft(id);
            redirect.addFlashAttribute("message", "Draft version " + batch.version() + " discarded.");
        } catch (UserInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/series/" + batch.seriesId();
    }

    /** The last upload report of this session as CSV, with spreadsheet formulas neutralised. */
    @GetMapping("/admin/reports/last.csv")
    public void lastReportCsv(HttpSession session, HttpServletResponse response) throws IOException {
        if (!(session.getAttribute(LAST_REPORT) instanceof IngestReport report)) {
            throw new NotFoundException("report");
        }
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"upload-report.csv\"");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        CSVPrinter printer = SpreadsheetSafeCsv.printer(response.getWriter(), "row", "field", "problem", "fix");
        for (IngestReport.RowError error : report.errors()) {
            SpreadsheetSafeCsv.printRow(printer, error.row(), error.field(), error.problem(), error.fix());
        }
        printer.flush();
    }

    private String showReport(UUID seriesId, IngestService.Outcome outcome, HttpSession session, Model model) {
        session.setAttribute(LAST_REPORT, outcome.report());
        model.addAttribute("report", outcome.report());
        model.addAttribute("draftBatchId", outcome.draftBatchId());
        model.addAttribute("seriesId", seriesId);
        return "admin/report";
    }
}
