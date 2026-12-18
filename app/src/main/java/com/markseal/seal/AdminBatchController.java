package com.markseal.seal;

import com.markseal.common.NotFoundException;
import com.markseal.common.UserInputException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AdminBatchController {

    private static final int PAGE_SIZE = 50;

    private final BatchRepository batches;
    private final SealService sealService;
    private final StatementService statements;
    private final AuditService auditService;
    private final RecordQueries records;

    public AdminBatchController(BatchRepository batches, SealService sealService, StatementService statements,
                                AuditService auditService, RecordQueries records) {
        this.batches = batches;
        this.sealService = sealService;
        this.statements = statements;
        this.auditService = auditService;
        this.records = records;
    }

    @GetMapping("/admin/batches/{id}")
    public String batch(@PathVariable UUID id, @RequestParam(required = false) String after, Model model) {
        Batch batch = batches.find(id).orElseThrow(() -> new NotFoundException("batch"));
        List<RecordQueries.RecordRow> page = records.page(batch, after, PAGE_SIZE + 1);
        model.addAttribute("batch", batch);
        model.addAttribute("records", page.subList(0, Math.min(PAGE_SIZE, page.size())));
        model.addAttribute("nextAfter", page.size() > PAGE_SIZE ? page.get(PAGE_SIZE - 1).recordId() : null);
        model.addAttribute("audit", batch.sealed() ? auditService.latest(id).orElse(null) : null);
        return "admin/batch";
    }

    @PostMapping("/admin/batches/{id}/seal")
    public String seal(@PathVariable UUID id, RedirectAttributes redirect) {
        try {
            Batch sealed = sealService.seal(id);
            redirect.addFlashAttribute("message", "Version " + sealed.version() + " sealed with "
                    + sealed.recordCount() + " records. Download the statement and commit it to GitHub.");
        } catch (UserInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/batches/" + id;
    }

    @GetMapping("/admin/batches/{id}/statement.json")
    public ResponseEntity<byte[]> statement(@PathVariable UUID id) {
        byte[] json = statements.statementJson(id).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(id + ".json").build().toString())
                .body(json);
    }

    @GetMapping("/admin/batches/{id}/export.csv")
    public void export(@PathVariable UUID id, HttpServletResponse response) throws IOException {
        Batch batch = batches.find(id).orElseThrow(() -> new NotFoundException("batch"));
        if (!batch.sealed()) {
            throw new NotFoundException("sealed batch");
        }
        response.setContentType("text/csv;charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(batch.seriesCode() + "-v" + batch.version() + ".csv").build().toString());
        records.exportCsv(batch, response.getWriter());
    }

    @PostMapping("/admin/batches/{id}/audit")
    public String audit(@PathVariable UUID id, RedirectAttributes redirect) {
        try {
            AuditService.AuditResult result = auditService.audit(id);
            redirect.addFlashAttribute(result.clean() ? "message" : "error", result.clean()
                    ? "Audit passed: all " + result.recordsRead() + " records match the sealed root."
                    : "Audit FAILED: the records no longer match the sealed root. See the findings below.");
        } catch (UserInputException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/batches/" + id;
    }
}
