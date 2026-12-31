package com.nector.userservice.audit;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Keeps secrets out of the audit trail and shortens identity numbers to their last four characters. */
final class FieldMasker {

    private static final Pattern NEVER_STORE =
            Pattern.compile("(?i).*(password|passwd|pwd|otp|token|secret|apikey|api_key|credential).*");
    private static final Pattern MASK_TO_LAST_FOUR =
            Pattern.compile("(?i).*(aadhaar|aadhar|panno|pannumber|pancard|^pan$|bankaccount|accountnumber|accountno).*");

    /** Changes to these say nothing about what a person did. */
    private static final Set<String> NOISE = Set.of("version", "loggedin", "isloggedin", "lastlogintime", "lastactivity",
            "lastmodified", "updatedat", "updatedon", "modifiedat", "modifiedon");

    private FieldMasker() {
    }

    record Masked(String value, boolean masked) {
    }

    static boolean isNoise(String field) {
        return NOISE.contains(field.toLowerCase(Locale.ROOT));
    }

    /** @return empty when the field must not be stored at all */
    static Optional<Masked> apply(String field, String value) {
        if (NEVER_STORE.matcher(field).matches()) {
            return Optional.empty();
        }
        if (value != null && MASK_TO_LAST_FOUR.matcher(field).matches()) {
            String trimmed = value.trim();
            String tail = trimmed.length() <= 4 ? trimmed : trimmed.substring(trimmed.length() - 4);
            return Optional.of(new Masked("****" + tail, true));
        }
        return Optional.of(new Masked(value, false));
    }
}
