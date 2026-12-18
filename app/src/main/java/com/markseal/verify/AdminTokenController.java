package com.markseal.verify;

import com.markseal.common.SpreadsheetSafeCsv;
import com.markseal.seal.Batch;
import com.markseal.seal.BatchRepository;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.HtmlUtils;

/**
 * Issues QR codes. Because only token hashes are stored, the codes can be shown exactly once: in
 * the response to the POST, either as a printable sheet or as CSV. Issuing again replaces them.
 */
@Controller
public class AdminTokenController {

    private final TokenService tokens;
    private final BatchRepository batches;

    public AdminTokenController(TokenService tokens, BatchRepository batches) {
        this.tokens = tokens;
        this.batches = batches;
    }

    @GetMapping("/admin/series/{id}/qr")
    public String page(@PathVariable UUID id, Model model) {
        model.addAttribute("seriesId", id);
        model.addAttribute("batch", batches.latestSealedForSeries(id).orElse(null));
        model.addAttribute("activeTokens", tokens.activeTokenCount(id));
        return "admin/qr";
    }

    /** Fails with 400 (before writing anything) if the series has no sealed version. */
    @PostMapping("/admin/series/{id}/tokens")
    public void issue(@PathVariable UUID id, @RequestParam(defaultValue = "html") String format,
                      HttpServletResponse response) throws IOException {
        Batch batch = tokens.requireSealed(id);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        if ("csv".equals(format)) {
            writeCsv(id, batch, response);
        } else {
            writeSheet(id, batch, response);
        }
    }

    private void writeCsv(UUID seriesId, Batch batch, HttpServletResponse response) throws IOException {
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(batch.seriesCode() + "-qr-links.csv").build().toString());
        CSVPrinter printer = SpreadsheetSafeCsv.printer(response.getWriter(), "student_id", "student_name", "verify_url");
        tokens.reissue(seriesId, t -> SpreadsheetSafeCsv.printRow(printer, t.studentId(), t.studentName(), t.url()));
        printer.flush();
    }

    /** Streams the sheet as it is generated, so memory does not grow with the number of students. */
    private void writeSheet(UUID seriesId, Batch batch, HttpServletResponse response) throws IOException {
        response.setContentType("text/html;charset=UTF-8");
        PrintWriter out = response.getWriter();
        String title = HtmlUtils.htmlEscape(batch.seriesTitle());
        out.print("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>QR codes · " + title
                + "</title><link rel=\"stylesheet\" href=\"/css/app.css\"></head><body class=\"qr-print\">"
                + "<main class=\"page\"><h1>QR codes: " + title + "</h1>"
                + "<p class=\"no-print\">Print this page now. These codes are shown only once; issuing again "
                + "replaces them. Each code opens the student's own result.</p><div class=\"qr-sheet\">");
        tokens.reissue(seriesId, t -> out.print("<figure class=\"qr-card\"><img alt=\"QR code\" src=\""
                + QrCodes.svgDataUri(t.url()) + "\"><figcaption><strong>" + HtmlUtils.htmlEscape(t.studentName())
                + "</strong><br>" + HtmlUtils.htmlEscape(t.studentId()) + " · " + title
                + "<br><small>Scan to check your result</small></figcaption></figure>"));
        out.print("</div></main></body></html>");
        out.flush();
    }
}
