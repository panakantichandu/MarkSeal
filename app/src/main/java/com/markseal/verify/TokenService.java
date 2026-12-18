package com.markseal.verify;

import com.markseal.common.NotFoundException;
import com.markseal.common.PublishingProperties;
import com.markseal.common.UserInputException;
import com.markseal.ingest.SeriesRepository;
import com.markseal.seal.Batch;
import com.markseal.seal.BatchRepository;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Issues verification tokens. The plain tokens exist only in the response that prints them. */
@Service
public class TokenService {

    private static final int BATCH_SIZE = 500;

    /** One printed code: the student, and the link inside the QR code. */
    public record IssuedToken(String studentId, String studentName, String url) {
    }

    @FunctionalInterface
    public interface IssuedTokenSink {
        void accept(IssuedToken token) throws Exception;
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate streaming;
    private final TransactionTemplate tx;
    private final SeriesRepository seriesRepository;
    private final BatchRepository batches;
    private final SecureRandom random;
    private final PublishingProperties publishing;

    public TokenService(DataSource dataSource, JdbcClient jdbc, JdbcTemplate jdbcTemplate, TransactionTemplate tx,
                        SeriesRepository seriesRepository, BatchRepository batches, SecureRandom random,
                        PublishingProperties publishing) {
        this.jdbc = jdbc;
        this.jdbcTemplate = jdbcTemplate;
        this.streaming = new JdbcTemplate(dataSource);
        this.streaming.setFetchSize(BATCH_SIZE);
        this.tx = tx;
        this.seriesRepository = seriesRepository;
        this.batches = batches;
        this.random = random;
        this.publishing = publishing;
    }

    /** Checks that codes can be issued, before any output is written. */
    public Batch requireSealed(UUID seriesId) {
        seriesRepository.find(seriesId).orElseThrow(() -> new NotFoundException("series"));
        return batches.latestSealedForSeries(seriesId)
                .orElseThrow(() -> new UserInputException("Seal a version before issuing QR codes."));
    }

    public int activeTokenCount(UUID seriesId) {
        return jdbc.sql("SELECT count(*) FROM verification_token WHERE series_id = ? AND revoked_at IS NULL")
                .param(seriesId).query(Integer.class).single();
    }

    /**
     * Revokes every active code of the series and issues one new code per student in the latest
     * sealed version, in student order. Each code is handed to {@code sink} as it is created; if
     * the sink fails (for example the download is interrupted) everything is rolled back and the
     * old codes stay valid. Time O(n); memory one insert batch.
     */
    public int reissue(UUID seriesId, IssuedTokenSink sink) {
        return tx.execute(status -> {
            seriesRepository.lockForUpdate(seriesId).orElseThrow(() -> new NotFoundException("series"));
            Batch batch = requireSealed(seriesId);
            jdbc.sql("UPDATE verification_token SET revoked_at = now() WHERE series_id = ? AND revoked_at IS NULL")
                    .param(seriesId).update();
            List<Object[]> buffer = new ArrayList<>(BATCH_SIZE);
            int[] issued = {0};
            streaming.query("""
                    SELECT student_id, min(student_name) FROM result_record
                    WHERE batch_id = ? GROUP BY student_id ORDER BY student_id
                    """, rs -> {
                String studentId = rs.getString(1);
                String token = VerificationToken.generate(random);
                buffer.add(new Object[] {VerificationToken.hashOfGenerated(token), seriesId, studentId});
                if (buffer.size() == BATCH_SIZE) {
                    flush(buffer);
                }
                try {
                    sink.accept(new IssuedToken(studentId, rs.getString(2),
                            publishing.publicBaseUrl() + "/v#t=" + token));
                } catch (Exception e) {
                    throw new IllegalStateException("could not write the issued codes", e);
                }
                issued[0]++;
            }, batch.id());
            flush(buffer);
            return issued[0];
        });
    }

    private void flush(List<Object[]> buffer) {
        if (!buffer.isEmpty()) {
            jdbcTemplate.batchUpdate(
                    "INSERT INTO verification_token (token_hash, series_id, student_id) VALUES (?, ?, ?)", buffer);
            buffer.clear();
        }
    }
}
