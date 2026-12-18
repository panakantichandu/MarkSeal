package com.markseal.seal;

import com.markseal.merkle.MarkRecord;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Reads sealed rows back into the exact form that is hashed. */
final class SealedRecords {

    /** Column list matching {@link #markRecord} and {@link #salt}; append to "SELECT ". */
    static final String COLUMNS = "leaf_index, record_id, student_id, student_name, term, subject_code, "
            + "subject_name, marks, max_marks, pass_marks, salt";

    private SealedRecords() {
    }

    static int leafIndex(ResultSet rs) throws SQLException {
        return rs.getInt(1);
    }

    /** numeric(6,2) always reads back with scale 2, so toPlainString() gives e.g. "87.00". */
    static MarkRecord markRecord(ResultSet rs) throws SQLException {
        return new MarkRecord(
                rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7),
                rs.getBigDecimal(8).toPlainString(),
                rs.getBigDecimal(9).toPlainString(),
                rs.getBigDecimal(10).toPlainString());
    }

    static byte[] salt(ResultSet rs) throws SQLException {
        return rs.getBytes(11);
    }
}
