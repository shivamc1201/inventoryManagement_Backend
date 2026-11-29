package com.nector.userservice.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Dispatched volume for the admin dashboard, in metric tons (1 MT = 1000 kg). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VolumeSummaryResponse {

    private List<Period> daily;    // each day of the current month, up to today
    private List<Period> monthly;  // April to March of the current financial year
    private List<Period> yearly;   // each financial year since the first dispatch

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Period {
        private LocalDate startDate;
        private BigDecimal volumeTons;
        private long dispatches;           // number of GDNs
        private long bagsWithoutWeight;    // dispatched units with no known weight, left out of the volume
    }
}
