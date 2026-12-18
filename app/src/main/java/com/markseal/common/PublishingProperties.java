package com.markseal.common;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Where things are published.
 *
 * @param publicBaseUrl     the app's public address, used in QR codes, e.g. https://markseal.example.org
 * @param statementsBaseUrl folder of committed statements, ending in '/', e.g.
 *                          https://raw.githubusercontent.com/OWNER/REPO/main/statements/
 */
@Validated
@ConfigurationProperties("markseal.publishing")
public record PublishingProperties(
        @NotBlank @Pattern(regexp = "^https?://[^/]+$", message = "must be like https://host, with no trailing slash")
        String publicBaseUrl,
        @NotBlank @Pattern(regexp = "^https?://[^/]+/.*/$", message = "must be an http(s) folder URL ending in /")
        String statementsBaseUrl) {

    public String statementUrl(java.util.UUID batchId) {
        return statementsBaseUrl + batchId + ".json";
    }

    /** Scheme, host and port of the statements URL, for the Content-Security-Policy. */
    public String statementsOrigin() {
        URI uri = URI.create(statementsBaseUrl);
        return uri.getScheme() + "://" + uri.getAuthority();
    }
}
