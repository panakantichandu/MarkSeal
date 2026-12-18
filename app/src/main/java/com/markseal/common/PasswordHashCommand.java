package com.markseal.common;

import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * {@code java -jar markseal.jar hash-password}: prints the BCrypt hash to put in
 * ADMIN_PASSWORD_HASH. Reads the password without echo from a terminal, or the first line of
 * standard input when piped. The web application is not started.
 */
public final class PasswordHashCommand {

    public static final String NAME = "hash-password";
    static final int MIN_LENGTH = 12;
    static final int COST = 12;

    private PasswordHashCommand() {
    }

    /** Returns the process exit code. */
    public static int run(Console console, InputStream in, PrintStream out, PrintStream err) {
        char[] password;
        if (console != null) {
            password = console.readPassword("Admin password (not shown): ");
            char[] again = console.readPassword("Same password again: ");
            if (password == null || !Arrays.equals(password, again)) {
                err.println("The two entries differ. Nothing was printed.");
                return 2;
            }
            Arrays.fill(again, '\0');
        } else {
            try {
                String line = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).readLine();
                password = line == null ? new char[0] : line.toCharArray();
            } catch (IOException e) {
                err.println("Could not read the password: " + e.getMessage());
                return 2;
            }
        }
        try {
            if (password.length < MIN_LENGTH) {
                err.println("Use at least " + MIN_LENGTH + " characters. Nothing was printed.");
                return 2;
            }
            out.println(hash(password));
            return 0;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static String hash(char[] password) {
        return new BCryptPasswordEncoder(COST).encode(CharBuffer.wrap(password));
    }
}
