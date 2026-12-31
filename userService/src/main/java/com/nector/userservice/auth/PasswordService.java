package com.nector.userservice.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

/**
 * Hashes and checks passwords. Passwords are stored as BCrypt. Rows written before hashing existed still hold the
 * plain value; they are accepted once and rewritten as a hash at that login ({@link #upgrade}).
 */
@Service
public class PasswordService {

    private static final Pattern BCRYPT = Pattern.compile("^\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}$");
    /** BCrypt reads only the first 72 bytes, so a longer password would be silently cut short. */
    private static final int MAX_BYTES = 72;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);
    private final JdbcTemplate jdbc;
    /** Checked against when the username does not exist, so an unknown username takes as long as a wrong password. */
    private final String decoy;

    public PasswordService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.decoy = encoder.encode("decoy-" + System.nanoTime());
    }

    /** The BCrypt hash to store. */
    public String hash(String raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalArgumentException("Password is required");
        }
        if (raw.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new IllegalArgumentException("Password is too long (at most 72 characters)");
        }
        return encoder.encode(raw);
    }

    public boolean isHashed(String stored) {
        return stored != null && BCRYPT.matcher(stored).matches();
    }

    /** True when the typed password is the stored one, whether the stored value is a hash or an old plain value. */
    public boolean matches(String raw, String stored) {
        if (raw == null || stored == null) {
            return false;
        }
        byte[] typed = raw.getBytes(StandardCharsets.UTF_8);
        if (isHashed(stored)) {
            return typed.length <= MAX_BYTES && encoder.matches(raw, stored);
        }
        return MessageDigest.isEqual(typed, stored.getBytes(StandardCharsets.UTF_8));
    }

    /** Spends the time a real check would take. Call it when there is no account to check against. */
    public void spendTime(String raw) {
        if (raw != null && raw.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES) {
            encoder.matches(raw, decoy);
        }
    }

    /**
     * Rewrites a plain stored password as a hash after the right password was typed. Done with plain SQL so that the
     * audit log does not record a data change that nobody made, and the row's other columns are untouched.
     */
    public void upgrade(AccountTable table, Long id, String raw, String stored) {
        if (isHashed(stored) || id == null || raw == null
                || raw.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            return;
        }
        jdbc.update("UPDATE " + table.table + " SET password = ? WHERE id = ? AND password = ?",
                encoder.encode(raw), id, stored);
    }

    public enum AccountTable {
        USERS("users"), SALES_PERSONS("sales_persons"), DISTRIBUTORS("distributors");

        private final String table;

        AccountTable(String table) {
            this.table = table;
        }
    }
}
