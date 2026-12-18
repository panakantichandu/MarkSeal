package com.markseal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.markseal.ingest.Series;
import com.markseal.seal.BatchRepository;
import java.io.ByteArrayOutputStream;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Runs against the real embedded server, where the 5 MB multipart limit is enforced. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UploadLimitTest extends IntegrationTest {

    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @LocalServerPort
    int port;
    @Autowired
    BatchRepository batches;

    @Test
    void uploadThroughTheRealServerWorksUnderTheLimitAndIsRefusedOverIt() throws Exception {
        HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        login(client);

        Series small = newSeries();
        HttpResponse<String> ok = upload(client, small, (HEADER + rows(10)).getBytes(StandardCharsets.UTF_8));
        assertEquals(200, ok.statusCode());
        assertTrue(ok.body().contains("No problems found"), ok.body());
        assertTrue(batches.latestForSeries(small.id()).isPresent());

        Series big = newSeries();
        byte[] sixMegabytes = (HEADER + rows(110_000)).getBytes(StandardCharsets.UTF_8);
        assertTrue(sixMegabytes.length > 5 * 1024 * 1024);
        HttpResponse<String> tooLarge = upload(client, big, sixMegabytes);
        assertEquals(413, tooLarge.statusCode());
        assertTrue(tooLarge.body().contains("The limit is 5 MB"), tooLarge.body());
        assertTrue(batches.latestForSeries(big.id()).isEmpty(), "nothing stored for the oversized upload");
    }

    private void login(HttpClient client) throws Exception {
        String token = csrfToken(client, "/login");
        String form = "username=" + enc(ADMIN_USERNAME) + "&password=" + enc(ADMIN_PASSWORD) + "&_csrf=" + enc(token);
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(uri("/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(302, response.statusCode());
        assertTrue(response.headers().firstValue("Location").orElse("").endsWith("/admin"));
    }

    private HttpResponse<String> upload(HttpClient client, Series series, byte[] file) throws Exception {
        String token = csrfToken(client, "/admin/series/" + series.id());
        String boundary = "----markseal-test-boundary";
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"_csrf\"\r\n\r\n" + token + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"marks.csv\"\r\n"
                + "Content-Type: text/csv\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(file);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return client.send(HttpRequest.newBuilder(uri("/admin/series/" + series.id() + "/uploads"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("Accept", "text/html") // as a browser sends
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
    }

    private String csrfToken(HttpClient client, String path) throws Exception {
        String html = client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString()).body();
        Matcher m = CSRF.matcher(html);
        assertTrue(m.find(), "no CSRF token on " + path);
        return m.group(1);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
