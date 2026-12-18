package com.markseal.seal;

import com.markseal.common.PublishingProperties;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Fetches the statement committed to the public repository, to compare roots independently. */
@Component
public class PublishedStatementClient {

    private static final Logger log = LoggerFactory.getLogger(PublishedStatementClient.class);
    private static final int MAX_BYTES = 64 * 1024;

    private final PublishingProperties publishing;
    private final JsonMapper jsonMapper;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public PublishedStatementClient(PublishingProperties publishing, JsonMapper jsonMapper) {
        this.publishing = publishing;
        this.jsonMapper = jsonMapper;
    }

    /** The published root for a batch, or empty if the statement is missing, unreachable or invalid. */
    public Optional<byte[]> publishedRoot(UUID batchId) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(publishing.statementUrl(batchId)))
                    .timeout(Duration.ofSeconds(10))
                    .header("Cache-Control", "no-cache")
                    .GET().build();
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    return Optional.empty();
                }
                byte[] bytes = body.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) {
                    return Optional.empty();
                }
                JsonNode statement = jsonMapper.readTree(bytes);
                if (!Statement.FORMAT.equals(statement.path("format").asString(""))
                        || !batchId.toString().equals(statement.path("batchId").asString(""))) {
                    return Optional.empty();
                }
                String root = statement.path("root").asString("");
                return root.matches("[0-9a-f]{64}") ? Optional.of(HexFormat.of().parseHex(root)) : Optional.empty();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Could not read the published statement for batch {}: {}", batchId, e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
