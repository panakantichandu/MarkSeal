package com.markseal;

import com.markseal.ingest.IngestService;
import com.markseal.ingest.Series;
import com.markseal.ingest.SeriesRepository;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base for tests against a real PostgreSQL. By default a Testcontainers PostgreSQL 18 is started.
 * To use an existing server instead (for example where Docker is unavailable), set
 * MARKSEAL_TEST_DB_URL, MARKSEAL_TEST_DB_USERNAME and MARKSEAL_TEST_DB_PASSWORD.
 */
@SpringBootTest
public abstract class IntegrationTest {

    public static final String ADMIN_USERNAME = "admin";
    public static final String ADMIN_PASSWORD = "correct horse battery staple";
    public static final String HEADER = "student_id,student_name,subject_code,subject_name,marks,max_marks,pass_marks\n";

    public static final String PUBLIC_BASE_URL = "https://markseal.test";

    private static final PostgreSQLContainer POSTGRES = startContainerUnlessExternal();

    /** Stands in for raw.githubusercontent.com: serves statements put here at /statements/{id}.json. */
    private static final Map<String, byte[]> PUBLISHED = new ConcurrentHashMap<>();
    private static final HttpServer GITHUB_STUB = startGithubStub();

    @Autowired
    protected SeriesRepository seriesRepository;
    @Autowired
    protected IngestService ingest;
    @Autowired
    protected JdbcTemplate jdbc;

    private static PostgreSQLContainer startContainerUnlessExternal() {
        if (System.getenv("MARKSEAL_TEST_DB_URL") != null) {
            return null;
        }
        PostgreSQLContainer container = new PostgreSQLContainer("postgres:18-alpine");
        container.start();
        return container;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        if (POSTGRES == null) {
            registry.add("spring.datasource.url", () -> System.getenv("MARKSEAL_TEST_DB_URL"));
            registry.add("spring.datasource.username", () -> System.getenv("MARKSEAL_TEST_DB_USERNAME"));
            registry.add("spring.datasource.password", () -> System.getenv("MARKSEAL_TEST_DB_PASSWORD"));
        } else {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", POSTGRES::getUsername);
            registry.add("spring.datasource.password", POSTGRES::getPassword);
        }
        registry.add("markseal.admin.username", () -> ADMIN_USERNAME);
        String hash = new BCryptPasswordEncoder(4).encode(ADMIN_PASSWORD);
        registry.add("markseal.admin.password-hash", () -> hash);
        registry.add("markseal.publishing.public-base-url", () -> PUBLIC_BASE_URL);
        registry.add("markseal.publishing.statements-base-url", IntegrationTest::statementsBaseUrl);
    }

    private static HttpServer startGithubStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/statements/", exchange -> {
                String name = exchange.getRequestURI().getPath().substring("/statements/".length());
                byte[] body = PUBLISHED.get(name);
                exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
                if (body == null) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    protected static String statementsBaseUrl() {
        return "http://localhost:" + GITHUB_STUB.getAddress().getPort() + "/statements/";
    }

    /** Simulates committing a statement to the public repository. */
    protected static void publish(UUID batchId, String statementJson) {
        PUBLISHED.put(batchId + ".json", statementJson.getBytes(StandardCharsets.UTF_8));
    }

    protected Series newSeries() {
        String code = "T-" + UUID.randomUUID().toString().substring(0, 13);
        return seriesRepository.create(code, "Test series " + code, "2026-T1");
    }

    protected static InputStream csv(String body) {
        return new ByteArrayInputStream((HEADER + body).getBytes(StandardCharsets.UTF_8));
    }

    /** n valid rows: students S00000.., 5 subjects each, deterministic marks. */
    protected static String rows(int n) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            out.append(String.format("S%05d,Student %d,SUB%d,Subject %d,%d.%s,100,40\n",
                    i / 5, i / 5, 100 + i % 5, i % 5, (i * 37) % 100, i % 2 == 0 ? "00" : "50"));
        }
        return out.toString();
    }

    /** Temporarily disables the append-only triggers to simulate someone with database access. */
    protected void tamper(String table, String sql, Object... args) {
        jdbc.execute("ALTER TABLE " + table + " DISABLE TRIGGER USER");
        try {
            jdbc.update(sql, args);
        } finally {
            jdbc.execute("ALTER TABLE " + table + " ENABLE TRIGGER USER");
        }
    }
}
