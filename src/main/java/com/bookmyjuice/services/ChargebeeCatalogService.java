package com.bookmyjuice.services;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.bookmyjuice.dto.CatalogV3DTO;

import com.chargebee.ListResult;
import com.chargebee.models.Item;
import com.chargebee.models.ItemFamily;
import com.chargebee.models.ItemPrice;

/**
 * Fetches the full Chargebee product catalog and assembles the normalised
 * {@code /api/v3/catalog} payload.
 *
 * <p>Two bugs in the legacy path are deliberately not repeated here:
 * pagination is followed to the last page (the older code stopped after one
 * {@code limit(200)} page, hiding prices), and nothing is inferred from a
 * display name.
 * </p>
 */
@Service
public class ChargebeeCatalogService {

    private static final Logger logger = LoggerFactory.getLogger(ChargebeeCatalogService.class);

    private static final int PAGE = 100;

    private final CatalogAssembler assembler = new CatalogAssembler();

    /**
     * Builds the catalog from live Chargebee data on every call. Caching is the
     * client's concern (see the Flutter catalog cache), so the API stays honest.
     */
    public CatalogV3DTO getCatalog() {
        List<CatalogAssembler.RawItem> items = fetchItems();
        List<CatalogAssembler.RawPrice> prices = fetchPrices();
        List<CatalogAssembler.RawFamily> families = fetchFamilies();

        logger.info("Building v3 catalog from {} items, {} prices, {} families",
                items.size(), prices.size(), families.size());

        return assembler.assemble(items, prices, families);
    }

    private List<CatalogAssembler.RawItem> fetchItems() {
        List<CatalogAssembler.RawItem> out = new ArrayList<>();
        String offset = null;
        try {
            do {
                ListResult result = (offset == null)
                        ? Item.list().limit(PAGE).request()
                        : Item.list().limit(PAGE).offset(offset).request();

                for (ListResult.Entry entry : result) {
                    Item item = entry.item();
                    out.add(new CatalogAssembler.RawItem(
                            item.id(),
                            item.name(),
                            item.itemFamilyId(),
                            item.type() == null ? null : item.type().name(),
                            item.status() == null ? null : item.status().name(),
                            item.metadata() == null ? null : item.metadata().toString()));
                }
                offset = result.nextOffset();
            } while (offset != null);
        } catch (Exception e) {
            logger.error("Failed to list Chargebee items: {}", e.getMessage(), e);
        }
        return out;
    }

    private List<CatalogAssembler.RawPrice> fetchPrices() {
        List<CatalogAssembler.RawPrice> out = new ArrayList<>();
        String offset = null;
        try {
            do {
                ListResult result = (offset == null)
                        ? ItemPrice.list().limit(PAGE).request()
                        : ItemPrice.list().limit(PAGE).offset(offset).request();

                for (ListResult.Entry entry : result) {
                    ItemPrice price = entry.itemPrice();
                    out.add(new CatalogAssembler.RawPrice(
                            price.id(),
                            price.itemId(),
                            price.price() == null ? 0L : price.price(),
                            price.currencyCode(),
                            price.status() == null ? null : price.status().name(),
                            price.period(),
                            price.periodUnit() == null ? null : price.periodUnit().name()));
                }
                offset = result.nextOffset();
            } while (offset != null);
        } catch (Exception e) {
            logger.error("Failed to list Chargebee item prices: {}", e.getMessage(), e);
        }
        return out;
    }

    private List<CatalogAssembler.RawFamily> fetchFamilies() {
        List<CatalogAssembler.RawFamily> out = new ArrayList<>();
        String offset = null;
        try {
            do {
                ListResult result = (offset == null)
                        ? ItemFamily.list().limit(PAGE).request()
                        : ItemFamily.list().limit(PAGE).offset(offset).request();

                for (ListResult.Entry entry : result) {
                    ItemFamily family = entry.itemFamily();
                    out.add(new CatalogAssembler.RawFamily(family.id(), family.name()));
                }
                offset = result.nextOffset();
            } while (offset != null);
        } catch (Exception e) {
            logger.error("Failed to list Chargebee item families: {}", e.getMessage(), e);
        }
        return out;
    }
}
