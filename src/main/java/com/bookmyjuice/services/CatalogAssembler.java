package com.bookmyjuice.services;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.bookmyjuice.dto.CatalogV3DTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Pure transformation from raw Chargebee records to {@link CatalogV3DTO}.
 *
 * <p>Free of Chargebee SDK types and of I/O so the whole catalog contract can be
 * unit tested from literals. All selection is structural: a charge item is
 * catalog visible when {@code metadata.bmj.catalogVisible} is not false and it
 * carries {@code productId} plus {@code size}; a subscription plan is an item
 * whose {@code metadata.bmj.planType} is {@code generic}; the family is the
 * Chargebee {@code item_family_id} and is never read from metadata nor parsed
 * out of a name.
 * </p>
 */
public final class CatalogAssembler {

    private static final Logger logger = LoggerFactory.getLogger(CatalogAssembler.class);

    /**
     * Deliveries per billing period: 6 days (Mon-Sat) per week and 4 weeks per
     * month. The pricing workbook prints the weekly total as per-bottle x 6 and
     * the monthly total as per-bottle x 24.
     */
    private static final int BOTTLES_PER_WEEK = 6;
    private static final int BOTTLES_PER_MONTH = 24;

    private static final String PLAN_TYPE_GENERIC = "generic";
    private static final String STATUS_ACTIVE = "active";
    private static final String TYPE_CHARGE = "charge";
    private static final String TYPE_PLAN = "plan";

    private final ObjectMapper objectMapper;

    public CatalogAssembler() {
        this(new ObjectMapper());
    }

    public CatalogAssembler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** Minimal projection of a Chargebee item. */
    public record RawItem(String id, String name, String familyId, String type,
                          String status, String metadataJson) {
    }

    /** Minimal projection of a Chargebee item price; price is in paise. */
    public record RawPrice(String id, String itemId, long priceMinor,
                           String currencyCode, String status,
                           Integer period, String periodUnit) {
    }

    /** Minimal projection of a Chargebee item family. */
    public record RawFamily(String id, String name) {
    }

    // ------------------------------------------------------------------
    // Assembly
    // ------------------------------------------------------------------

    public CatalogV3DTO assemble(List<RawItem> items, List<RawPrice> prices,
                                 List<RawFamily> families) {

        Map<String, RawFamily> familyById = new LinkedHashMap<>();
        for (RawFamily f : families) {
            if (f != null && f.id() != null) {
                familyById.put(f.id(), f);
            }
        }

        // Best active price per item, chosen deterministically (lowest price id),
        // plus every active price per item because a plan item legitimately has
        // more than one (weekly and monthly).
        Map<String, RawPrice> priceByItem = new TreeMap<>();
        Map<String, List<RawPrice>> activePricesByItem = new LinkedHashMap<>();
        for (RawPrice p : prices) {
            if (p == null || p.itemId() == null || p.id() == null) {
                continue;
            }
            if (!STATUS_ACTIVE.equalsIgnoreCase(nullToEmpty(p.status()))) {
                continue;
            }
            activePricesByItem.computeIfAbsent(p.itemId(), k -> new ArrayList<>()).add(p);
            RawPrice current = priceByItem.get(p.itemId());
            if (current == null || p.id().compareTo(current.id()) < 0) {
                priceByItem.put(p.itemId(), p);
            }
        }

        Map<String, List<CatalogV3DTO.Product>> productsByFamily = new LinkedHashMap<>();
        Map<String, Integer> familyOrderHint = new LinkedHashMap<>();
        Map<String, Map<String, List<CatalogV3DTO.Plan>>> plansByFamily = new LinkedHashMap<>();
        Map<String, Integer> planFamilyOrder = new LinkedHashMap<>();

        collectProducts(items, priceByItem, productsByFamily, familyOrderHint);
        collectPlans(items, activePricesByItem, plansByFamily, planFamilyOrder);

        List<CatalogV3DTO.Family> out = buildFamilies(
                productsByFamily, plansByFamily, planFamilyOrder, familyOrderHint, familyById);

        String currency = out.stream()
                .flatMap(f -> f.getProducts().stream())
                .map(CatalogV3DTO.Product::getCurrency)
                .filter(Objects::nonNull)
                .findFirst().orElse("INR");

        return CatalogV3DTO.builder()
                .catalogVersion("v3")
                .currency(currency)
                .generatedAt(System.currentTimeMillis())
                .families(out)
                .build();
    }

    private void collectProducts(List<RawItem> items, Map<String, RawPrice> priceByItem,
                                 Map<String, List<CatalogV3DTO.Product>> productsByFamily,
                                 Map<String, Integer> familyOrderHint) {
        for (RawItem item : items) {
            JsonNode bmj = bmjNode(item.metadataJson());
            if (bmj == null || !TYPE_CHARGE.equalsIgnoreCase(nullToEmpty(item.type()))) {
                continue;
            }
            if (!STATUS_ACTIVE.equalsIgnoreCase(nullToEmpty(item.status()))) {
                continue;
            }
            if (bmj.path("catalogVisible").isBoolean() && !bmj.path("catalogVisible").asBoolean()) {
                continue;
            }
            String productId = text(bmj, "productId");
            String size = text(bmj, "size");
            String familyId = item.familyId();
            if (isBlank(productId) || isBlank(size) || isBlank(familyId)) {
                continue;
            }
            RawPrice price = priceByItem.get(item.id());
            if (price == null) {
                logger.debug("Catalog: charge item {} has no active price", item.id());
                continue;
            }

            CatalogV3DTO.ProductSize ps = CatalogV3DTO.ProductSize.builder()
                    .label(size)
                    .displayOrder(intOr(bmj, "sizeOrder", 0))
                    .itemId(item.id())
                    .priceId(price.id())
                    .price(major(price.priceMinor()))
                    .currency(nullToCurrency(price.currencyCode()))
                    .build();

            List<CatalogV3DTO.Product> bucket =
                    productsByFamily.computeIfAbsent(familyId, k -> new ArrayList<>());
            CatalogV3DTO.Product existing = bucket.stream()
                    .filter(p -> productId.equals(p.getProductId()))
                    .findFirst().orElse(null);

            if (existing == null) {
                List<CatalogV3DTO.ProductSize> list = new ArrayList<>();
                list.add(ps);
                bucket.add(CatalogV3DTO.Product.builder()
                        .productId(productId)
                        .name(item.name())
                        .displayOrder(intOr(bmj, "displayOrder", 0))
                        .currency(nullToCurrency(price.currencyCode()))
                        .sizes(list)
                        .build());
            } else {
                existing.getSizes().add(ps);
            }
            familyOrderHint.putIfAbsent(familyId, intOr(bmj, "displayOrder", 0));
        }
    }

    private void collectPlans(List<RawItem> items,
                              Map<String, List<RawPrice>> activePricesByItem,
                              Map<String, Map<String, List<CatalogV3DTO.Plan>>> plansByFamily,
                              Map<String, Integer> planFamilyOrder) {
        for (RawItem item : items) {
            JsonNode bmj = bmjNode(item.metadataJson());
            if (bmj == null || !TYPE_PLAN.equalsIgnoreCase(nullToEmpty(item.type()))) {
                continue;
            }
            if (!STATUS_ACTIVE.equalsIgnoreCase(nullToEmpty(item.status()))) {
                continue;
            }
            if (!PLAN_TYPE_GENERIC.equalsIgnoreCase(text(bmj, "planType"))) {
                continue;
            }
            if (bmj.path("catalogVisible").isBoolean() && !bmj.path("catalogVisible").asBoolean()) {
                continue;
            }
            String size = text(bmj, "size");
            String familyId = item.familyId();
            if (isBlank(size) || isBlank(familyId)) {
                continue;
            }

            // A plan item carries one price per cadence; emit a plan for each.
            List<RawPrice> itemPrices = activePricesByItem.getOrDefault(item.id(), List.of());
            if (itemPrices.isEmpty()) {
                logger.debug("Catalog: plan item {} has no active price", item.id());
                continue;
            }

            for (RawPrice price : itemPrices) {
                String freq = frequencyOf(price.periodUnit());
                if (freq == null) {
                    logger.debug("Catalog: plan price {} has unsupported period unit {}",
                            price.id(), price.periodUnit());
                    continue;
                }
                CatalogV3DTO.Plan plan = CatalogV3DTO.Plan.builder()
                        .itemPriceId(price.id())
                        .itemId(item.id())
                        .frequency(freq)
                        .period(price.period())
                        .periodUnit(lower(price.periodUnit()))
                        .bottleCount("week".equalsIgnoreCase(price.periodUnit())
                                ? BOTTLES_PER_WEEK : BOTTLES_PER_MONTH)
                        .price(major(price.priceMinor()))
                        .currency(nullToCurrency(price.currencyCode()))
                        .build();

                plansByFamily
                        .computeIfAbsent(familyId, k -> new LinkedHashMap<>())
                        .computeIfAbsent(size, k -> new ArrayList<>())
                        .add(plan);
            }

            planFamilyOrder.merge(familyId,
                    intOr(bmj, "familyDisplayOrder", Integer.MAX_VALUE), Math::min);
        }
    }


    private List<CatalogV3DTO.Family> buildFamilies(
            Map<String, List<CatalogV3DTO.Product>> productsByFamily,
            Map<String, Map<String, List<CatalogV3DTO.Plan>>> plansByFamily,
            Map<String, Integer> planFamilyOrder,
            Map<String, Integer> familyOrderHint,
            Map<String, RawFamily> familyById) {

        List<CatalogV3DTO.Family> out = new ArrayList<>();
        for (Map.Entry<String, List<CatalogV3DTO.Product>> entry : productsByFamily.entrySet()) {
            String familyId = entry.getKey();
            List<CatalogV3DTO.Product> products = entry.getValue();
            if (products.isEmpty()) {
                continue;
            }
            sortProducts(products);

            Map<String, List<CatalogV3DTO.Plan>> planSizes =
                    plansByFamily.getOrDefault(familyId, Map.of());
            List<CatalogV3DTO.Size> sizes = buildSizes(products, planSizes);

            RawFamily fam = familyById.get(familyId);
            int order = planFamilyOrder.getOrDefault(familyId,
                    familyOrderHint.getOrDefault(familyId, Integer.MAX_VALUE));

            out.add(CatalogV3DTO.Family.builder()
                    .id(familyId)
                    .name(fam != null && !isBlank(fam.name()) ? fam.name() : familyId)
                    .displayOrder(order)
                    .sizes(sizes)
                    .products(products)
                    .build());
        }
        out.sort(Comparator.comparing(CatalogV3DTO.Family::getDisplayOrder)
                .thenComparing(CatalogV3DTO.Family::getId));
        return out;
    }

    private void sortProducts(List<CatalogV3DTO.Product> products) {
        for (CatalogV3DTO.Product p : products) {
            p.getSizes().sort(Comparator
                    .comparing(CatalogV3DTO.ProductSize::getDisplayOrder)
                    .thenComparing(CatalogV3DTO.ProductSize::getLabel));
            p.setStartingPrice(p.getSizes().stream()
                    .map(CatalogV3DTO.ProductSize::getPrice)
                    .filter(Objects::nonNull)
                    .min(BigDecimal::compareTo)
                    .orElse(null));
        }
        products.sort(Comparator
                .comparing(CatalogV3DTO.Product::getDisplayOrder)
                .thenComparing(CatalogV3DTO.Product::getProductId));
    }

    /**
     * Offered sizes are the union of product sizes (one-time) and plan sizes
     * (subscription), so a size appears only if a channel can serve it.
     */
    private List<CatalogV3DTO.Size> buildSizes(
            List<CatalogV3DTO.Product> products,
            Map<String, List<CatalogV3DTO.Plan>> planSizes) {

        Map<String, Integer> sizeOrder = new TreeMap<>();
        for (CatalogV3DTO.Product p : products) {
            for (CatalogV3DTO.ProductSize s : p.getSizes()) {
                sizeOrder.putIfAbsent(s.getLabel(), s.getDisplayOrder());
            }
        }
        for (String size : planSizes.keySet()) {
            sizeOrder.putIfAbsent(size, 0);
        }

        List<CatalogV3DTO.Size> sizes = new ArrayList<>();
        for (Map.Entry<String, Integer> s : sizeOrder.entrySet()) {
            List<CatalogV3DTO.Plan> plans =
                    new ArrayList<>(planSizes.getOrDefault(s.getKey(), List.of()));
            plans.sort(Comparator
                    .comparing((CatalogV3DTO.Plan pl) -> "Weekly".equals(pl.getFrequency()) ? 0 : 1)
                    .thenComparing(CatalogV3DTO.Plan::getItemPriceId));
            sizes.add(CatalogV3DTO.Size.builder()
                    .label(s.getKey())
                    .displayOrder(s.getValue())
                    .plans(plans)
                    .build());
        }
        sizes.sort(Comparator.comparing(CatalogV3DTO.Size::getDisplayOrder)
                .thenComparing(CatalogV3DTO.Size::getLabel));
        return sizes;
    }


    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private JsonNode bmjNode(String metadataJson) {
        if (isBlank(metadataJson)) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(metadataJson);
            JsonNode bmj = root == null ? null : root.get("bmj");
            return bmj != null && bmj.isObject() ? bmj : null;
        } catch (Exception e) {
            logger.debug("Catalog: unparseable metadata ignored: {}", e.getMessage());
            return null;
        }
    }

    private static String frequencyOf(String periodUnit) {
        if (periodUnit == null) {
            return null;
        }
        return switch (periodUnit.toLowerCase()) {
            case "week" -> "Weekly";
            case "month" -> "Monthly";
            default -> null;
        };
    }

    private static BigDecimal major(long minor) {
        return BigDecimal.valueOf(minor).movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY);
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static int intOr(JsonNode node, String field, int fallback) {
        JsonNode v = node.get(field);
        return v == null || !v.canConvertToInt() ? fallback : v.asInt();
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String nullToCurrency(String s) {
        return isBlank(s) ? "INR" : s;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}


