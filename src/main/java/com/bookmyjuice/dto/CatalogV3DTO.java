package com.bookmyjuice.dto;

import java.math.BigDecimal;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Normalised commerce catalog for {@code GET /api/v3/catalog}.
 *
 * <p>Shape (approved C4): family -> sizes -> plans, plus family -> products ->
 * sizes. Products are grouped from per-size Chargebee charge items by
 * {@code metadata.bmj.productId}. Nothing here is derived from a display name:
 * family comes from the Chargebee item family, size from
 * {@code metadata.bmj.size}, and frequency from the price period unit.
 * </p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CatalogV3DTO {

    /** Schema marker for clients that cache the payload. */
    private String catalogVersion;

    private String currency;

    /** Epoch millis when the payload was assembled (cache key component). */
    private Long generatedAt;

    private List<Family> families;

    // ------------------------------------------------------------------
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Family {
        private String id;
        private String name;
        private Integer displayOrder;
        /** Subscription plans, grouped by size. Never duplicated per product. */
        private List<Size> sizes;
        private List<Product> products;
    }

    // ------------------------------------------------------------------
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Size {
        private String label;
        private Integer displayOrder;
        private List<Plan> plans;
    }

    // ------------------------------------------------------------------
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Plan {
        private String itemPriceId;
        private String itemId;
        /** Weekly | Monthly, derived from period unit. */
        private String frequency;
        private Integer period;
        private String periodUnit;
        /** Deliveries in the period (6 per week, 24 per month). */
        private Integer bottleCount;
        private BigDecimal price;
        private String currency;
    }

    // ------------------------------------------------------------------
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Product {
        private String productId;
        private String name;
        private Integer displayOrder;
        /** Minimum one-time price across the product's sizes. */
        private BigDecimal startingPrice;
        private String currency;
        private List<ProductSize> sizes;
    }

    // ------------------------------------------------------------------
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProductSize {
        private String label;
        private Integer displayOrder;
        /** Chargebee charge item id for this product-size. */
        private String itemId;
        /** Chargebee item price id for this product-size. */
        private String priceId;
        private BigDecimal price;
        private String currency;
    }
}
