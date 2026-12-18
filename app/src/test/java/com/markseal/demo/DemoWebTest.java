package com.markseal.demo;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.markseal.IntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
class DemoWebTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JsonMapper jsonMapper;
    @Autowired
    DemoBatch demoBatch;

    @Test
    void demoPageIsPublicAndUnderTheContentSecurityPolicy() throws Exception {
        mvc.perform(get("/demo"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self'")))
                .andExpect(content().string(containsString("/js/demo-page.js")));
        mvc.perform(get("/js/demo-core.js")).andExpect(status().isOk());
        mvc.perform(get("/js/demo-page.js")).andExpect(status().isOk());
    }

    @Test
    void batchIsPublicCacheableAndComplete() throws Exception {
        String body = mvc.perform(get("/api/demo/batch"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("max-age=3600")))
                .andReturn().getResponse().getContentAsString();
        JsonNode json = jsonMapper.readTree(body);
        assertEquals(60, json.get("records").size());
        assertEquals(60, json.get("recordCount").asInt());
        assertEquals(demoBatch.view().root(), json.get("root").asString());
        assertEquals("MS1-SHA256", json.get("algorithm").asString());
        assertEquals(json.get("root").asString(), json.get("levels").get(json.get("levels").size() - 1).get(0).asString());

        // Hand the real API output to the browser-code test (demo-core.test.mjs).
        Files.writeString(Path.of("target/demo-fixture.json"), body);
    }
}
