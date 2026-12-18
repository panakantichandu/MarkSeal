package com.markseal;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.markseal.ingest.Series;
import com.markseal.seal.Batch;
import com.markseal.seal.SealService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@AutoConfigureMockMvc
class AdminWebTest extends IntegrationTest {

    private static final RequestPostProcessor ADMIN = user(ADMIN_USERNAME).roles("ADMIN");

    @Autowired
    MockMvc mvc;
    @Autowired
    SealService sealService;

    @Test
    void adminPagesRequireLogin() throws Exception {
        mvc.perform(get("/admin")).andExpect(status().isFound()).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/admin/reports/last.csv")).andExpect(status().isFound());
        mvc.perform(get("/")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        // Anything not explicitly public is denied, even to the admin.
        mvc.perform(get("/something-else")).andExpect(status().isFound()).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/something-else").with(ADMIN)).andExpect(status().isForbidden());
    }

    @Test
    void loginChecksTheBcryptHash() throws Exception {
        mvc.perform(formLogin("/login").user(ADMIN_USERNAME).password(ADMIN_PASSWORD)).andExpect(authenticated());
        mvc.perform(formLogin("/login").user(ADMIN_USERNAME).password("wrong")).andExpect(unauthenticated());
    }

    @Test
    void postsWithoutCsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/admin/series").with(ADMIN).param("code", "X1").param("title", "t").param("term", "2026-T1"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/series").with(ADMIN).with(csrf()).param("code", "W-" + UUID.randomUUID().toString().substring(0, 8))
                        .param("title", "t").param("term", "2026-T1"))
                .andExpect(status().isFound()).andExpect(redirectedUrlPattern("/admin/series/*"));
    }

    @Test
    void securityHeadersAreSet() throws Exception {
        mvc.perform(get("/login"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
    }

    @Test
    void uploadShowsReportAndReportCsvIsNeutralized() throws Exception {
        Series series = newSeries();
        MockHttpSession session = new MockHttpSession();
        byte[] bad = (HEADER + "S1,=HYPERLINK(\"http://evil\"),SUB1,Prog,abc,100,40\n").getBytes(StandardCharsets.UTF_8);
        mvc.perform(multipart("/admin/series/{id}/uploads", series.id())
                        .file(new MockMultipartFile("file", "marks.csv", "text/csv", bad))
                        .session(session).with(ADMIN).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/report"))
                .andExpect(content().string(containsString("Nothing was stored")));
        mvc.perform(get("/admin/reports/last.csv").session(session).with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("2,marks,Not a number.")));
    }

    @Test
    void sealedBatchPagesStatementAndNeutralizedExport() throws Exception {
        Series series = newSeries();
        UUID draft = ingest.uploadInitial(series.id(), csv("S1,=1+2,SUB1,@risky,50,100,40\n" + rows(3))).draftBatchId();
        mvc.perform(get("/admin/batches/{id}", draft).with(ADMIN)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Seal this version")));
        mvc.perform(post("/admin/batches/{id}/seal", draft).with(ADMIN).with(csrf()))
                .andExpect(status().isFound());
        Batch sealed = sealService.seal(ingest.uploadInitial(newSeries().id(), csv(rows(2))).draftBatchId());

        mvc.perform(get("/admin/batches/{id}/statement.json", sealed.id()).with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString(sealed.id() + ".json")))
                .andExpect(content().string(containsString("\"root\" : \"" + sealed.rootHex() + "\"")));

        String csv = mvc.perform(get("/admin/batches/{id}/export.csv", draft).with(ADMIN))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(csv.contains("'=1+2"), csv);
        assertTrue(csv.contains("'@risky"), csv);
        assertTrue(!csv.toLowerCase().contains("salt"), "salts are never exported");
        assertEquals(5, csv.strip().split("\r\n").length, "header plus 4 rows");
    }

    @Test
    void auditButtonReportsResult() throws Exception {
        Batch sealed = sealService.seal(ingest.uploadInitial(newSeries().id(), csv(rows(20))).draftBatchId());
        mvc.perform(post("/admin/batches/{id}/audit", sealed.id()).with(ADMIN).with(csrf()))
                .andExpect(status().isFound());
        mvc.perform(get("/admin/batches/{id}", sealed.id()).with(ADMIN))
                .andExpect(content().string(containsString("all records match the sealed root")));
    }
}
