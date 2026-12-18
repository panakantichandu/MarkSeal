package com.markseal.common;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.markseal.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/**
 * PostgreSQL puts the offending values in an error's detail ("Key (record_id)=(S00001:...)"), and
 * the driver copies that detail into exception messages, which end up in logs. The datasource is
 * configured with logServerErrorDetail=false so student data never reaches a log this way.
 */
class ErrorDetailTest extends IntegrationTest {

    @Test
    void databaseErrorMessagesDoNotCarryRowValues() {
        String marker = "PRIVATE-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("INSERT INTO result_series (id, code, title, term) VALUES (?, ?, 't', 'T1')", UUID.randomUUID(), marker);
        DataAccessException duplicate = assertThrows(DataAccessException.class, () -> jdbc.update(
                "INSERT INTO result_series (id, code, title, term) VALUES (?, ?, 't', 'T1')", UUID.randomUUID(), marker));
        for (Throwable t = duplicate; t != null; t = t.getCause()) {
            assertFalse(String.valueOf(t.getMessage()).contains(marker), t.getClass() + ": " + t.getMessage());
        }
    }
}
