package com.markseal.verify;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.markseal.IntegrationTest;
import com.markseal.ingest.Series;
import com.markseal.seal.SealService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@AutoConfigureMockMvc
class AdminTokenWebTest extends IntegrationTest {

    private static final RequestPostProcessor ADMIN = user(ADMIN_USERNAME).roles("ADMIN");

    @Autowired
    MockMvc mvc;
    @Autowired
    SealService sealService;
    @Autowired
    TokenService tokenService;

    @Test
    void printableSheetHasOneEscapedQrCodePerStudent() throws Exception {
        Series series = newSeries();
        sealService.seal(ingest.uploadInitial(series.id(),
                csv("S1,<b>Ada</b>,SUB1,Maths,50,100,40\nS1,<b>Ada</b>,SUB2,Physics,60,100,40\n" + rows(10))).draftBatchId());

        String html = mvc.perform(post("/admin/series/{id}/tokens", series.id()).param("format", "html")
                        .with(ADMIN).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString();

        assertEquals(3, html.split("data:image/svg\\+xml;base64,", -1).length - 1, "S00000, S00001, S1");
        assertTrue(html.contains("&lt;b&gt;Ada&lt;/b&gt;"), "names are HTML-escaped");
        assertTrue(!html.contains("<b>Ada"), "no raw HTML from data");
        assertEquals(3, tokenService.activeTokenCount(series.id()));
    }

    @Test
    void csvListsLinksAndReissueReplacesOldCodes() throws Exception {
        Series series = newSeries();
        sealService.seal(ingest.uploadInitial(series.id(), csv(rows(15))).draftBatchId());

        String first = mvc.perform(post("/admin/series/{id}/tokens", series.id()).param("format", "csv")
                        .with(ADMIN).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("qr-links.csv")))
                .andReturn().getResponse().getContentAsString();
        String[] lines = first.strip().split("\r\n");
        assertEquals("student_id,student_name,verify_url", lines[0]);
        assertEquals(4, lines.length, "header + 3 students");
        assertTrue(lines[1].startsWith("S00000,Student 0," + PUBLIC_BASE_URL + "/v#t="), lines[1]);

        mvc.perform(post("/admin/series/{id}/tokens", series.id()).param("format", "csv").with(ADMIN).with(csrf()))
                .andExpect(status().isOk());
        assertEquals(3, tokenService.activeTokenCount(series.id()), "old codes revoked, new ones active");
        assertEquals(6, jdbc.queryForObject("SELECT count(*) FROM verification_token WHERE series_id = ?",
                Integer.class, series.id()));
    }

    @Test
    void codesNeedASealedVersionAndAdminRights() throws Exception {
        Series series = newSeries();
        ingest.uploadInitial(series.id(), csv(rows(3)));
        mvc.perform(post("/admin/series/{id}/tokens", series.id()).with(ADMIN).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/admin/series/{id}/qr", series.id()).with(ADMIN))
                .andExpect(content().string(containsString("Seal a version before issuing QR codes.")));
        mvc.perform(post("/admin/series/{id}/tokens", series.id()).with(csrf()))
                .andExpect(status().isFound()); // to the login page
        mvc.perform(post("/admin/series/{id}/tokens", series.id()).with(ADMIN))
                .andExpect(status().isForbidden()); // no CSRF token
    }
}
