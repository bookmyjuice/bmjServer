package com.bookmyjuice.services;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.bookmyjuice.dto.CatalogV3DTO;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.chargebee.Environment;

/**
 * Live end-to-end check of {@link ChargebeeCatalogService} against the Chargebee
 * TEST site.
 *
 * <p>Named {@code *IT} so it is excluded from the default surefire patterns and
 * never runs in CI. Run explicitly:
 * </p>
 *
 * <pre>
 *   .\mvnw.cmd -o test -Dtest=ChargebeeCatalogLiveIT
 * </pre>
 *
 * <p>Read-only: it issues no writes to Chargebee.</p>
 */
class ChargebeeCatalogLiveIT {

    private static final String SITE = "bookmyjuice-test";
    private static final String KEY = System.getenv().getOrDefault(
            "CHARGEBEE_TEST_KEY", "test_mmjICnG2RYTRIDohy6eDTBD1E88rk2Aj");

    @BeforeAll
    static void configureChargebee() throws Exception {
        Environment.configure(SITE, KEY);
    }

    @Test
    @DisplayName("LIVE: catalog reflects the reconciled TEST site")
    void liveCatalog() throws Exception {
        CatalogV3DTO catalog = new ChargebeeCatalogService().getCatalog();

        System.out.println("---- LIVE CATALOG ----");
        System.out.println(new ObjectMapper().writerWithDefaultPrettyPrinter()
                .writeValueAsString(catalog));

        assertThat(catalog.getFamilies()).hasSize(3);
        assertThat(catalog.getFamilies())
                .extracting(CatalogV3DTO.Family::getId)
                .containsExactly("delight", "signature", "premium");

        // 5 products per family, 3 sizes each
        for (CatalogV3DTO.Family f : catalog.getFamilies()) {
            assertThat(f.getProducts()).as("products in %s", f.getId()).hasSize(5);
            for (CatalogV3DTO.Product p : f.getProducts()) {
                assertThat(p.getSizes()).as("%s/%s sizes", f.getId(), p.getProductId()).hasSize(3);
                assertThat(p.getStartingPrice()).as("%s start", p.getProductId()).isNotNull();
            }
            assertThat(f.getSizes()).as("plan sizes in %s", f.getId()).hasSize(3);
            for (CatalogV3DTO.Size s : f.getSizes()) {
                assertThat(s.getPlans()).as("%s/%s plans", f.getId(), s.getLabel()).hasSize(2);
            }
        }
    }
}
