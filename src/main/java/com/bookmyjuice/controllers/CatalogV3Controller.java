package com.bookmyjuice.controllers;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.bookmyjuice.dto.CatalogV3DTO;
import com.bookmyjuice.services.ChargebeeCatalogService;

/**
 * Normalised commerce catalog, V3.
 *
 * <p>{@code GET /api/v3/catalog} returns a structured family -> size -> plan and
 * family -> product -> size tree assembled from Chargebee metadata. It replaces
 * the name-parsing behaviour of the older charge-items and pricing-plans
 * endpoints for clients that are ready for it; both older routes are left in
 * place so nothing breaks mid-migration.
 * </p>
 */
@CrossOrigin(origins = "*", maxAge = 3600)
@RestController
@RequestMapping("/api/v3/catalog")
public class CatalogV3Controller {

    private static final Logger logger = LoggerFactory.getLogger(CatalogV3Controller.class);

    @Autowired
    private ChargebeeCatalogService catalogService;

    /**
     * GET /api/v3/catalog
     *
     * <p>Read-only. Shape is documented in {@link CatalogV3DTO}.</p>
     */
    @GetMapping
    public ResponseEntity<?> getCatalog() {
        try {
            CatalogV3DTO catalog = catalogService.getCatalog();
            return ResponseEntity.ok(catalog);
        } catch (Exception e) {
            logger.error("Error building v3 catalog: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of("error", e.getMessage() == null
                            ? "Failed to build catalog" : e.getMessage()));
        }
    }
}
