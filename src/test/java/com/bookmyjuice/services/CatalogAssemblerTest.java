package com.bookmyjuice.services;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bookmyjuice.dto.CatalogV3DTO;

/**
 * Contract tests for the normalised v3 catalog.
 *
 * <p>Every input is a literal, so the selection rules are pinned without
 * touching Chargebee: products are grouped by {@code metadata.bmj.productId},
 * sizes come from {@code metadata.bmj.size}, plans are selected by
 * {@code planType=generic}, and family is the Chargebee item family.
 * </p>
 */
class CatalogAssemblerTest {

    private final CatalogAssembler assembler = new CatalogAssembler();

    private static String sizeMeta(String productId, String size, int sizeOrder,
                                   int displayOrder, boolean visible) {
        return """
                {"bmj":{"schemaVersion":1,"productId":"%s","displayName":"X","size":"%s",
                "sizeOrder":%d,"displayOrder":%d,"catalogVisible":%s}}
                """.formatted(productId, size, sizeOrder, displayOrder, visible);
    }

    private static String legacyParentMeta(String productId) {
        return """
                {"is_custom_pricing":false,"bmj":{"schemaVersion":1,"productId":"%s",
                "legacyParent":true,"catalogVisible":false}}
                """.formatted(productId);
    }

    private static String planMeta(String size, int sizeOrder, int familyOrder) {
        return """
                {"bmj":{"schemaVersion":1,"planType":"generic","size":"%s","sizeOrder":%d,
                "displayOrder":%d,"familyDisplayOrder":%d,"catalogVisible":true}}
                """.formatted(size, sizeOrder, sizeOrder, familyOrder);
    }

    /** One product with three size items and three prices. */
    private static void addProduct(List<CatalogAssembler.RawItem> items,
                                   List<CatalogAssembler.RawPrice> prices,
                                   String family, String productId, String name,
                                   int displayOrder, long p200, long p300, long p500) {
        String[] sizes = {"200ml", "300ml", "500ml"};
        long[] amounts = {p200, p300, p500};
        for (int i = 0; i < sizes.length; i++) {
            String itemId = "bmj-item-" + productId + "-" + sizes[i];
            items.add(new CatalogAssembler.RawItem(itemId, name + " " + sizes[i], family,
                    "charge", "active", sizeMeta(productId, sizes[i], i + 1, displayOrder, true)));
            prices.add(new CatalogAssembler.RawPrice(itemId + "-INR", itemId, amounts[i],
                    "INR", "active", null, null));
        }
    }

    private static void addPlanFamily(List<CatalogAssembler.RawItem> items,
                                      List<CatalogAssembler.RawPrice> prices,
                                      String family, int familyOrder,
                                      long[] weekly, long[] monthly) {
        String[] sizes = {"200ml", "300ml", "500ml"};
        for (int i = 0; i < sizes.length; i++) {
            String planId = "bmj-generic-" + family + "-" + sizes[i];
            items.add(new CatalogAssembler.RawItem(planId, family + " " + sizes[i], family,
                    "plan", "active", planMeta(sizes[i], i + 1, familyOrder)));
            prices.add(new CatalogAssembler.RawPrice(planId + "-weekly", planId, weekly[i],
                    "INR", "active", 1, "week"));
            prices.add(new CatalogAssembler.RawPrice(planId + "-monthly", planId, monthly[i],
                    "INR", "active", 1, "month"));
        }
    }

    private CatalogV3DTO threeFamilyCatalog() {
        List<CatalogAssembler.RawItem> items = new ArrayList<>();
        List<CatalogAssembler.RawPrice> prices = new ArrayList<>();
        addProduct(items, prices, "delight", "mix-punch", "Mix Punch", 1, 12900, 15900, 22000);
        addProduct(items, prices, "signature", "abc-juice", "ABC Juice", 1, 14190, 17490, 24200);
        addProduct(items, prices, "premium", "bloody-red", "Bloody Red", 1, 15609, 19239, 26620);
        addPlanFamily(items, prices, "delight", 1,
                new long[]{45900, 60588, 103428}, new long[]{168912, 217872, 364752});
        addPlanFamily(items, prices, "signature", 2,
                new long[]{48960, 64260, 105876}, new long[]{183600, 232560, 413712});
        addPlanFamily(items, prices, "premium", 3,
                new long[]{55080, 66708, 111996}, new long[]{203184, 242352, 438192});
        List<CatalogAssembler.RawFamily> families = List.of(
                new CatalogAssembler.RawFamily("delight", "Delight"),
                new CatalogAssembler.RawFamily("signature", "Signature"),
                new CatalogAssembler.RawFamily("premium", "Premium"));

        return assembler.assemble(items, prices, families);
    }

    // ------------------------------------------------------------------
    // tests
    // ------------------------------------------------------------------

    @Test
    @DisplayName("TC-CAT-001: products are grouped by productId, one entry per product")
    void productsGroupedByProductId() {
        CatalogV3DTO.Family delight = threeFamilyCatalog().getFamilies().get(0);

        assertThat(delight.getId()).isEqualTo("delight");
        assertThat(delight.getProducts()).hasSize(1);
        assertThat(delight.getProducts().get(0).getProductId()).isEqualTo("mix-punch");
        assertThat(delight.getProducts().get(0).getSizes()).hasSize(3);
    }

    @Test
    @DisplayName("TC-CAT-002: sizes come from metadata, ordered by sizeOrder")
    void sizesFromMetadata() {
        CatalogV3DTO.Product p = threeFamilyCatalog().getFamilies().get(0).getProducts().get(0);
        assertThat(p.getSizes())
                .extracting(CatalogV3DTO.ProductSize::getLabel)
                .containsExactly("200ml", "300ml", "500ml");
        assertThat(p.getSizes().get(0).getPriceId()).isEqualTo("bmj-item-mix-punch-200ml-INR");
        assertThat(p.getSizes().get(0).getItemId()).isEqualTo("bmj-item-mix-punch-200ml");
    }

    @Test
    @DisplayName("TC-CAT-003: startingPrice is the minimum one-time price across sizes")
    void startingPriceIsMinimum() {
        List<CatalogV3DTO.Family> families = threeFamilyCatalog().getFamilies();
        assertThat(families.get(0).getProducts().get(0).getStartingPrice())
                .isEqualByComparingTo("129.00");
        assertThat(families.get(1).getProducts().get(0).getStartingPrice())
                .isEqualByComparingTo("141.90");
        assertThat(families.get(2).getProducts().get(0).getStartingPrice())
                .isEqualByComparingTo("156.09");
    }

    @Test
    @DisplayName("TC-CAT-004: plans live at family->size, never duplicated under products")
    void plansLiveAtFamilySize() {
        CatalogV3DTO.Family delight = threeFamilyCatalog().getFamilies().get(0);

        assertThat(delight.getSizes()).hasSize(3);
        assertThat(delight.getSizes().get(0).getPlans()).hasSize(2);
        assertThat(delight.getSizes().get(0).getPlans())
                .extracting(CatalogV3DTO.Plan::getFrequency)
                .containsExactly("Weekly", "Monthly");
        assertThat(delight.getProducts().get(0).getSizes().get(0).getPriceId())
                .doesNotContain("-weekly");
    }

    @Test
    @DisplayName("TC-CAT-005: plan price and period come from the price, not the name")
    void planPriceFromPriceRecord() {
        CatalogV3DTO.Plan weekly = threeFamilyCatalog().getFamilies().get(0)
                .getSizes().get(0).getPlans().get(0);

        assertThat(weekly.getItemPriceId()).isEqualTo("bmj-generic-delight-200ml-weekly");
        assertThat(weekly.getPeriod()).isEqualTo(1);
        assertThat(weekly.getPeriodUnit()).isEqualTo("week");
        assertThat(weekly.getBottleCount()).isEqualTo(6);
        assertThat(weekly.getPrice()).isEqualByComparingTo("459.00");

        CatalogV3DTO.Plan monthly = threeFamilyCatalog().getFamilies().get(0)
                .getSizes().get(0).getPlans().get(1);
        assertThat(monthly.getPeriodUnit()).isEqualTo("month");
        assertThat(monthly.getBottleCount()).isEqualTo(24);
        assertThat(monthly.getPrice()).isEqualByComparingTo("1689.12");
    }

    @Test
    @DisplayName("TC-CAT-006: families ordered by familyDisplayOrder from plan metadata")
    void familyOrdering() {
        assertThat(threeFamilyCatalog().getFamilies())
                .extracting(CatalogV3DTO.Family::getId)
                .containsExactly("delight", "signature", "premium");
    }

    @Test
    @DisplayName("TC-CAT-012: currency and version are always present")
    void envelope() {
        CatalogV3DTO catalog = threeFamilyCatalog();
        assertThat(catalog.getCatalogVersion()).isEqualTo("v3");
        assertThat(catalog.getCurrency()).isEqualTo("INR");
        assertThat(catalog.getGeneratedAt()).isNotNull();
    }

    @Test
    @DisplayName("TC-CAT-007: catalogVisible=false charge items are excluded")
    void hiddenChargeItemsExcluded() {
        List<CatalogAssembler.RawItem> items = new ArrayList<>();
        List<CatalogAssembler.RawPrice> prices = new ArrayList<>();
        addProduct(items, prices, "delight", "mix-punch", "Mix Punch", 1, 12900, 15900, 22000);
        items.add(new CatalogAssembler.RawItem("bmj-item-mix-punch", "Mix Punch", "delight",
                "charge", "active", legacyParentMeta("mix-punch")));
        prices.add(new CatalogAssembler.RawPrice("bmj-item-mix-punch-200ml",
                "bmj-item-mix-punch", 12900, "INR", "active", null, null));

        CatalogV3DTO catalog = assembler.assemble(items, prices, List.of());

        assertThat(catalog.getFamilies()).hasSize(1);
        assertThat(catalog.getFamilies().get(0).getProducts()).hasSize(1);
        assertThat(catalog.getFamilies().get(0).getProducts().get(0).getSizes())
                .extracting(CatalogV3DTO.ProductSize::getItemId)
                .doesNotContain("bmj-item-mix-punch");
    }

    @Test
    @DisplayName("TC-CAT-008: non-generic plans are excluded")
    void nonGenericPlansExcluded() {
        List<CatalogAssembler.RawItem> items = new ArrayList<>();
        List<CatalogAssembler.RawPrice> prices = new ArrayList<>();
        addProduct(items, prices, "delight", "mix-punch", "Mix Punch", 1, 12900, 15900, 22000);
        addPlanFamily(items, prices, "delight", 1,
                new long[]{45900, 60588, 103428}, new long[]{168912, 217872, 364752});

        items.add(new CatalogAssembler.RawItem("delight-mixed-500ml", "Delight Mixed 500ml",
                "delight", "plan", "active", "{\"is_custom_pricing\":false}"));
        prices.add(new CatalogAssembler.RawPrice("delight-mixed-500ml-INR", "delight-mixed-500ml",
                350000, "INR", "active", 1, "month"));

        CatalogV3DTO catalog = assembler.assemble(items, prices, List.of());
        List<String> planIds = catalog.getFamilies().get(0).getSizes().stream()
                .flatMap(s -> s.getPlans().stream())
                .map(CatalogV3DTO.Plan::getItemPriceId).toList();

        assertThat(planIds).hasSize(6);
        assertThat(planIds).doesNotContain("delight-mixed-500ml-INR");
    }

    @Test
    @DisplayName("TC-CAT-009: a size item without an active price is skipped, not invented")
    void itemWithoutPriceSkipped() {
        List<CatalogAssembler.RawItem> items = new ArrayList<>();
        List<CatalogAssembler.RawPrice> prices = new ArrayList<>();
        addProduct(items, prices, "delight", "mix-punch", "Mix Punch", 1, 12900, 15900, 22000);
        items.add(new CatalogAssembler.RawItem("bmj-item-carrot-juice-200ml", "Carrot 200ml",
                "delight", "charge", "active", sizeMeta("carrot-juice", "200ml", 1, 2, true)));

        CatalogV3DTO catalog = assembler.assemble(items, prices, List.of());

        assertThat(catalog.getFamilies().get(0).getProducts())
                .extracting(CatalogV3DTO.Product::getProductId)
                .containsExactly("mix-punch");
    }

    @Test
    @DisplayName("TC-CAT-010: archived price ignored in favour of the active one")
    void archivedPriceIgnored() {
        List<CatalogAssembler.RawItem> items = new ArrayList<>();
        List<CatalogAssembler.RawPrice> prices = new ArrayList<>();
        items.add(new CatalogAssembler.RawItem("bmj-item-mix-punch-200ml", "Mix Punch 200ml",
                "delight", "charge", "active", sizeMeta("mix-punch", "200ml", 1, 1, true)));
        prices.add(new CatalogAssembler.RawPrice("bmj-item-mix-punch-200ml-old",
                "bmj-item-mix-punch-200ml", 9900, "INR", "archived", null, null));
        prices.add(new CatalogAssembler.RawPrice("bmj-item-mix-punch-200ml-INR",
                "bmj-item-mix-punch-200ml", 12900, "INR", "active", null, null));

        CatalogV3DTO catalog = assembler.assemble(items, prices, List.of());

        assertThat(catalog.getFamilies().get(0).getProducts().get(0).getSizes().get(0).getPriceId())
                .isEqualTo("bmj-item-mix-punch-200ml-INR");
    }

    @Test
    @DisplayName("TC-CAT-011: a family with no visible product is not published")
    void emptyFamilyDropped() {
        CatalogV3DTO catalog = assembler.assemble(List.of(), List.of(), List.of(
                new CatalogAssembler.RawFamily("cbdemo_omnisupport-solutions", "OmniSupport")));
        assertThat(catalog.getFamilies()).isEmpty();
    }
}
