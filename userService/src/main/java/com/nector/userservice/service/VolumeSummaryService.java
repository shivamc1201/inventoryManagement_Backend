package com.nector.userservice.service;

import com.nector.userservice.dispatch.entity.Gdn;
import com.nector.userservice.dispatch.repository.GdnRepository;
import com.nector.userservice.dto.VolumeSummaryResponse;
import com.nector.userservice.dto.VolumeSummaryResponse.Period;
import com.nector.userservice.model.FinishedProduct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Dispatched volume by day, month and financial year, from the bags on each GDN, by GDN date.
 * <p>
 * The total weight saved on a GDN is not used: older GDNs saved 1 kg for every bag whose weight
 * was not set on the product, even when the name said "50 Kg". Nothing stored is changed here.
 */
@Service
@RequiredArgsConstructor
public class VolumeSummaryService {

    private final GdnRepository gdnRepository;
    private final GdnWeightCalculator weightCalculator;

    @Transactional(readOnly = true)
    public VolumeSummaryResponse getSummary() {
        List<Gdn> gdns = gdnRepository.findAllWithItems();
        Map<Long, FinishedProduct> products = weightCalculator.productsOf(gdns);

        List<Dispatch> dispatches = gdns.stream()
                .filter(gdn -> gdn.getGdnDate() != null)
                .map(gdn -> {
                    GdnWeightCalculator.Weight weight = weightCalculator.weigh(gdn, products);
                    return new Dispatch(gdn.getGdnDate().toLocalDate(), weight.kg(), weight.bagsWithoutWeight());
                })
                .collect(Collectors.toList());

        return summarise(dispatches, LocalDate.now());
    }

    /** One GDN's volume. */
    record Dispatch(LocalDate date, BigDecimal weightKg, long bagsWithoutWeight) {
    }

    static VolumeSummaryResponse summarise(List<Dispatch> dispatches, LocalDate today) {
        LocalDate monthStart = today.withDayOfMonth(1);
        List<Period> daily = periods(dispatches, monthStart, today, date -> date.plusDays(1));

        LocalDate yearStart = financialYearStart(today);
        List<Period> monthly = periods(dispatches, yearStart, yearStart.plusMonths(11), date -> date.plusMonths(1));

        LocalDate firstYear = dispatches.stream()
                .map(dispatch -> financialYearStart(dispatch.date()))
                .min(LocalDate::compareTo)
                .filter(first -> first.isBefore(yearStart))
                .orElse(yearStart);
        List<Period> yearly = periods(dispatches, firstYear, yearStart, date -> date.plusYears(1));

        return new VolumeSummaryResponse(daily, monthly, yearly);
    }

    /** The Indian financial year starts on 1 April. */
    static LocalDate financialYearStart(LocalDate date) {
        int year = date.getMonthValue() >= Month.APRIL.getValue() ? date.getYear() : date.getYear() - 1;
        return LocalDate.of(year, Month.APRIL, 1);
    }

    private static List<Period> periods(List<Dispatch> dispatches, LocalDate first, LocalDate last,
                                        UnaryOperator<LocalDate> next) {
        List<Period> result = new ArrayList<>();
        for (LocalDate start = first; !start.isAfter(last); start = next.apply(start)) {
            LocalDate from = start;
            LocalDate before = next.apply(start);
            List<Dispatch> inPeriod = dispatches.stream()
                    .filter(d -> !d.date().isBefore(from) && d.date().isBefore(before))
                    .collect(Collectors.toList());
            BigDecimal kg = inPeriod.stream().map(Dispatch::weightKg).reduce(BigDecimal.ZERO, BigDecimal::add);
            // 3 decimals keeps every kilogram
            result.add(new Period(from, kg.divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP),
                    inPeriod.size(), inPeriod.stream().mapToLong(Dispatch::bagsWithoutWeight).sum()));
        }
        return result;
    }
}
