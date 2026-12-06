package com.nector.userservice.service;

import com.nector.userservice.dispatch.entity.Gdn;
import com.nector.userservice.dispatch.entity.GdnItem;
import com.nector.userservice.model.FinishedProduct;
import com.nector.userservice.repository.FinishedProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The weight of what a GDN dispatched, worked out from its bags, so that every dashboard shows the same tons.
 * <p>
 * The total weight saved on a GDN is not used: older GDNs saved 1 kg for every bag whose weight was not set
 * on the product, even when the name said "50 Kg". Nothing stored is changed here.
 */
@Component
@RequiredArgsConstructor
public class GdnWeightCalculator {

    private static final Pattern WEIGHT_IN_NAME =
            Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*kgs?\\b", Pattern.CASE_INSENSITIVE);

    private final FinishedProductRepository finishedProductRepository;

    /** Weight of one GDN. Bags with no known weight are counted separately and are not in kg. */
    public record Weight(BigDecimal kg, long bagsWithoutWeight) {
    }

    /** The products of these GDNs, looked up once, to pass to {@link #weigh}. */
    public Map<Long, FinishedProduct> productsOf(Collection<Gdn> gdns) {
        var productIds = gdns.stream()
                .flatMap(gdn -> gdn.getGdnItems().stream())
                .map(GdnItem::getItemId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        return finishedProductRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(FinishedProduct::getId, product -> product));
    }

    public Weight weigh(Gdn gdn, Map<Long, FinishedProduct> products) {
        BigDecimal weightKg = BigDecimal.ZERO;
        long bagsWithoutWeight = 0;
        for (GdnItem item : gdn.getGdnItems()) {
            int bags = item.getNoOfUnitsDispatch() == null ? 0 : item.getNoOfUnitsDispatch();
            FinishedProduct product = products.get(item.getItemId());
            BigDecimal perBag = weightPerBag(item.getWeightPerUnit(), item.getItemDescription(),
                    product == null ? null : product.getWeight());
            if (perBag == null) {
                bagsWithoutWeight += bags;
            } else {
                weightKg = weightKg.add(perBag.multiply(BigDecimal.valueOf(bags)));
            }
        }
        return new Weight(weightKg, bagsWithoutWeight);
    }

    /** Total kg of these GDNs. */
    public BigDecimal totalKg(Collection<Gdn> gdns) {
        Map<Long, FinishedProduct> products = productsOf(gdns);
        return gdns.stream()
                .map(gdn -> weigh(gdn, products).kg())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Weight of one bag in kg, or null when it isn't known. A saved weight of exactly 1 is the old
     * "unknown" default, so it is only trusted when the product list also says 1.
     */
    static BigDecimal weightPerBag(BigDecimal savedOnGdn, String itemName, BigDecimal productWeight) {
        if (isPositive(savedOnGdn) && savedOnGdn.compareTo(BigDecimal.ONE) != 0) {
            return savedOnGdn;
        }
        if (itemName != null) {
            Matcher matcher = WEIGHT_IN_NAME.matcher(itemName);
            if (matcher.find()) {
                return new BigDecimal(matcher.group(1));
            }
        }
        return isPositive(productWeight) ? productWeight : null;
    }

    private static boolean isPositive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }
}
