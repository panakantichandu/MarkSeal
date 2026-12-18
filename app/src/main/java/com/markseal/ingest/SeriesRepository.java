package com.markseal.ingest;

import com.markseal.common.UserInputException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SeriesRepository {

    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern TERM = Pattern.compile("[A-Za-z0-9-]{1,20}");
    private static final String SELECT = "SELECT id, code, title, term, created_at FROM result_series";

    private final JdbcClient jdbc;

    public SeriesRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Series create(String code, String title, String term) {
        code = code == null ? "" : code.strip();
        title = title == null ? "" : title.strip();
        term = term == null ? "" : term.strip();
        if (!CODE.matcher(code).matches()) {
            throw new UserInputException("Code must be 1-64 letters, digits, dots, dashes or underscores.");
        }
        if (title.isEmpty() || title.length() > 200) {
            throw new UserInputException("Title must be 1-200 characters.");
        }
        if (!TERM.matcher(term).matches()) {
            throw new UserInputException("Term must be 1-20 letters, digits or dashes, for example 2026-T1.");
        }
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("INSERT INTO result_series (id, code, title, term) VALUES (?, ?, ?, ?)")
                    .params(id, code, title, term).update();
        } catch (DuplicateKeyException e) {
            throw new UserInputException("A series with code " + code + " already exists.");
        }
        return find(id).orElseThrow();
    }

    public Optional<Series> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = ?").param(id).query(SeriesRepository::map).optional();
    }

    public Optional<Series> findByCode(String code) {
        return jdbc.sql(SELECT + " WHERE code = ?").param(code).query(SeriesRepository::map).optional();
    }

    /** Serialises uploads and corrections for one series until the transaction ends. */
    public Optional<Series> lockForUpdate(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = ? FOR UPDATE").param(id).query(SeriesRepository::map).optional();
    }

    /** Series ordered by code, with keyset pagination. */
    public List<Series> page(String afterCode, int limit) {
        return jdbc.sql(SELECT + " WHERE code > ? ORDER BY code LIMIT ?")
                .param(afterCode == null ? "" : afterCode)
                .param(limit)
                .query(SeriesRepository::map).list();
    }

    private static Series map(ResultSet rs, int row) throws SQLException {
        return new Series(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5).toInstant());
    }
}
