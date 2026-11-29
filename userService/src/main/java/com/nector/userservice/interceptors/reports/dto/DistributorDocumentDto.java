package com.nector.userservice.interceptors.reports.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** One downloadable PI, GDN or Invoice of a distributor. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DistributorDocumentDto {

    public enum Type { PI, GDN, INVOICE }

    private Long orderId;          // cart id: the PDF download APIs take this
    private String documentNumber;
    private LocalDateTime documentDate;
    private BigDecimal amount;     // null for a GDN
}
