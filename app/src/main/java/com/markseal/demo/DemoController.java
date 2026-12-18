package com.markseal.demo;

import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/** The public "try to cheat" demo. Stateless: the server only hands out the fixed demo batch. */
@Controller
public class DemoController {

    private final DemoBatch demoBatch;

    public DemoController(DemoBatch demoBatch) {
        this.demoBatch = demoBatch;
    }

    @GetMapping("/demo")
    public String page() {
        return "demo";
    }

    @GetMapping("/api/demo/batch")
    @ResponseBody
    public ResponseEntity<DemoBatch.View> batch() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .body(demoBatch.view());
    }
}
