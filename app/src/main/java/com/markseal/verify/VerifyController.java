package com.markseal.verify;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Public verification. The token travels in the URL fragment (never sent to the server) and then
 * in this POST body, so it does not appear in access logs, proxies or Referer headers.
 */
@Controller
public class VerifyController {

    private static final long MAX_BODY_BYTES = 1024;

    public record VerifyRequest(String token) {
    }

    private final VerificationService verification;
    private final RateLimiter rateLimiter;
    private final JsonMapper jsonMapper;

    public VerifyController(VerificationService verification, RateLimiter rateLimiter, JsonMapper jsonMapper) {
        this.verification = verification;
        this.rateLimiter = rateLimiter;
        this.jsonMapper = jsonMapper;
    }

    @GetMapping("/v")
    public String page() {
        return "verify";
    }

    @PostMapping(value = "/api/verify", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> verify(HttpServletRequest request) throws IOException {
        if (!rateLimiter.tryAcquire(request.getRemoteAddr())) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(rateLimiter.secondsUntilReset()))
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of("error", "Too many checks from this network. Please wait a minute and try again."));
        }
        // The body is read here, at most MAX_BODY_BYTES + 1 bytes, rather than by @RequestBody:
        // a chunked request has no Content-Length, and the whole body would be parsed first.
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            return error(HttpStatus.CONTENT_TOO_LARGE, "Request too large.");
        }
        byte[] bytes = request.getInputStream().readNBytes((int) MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) {
            return error(HttpStatus.CONTENT_TOO_LARGE, "Request too large.");
        }
        VerifyRequest body;
        try {
            body = jsonMapper.readValue(bytes, VerifyRequest.class);
        } catch (JacksonException e) {
            return error(HttpStatus.BAD_REQUEST, "Malformed request.");
        }
        if (body == null) {
            return error(HttpStatus.BAD_REQUEST, "Malformed request.");
        }
        return verification.lookup(body.token())
                .<ResponseEntity<?>>map(found -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(found))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND,
                        "This QR code is not valid, or it has been replaced by a newer one."));
    }

    private static ResponseEntity<?> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("error", message));
    }
}
