package com.markseal.verify;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.markseal.IntegrationTest;
import com.markseal.ingest.Series;
import com.markseal.merkle.MarkRecord;
import com.markseal.merkle.MerkleProof;
import com.markseal.merkle.Sha256Hasher;
import com.markseal.seal.Batch;
import com.markseal.seal.SealService;
import com.markseal.seal.StatementService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
class VerifyApiTest extends IntegrationTest {

    private static final HexFormat HEX = HexFormat.of();
    private static final AtomicInteger NEXT_IP = new AtomicInteger(1);
    private static final String NOT_FOUND = "This QR code is not valid, or it has been replaced by a newer one.";

    @Autowired
    MockMvc mvc;
    @Autowired
    SealService sealService;
    @Autowired
    TokenService tokenService;
    @Autowired
    StatementService statements;
    @Autowired
    JsonMapper json;

    /** Each test calls from its own address, so the rate limit of one test does not affect another. */
    private final String clientIp = "10.0.0." + NEXT_IP.getAndIncrement();

    private record Issued(Series series, Batch batch, List<TokenService.IssuedToken> tokens) {
        String tokenOf(String studentId) {
            String url = tokens.stream().filter(t -> t.studentId().equals(studentId)).findFirst().orElseThrow().url();
            return url.substring(url.indexOf("#t=") + 3);
        }
    }

    private Issued sealedWithTokens(int rows) {
        Series series = newSeries();
        Batch batch = sealService.seal(ingest.uploadInitial(series.id(), csv(rows(rows))).draftBatchId());
        List<TokenService.IssuedToken> tokens = new ArrayList<>();
        tokenService.reissue(series.id(), tokens::add);
        return new Issued(series, batch, tokens);
    }

    private ResultActions verify(String token) throws Exception {
        return mvc.perform(post("/api/verify")
                .with(request -> {
                    request.setRemoteAddr(clientIp);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(new VerifyController.VerifyRequest(token))));
    }

    @Test
    void returnsOnlyThatStudentsRecordsWithProofsThatReachTheSealedRoot() throws Exception {
        Issued issued = sealedWithTokens(103); // 21 students, 5 subjects each (the last has 3)
        assertEquals(21, issued.tokens().size());
        assertTrue(issued.tokens().getFirst().url().startsWith(PUBLIC_BASE_URL + "/v#t="));

        String body = verify(issued.tokenOf("S00004"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.batchId").value(issued.batch().id().toString()))
                .andExpect(jsonPath("$.root").value(issued.batch().rootHex()))
                .andExpect(jsonPath("$.recordCount").value(103))
                .andExpect(jsonPath("$.statementUrl").value(statementsBaseUrl() + issued.batch().id() + ".json"))
                .andReturn().getResponse().getContentAsString();

        JsonNode api = json.readTree(body);
        assertEquals(5, api.get("records").size());
        Sha256Hasher hasher = new Sha256Hasher();
        for (JsonNode r : api.get("records")) {
            assertEquals("S00004", r.get("studentId").asString(), "only the token owner's records");
            MarkRecord record = new MarkRecord(r.get("recordId").asString(), r.get("studentId").asString(),
                    r.get("studentName").asString(), r.get("term").asString(), r.get("subjectCode").asString(),
                    r.get("subjectName").asString(), r.get("marks").asString(), r.get("maxMarks").asString(),
                    r.get("passMarks").asString());
            List<byte[]> siblings = new ArrayList<>();
            r.get("siblings").forEach(s -> siblings.add(HEX.parseHex(s.asString())));
            MerkleProof proof = new MerkleProof(r.get("leafIndex").asInt(), 103, siblings);
            byte[] leaf = hasher.leaf(HEX.parseHex(r.get("salt").asString()), record);
            assertTrue(proof.verify(hasher, leaf, issued.batch().root()), r.get("recordId").asString());
        }

        // Hand the real API output and statement to the browser-code test (verify-core.test.mjs).
        String statement = statements.statementJson(issued.batch().id());
        Files.writeString(Path.of("target/verify-fixture.json"),
                "{\"api\": " + body + ", \"statement\": " + statement + "}\n");
    }

    @Test
    void unknownMalformedAndReplacedTokensGetTheSameAnswer() throws Exception {
        Issued issued = sealedWithTokens(10);
        String old = issued.tokenOf("S00001");
        List<String> bad = List.of("", "short", "A".repeat(22), "not base64 !!!!!!!!!!!", "AAAAAAAAAAAAAAAAAAAAAB",
                old + "x");
        for (String token : bad) {
            verify(token).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value(NOT_FOUND));
        }
        verify(old).andExpect(status().isOk());

        List<TokenService.IssuedToken> fresh = new ArrayList<>();
        tokenService.reissue(issued.series().id(), fresh::add);
        verify(old).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value(NOT_FOUND));
        assertEquals(2, tokenService.activeTokenCount(issued.series().id()));
    }

    @Test
    void onlyTheHashOfEachTokenIsStored() {
        Issued issued = sealedWithTokens(5);
        String token = issued.tokenOf("S00000");
        byte[] expected = VerificationToken.sha256(java.util.Base64.getUrlDecoder().decode(token));
        List<byte[]> stored = jdbc.queryForList("SELECT token_hash FROM verification_token WHERE series_id = ?",
                byte[].class, issued.series().id());
        assertEquals(1, stored.size());
        assertArrayEquals(expected, stored.getFirst());
    }

    @Test
    void sameCodeShowsTheCorrectedVersionAfterACorrection() throws Exception {
        Issued issued = sealedWithTokens(10);
        String token = issued.tokenOf("S00001");
        var correction = ingest.uploadCorrection(issued.series().id(),
                csv("S00001,Student 1,SUB100,Subject 0,99.00,100,40\n"), "Re-marked after appeal APL-9");
        Batch v2 = sealService.seal(correction.draftBatchId());

        verify(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.batchId").value(v2.id().toString()))
                .andExpect(jsonPath("$.previousRoot").value(issued.batch().rootHex()))
                .andExpect(jsonPath("$.correctionReason").value("Re-marked after appeal APL-9"))
                .andExpect(jsonPath("$.records[0].recordId").value("S00001:2026-T1:SUB100"))
                .andExpect(jsonPath("$.records[0].marks").value("99.00"));
    }

    @Test
    void verificationIsRateLimitedPerClient() throws Exception {
        Issued issued = sealedWithTokens(5);
        String token = issued.tokenOf("S00000");
        for (int i = 0; i < 20; i++) {
            verify(token).andExpect(status().isOk());
        }
        verify(token).andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        verify("unknown-also-limited!!").andExpect(status().isTooManyRequests());
    }

    @Test
    void oversizedBodyIsRefused() throws Exception {
        mvc.perform(post("/api/verify").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\": \"" + "a".repeat(2000) + "\"}"))
                .andExpect(status().isContentTooLarge());
    }

    @Test
    void pageAndScriptsArePublicAndCspAllowsOnlyTheStatementHost() throws Exception {
        mvc.perform(get("/v"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy",
                        containsString("connect-src 'self' " + statementsBaseUrl().replace("/statements/", "") + ";")))
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self';")));
        mvc.perform(get("/js/markseal-merkle.js")).andExpect(status().isOk());
        mvc.perform(get("/js/verify-core.js")).andExpect(status().isOk());
        mvc.perform(get("/js/verify-page.js")).andExpect(status().isOk());
    }

    @Test
    void studentRemovedInLaterVersionIsNotFound() throws Exception {
        // A token for a student who is not in the latest sealed version shows nothing.
        Issued issued = sealedWithTokens(5);
        String token = VerificationToken.generate(new java.security.SecureRandom());
        jdbc.update("INSERT INTO verification_token (token_hash, series_id, student_id) VALUES (?, ?, 'S99999')",
                VerificationToken.hashOfGenerated(token), issued.series().id());
        verify(token).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value(NOT_FOUND));
    }
}
