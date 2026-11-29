package com.nector.userservice.interceptors.distributor.service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Locale;

/**
 * Distributor codes are PREFIX + MM + YYYY + SR.NO, for example DEA112026001.
 * The prefix comes from the distributor type, and SR.NO counts separately for each prefix and month.
 */
public final class DistributorCodeGenerator {

    private static final String DEFAULT_PREFIX = "DIS";

    private DistributorCodeGenerator() {
    }

    /**
     * Prefix for a distributor type. The web forms send different spellings of the same type
     * ("C&F Agent", "CNF_AGENT"), so case, spaces and symbols are ignored.
     * A type that is not listed gets DIS.
     */
    public static String prefixFor(String distributorType) {
        String type = distributorType == null ? ""
                : distributorType.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
        return switch (type) {
            case "DEALER" -> "DEA";
            case "RETAILER", "RETAIL" -> "RET";
            case "SUPERSTOCKIST" -> "SUS";
            case "CFAGENT", "CNFAGENT", "CF", "CNF" -> "CFA";
            default -> DEFAULT_PREFIX;
        };
    }

    /** The part of the code before the sequence number: PREFIX + MM + YYYY. */
    public static String stemFor(String distributorType, LocalDate date) {
        return String.format("%s%02d%d", prefixFor(distributorType), date.getMonthValue(), date.getYear());
    }

    /**
     * Next code for a stem: the highest sequence number already used with it, plus one.
     * Using the highest number, not a count, means a deleted distributor can't cause a duplicate code.
     */
    public static String nextCode(String stem, Collection<String> existingCodes) {
        int highest = existingCodes.stream()
                .filter(code -> code != null && code.startsWith(stem))
                .map(code -> code.substring(stem.length()))
                .filter(sequence -> sequence.matches("\\d{1,9}"))
                .mapToInt(Integer::parseInt)
                .max()
                .orElse(0);
        return stem + String.format("%03d", highest + 1);
    }
}
