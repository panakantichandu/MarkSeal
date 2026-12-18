package com.markseal.demo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Synthetic results: invented students, invented marks. Everything comes from a fixed random seed,
 * so every run produces exactly the same names and marks (salts are not generated here).
 */
public final class DemoData {

    public static final long SEED = 20261217L;
    public static final List<String> TERMS = List.of("2025-T1", "2025-T2", "2026-T1", "2026-T2");
    public static final int STUDENTS = 250;
    public static final String CSV_HEADER = "student_id,student_name,subject_code,subject_name,marks,max_marks,pass_marks";

    /** Mean mark differs per subject, so some subjects are measurably harder than others. */
    record Subject(String code, String name, double mean) {
    }

    static final List<Subject> SUBJECTS = List.of(
            new Subject("CS101", "Programming Fundamentals", 66),
            new Subject("MA102", "Discrete Mathematics", 52),
            new Subject("PH103", "Engineering Physics", 57),
            new Subject("EN104", "Technical Communication", 71),
            new Subject("EE105", "Digital Electronics", 60));

    private static final String[] FIRST = {
            "Aarav", "Zoë", "Mateo", "Priya", "Kwame", "Ingrid", "Wei", "Fatima", "Lucas", "Amara",
            "Hiroshi", "Sofía", "Noah", "Leila", "Dmitri", "Chloé", "Tariq", "Ananya", "Elif", "Jonas",
            "Nia", "Rafael", "Mei", "Oskar", "Yara", "Ravi", "Björn", "Ayesha", "Diego", "Ewa"};
    private static final String[] LAST = {
            "Sharma", "Okafor", "Müller", "García", "Chen", "Nakamura", "Haddad", "Novak", "Silva", "Mensah",
            "Kowalski", "Rossi", "Andersson", "Patel", "Dubois", "Yılmaz", "Ivanova", "Reyes", "Kim", "O'Brien",
            "Nguyen", "Fischer", "Abebe", "Costa", "Lindqvist", "Rahman", "Ferreira", "Hughes", "Tanaka", "Moreau"};

    /** One CSV row of results. Marks are canonical text with two decimals, e.g. "47.50". */
    public record Row(String studentId, String studentName, String subjectCode, String subjectName,
                      String marks, String maxMarks, String passMarks) {

        public String recordId(String term) {
            return studentId + ":" + term + ":" + subjectCode;
        }

        Row withMarks(String newMarks) {
            return new Row(studentId, studentName, subjectCode, subjectName, newMarks, maxMarks, passMarks);
        }

        String csvLine() {
            return String.join(",", studentId, studentName, subjectCode, subjectName, marks, maxMarks, passMarks);
        }
    }

    private DemoData() {
    }

    /** All rows of one term (0-based index into {@link #TERMS}): STUDENTS x 5 subjects. */
    public static List<Row> term(int termIndex) {
        Random names = new Random(SEED);
        Random ability = new Random(SEED + 1);
        Random noise = new Random(SEED + 100 + termIndex);
        List<Row> rows = new ArrayList<>(STUDENTS * SUBJECTS.size());
        for (int s = 1; s <= STUDENTS; s++) {
            String id = String.format(Locale.ROOT, "DS%04d", s);
            String name = FIRST[names.nextInt(FIRST.length)] + " " + LAST[names.nextInt(LAST.length)];
            double studentAbility = ability.nextGaussian() * 8; // the same student in every term
            for (Subject subject : SUBJECTS) {
                double raw = subject.mean() + 1.5 * termIndex + studentAbility + noise.nextGaussian() * 11;
                rows.add(new Row(id, name, subject.code(), subject.name(), mark(raw), "100.00", "40.00"));
            }
        }
        return rows;
    }

    /**
     * A correction of the given term: {@code count} distinct rows with changed marks, in equal
     * shares of three kinds (with the pass mark at 40 of 100):
     * a fail of 30-39.5 raised to a pass (crosses the pass mark), a move of 15 marks that stays on the
     * same side of the pass mark (large), and a pass of at least 45 lowered by 2.5 (ordinary).
     * Only the first two kinds are "unusual".
     */
    public static List<Row> correction(int termIndex, int count) {
        List<Row> rows = term(termIndex);
        Random random = new Random(SEED + 200 + termIndex);
        List<Row> out = new ArrayList<>(count);
        Set<Integer> used = new HashSet<>();
        while (out.size() < count) {
            int index = random.nextInt(rows.size());
            double old = Double.parseDouble(rows.get(index).marks());
            double next;
            switch (out.size() % 3) {
                case 0 -> next = old >= 30 && old < 40 ? 40 + (40 - old) / 2 : Double.NaN;
                case 1 -> next = old >= 55 ? old - 15 : old < 25 ? old + 15 : Double.NaN;
                default -> next = old >= 45 ? old - 2.5 : Double.NaN;
            }
            if (Double.isNaN(next) || used.contains(index)) {
                continue;
            }
            used.add(index);
            out.add(rows.get(index).withMarks(mark(next)));
        }
        return out;
    }

    public static String csv(List<Row> rows) {
        StringBuilder out = new StringBuilder(CSV_HEADER).append('\n');
        for (Row row : rows) {
            out.append(row.csvLine()).append('\n');
        }
        return out.toString();
    }

    /** Rounds to the nearest half mark and keeps it within 0-100. */
    static String mark(double raw) {
        double clamped = Math.max(0, Math.min(100, raw));
        return String.format(Locale.ROOT, "%.2f", Math.round(clamped * 2) / 2.0);
    }
}
