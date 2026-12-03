package com.pricepulse.tracker;

import com.fasterxml.jackson.databind.JsonNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.util.Optional;

/**
 * Twin of GenericAdapter: any shop that publishes standard product data (Shopify, WooCommerce, Magento and others).
 * Reads, in this order: schema.org Product (ld+json), microdata (itemprop) and product meta tags.
 * The extension's last fallback, the visible price, needs a browser, so a shop without product data is not read.
 * Last in the list (@Order 100): it handles any web page the store-specific readers do not.
 */
@Component
@Order(100)
public class StructuredDataPageReader extends ProductPageReader {

    private static final String[] SKU_FIELDS = {"sku", "productID", "mpn", "gtin13", "gtin12", "gtin14", "gtin8", "gtin"};
    private static final String CROSSED_OUT = "del, s, strike, [class*=compare-at], [class*=compare_at], "
            + "[class*=old-price], [class*=was-price], [class*=price-was], [class*=original-price], "
            + "[class*=regular-price], [class*=price--compare], [class*=strike]";

    @Override
    public boolean handles(URI pageUri) {
        String scheme = pageUri.getScheme();
        return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
    }

    @Override
    public Optional<PageProduct> read(Document page, URI pageUri) {
        JsonNode product = structuredProduct(page).orElse(null);
        BigDecimal price = price(page, product);
        if (price == null) {
            return Optional.empty();
        }
        BigDecimal claimed = product == null ? null : structuredOriginalPrice(product);
        if (claimed == null) {
            claimed = crossedOutNearPrice(page);
        }
        return product(sku(page, product, pageUri), title(page, product), image(page, product), price, claimed,
                claimed != null && claimed.compareTo(price) > 0, currency(page, product));
    }

    /** Same order as GenericAdapter.getSku(): product code, microdata, else the page address. */
    static String sku(Document page, JsonNode product, URI pageUri) {
        if (product != null) {
            for (String field : SKU_FIELDS) {
                String value = text(product, field);
                if (value != null) {
                    return value;
                }
            }
        }
        Element microdata = page.selectFirst("[itemprop=sku]");
        if (microdata != null) {
            String value = microdata.hasAttr("content") ? microdata.attr("content").trim() : microdata.text().trim();
            if (!value.isEmpty()) {
                return value;
            }
        }
        String path = pageUri.getPath() == null ? "" : pageUri.getPath().replaceAll("/+$", "");
        return path.isEmpty() ? null : "page:" + path;
    }

    private static String title(Document page, JsonNode product) {
        String name = product == null ? null : text(product, "name");
        if (name != null) {
            return name;
        }
        String og = meta(page, "og:title");
        if (og != null) {
            return og;
        }
        String microdata = textOf(page, "[itemprop=name]");
        return microdata != null ? microdata : textOf(page, "h1");
    }

    private static BigDecimal price(Document page, JsonNode product) {
        BigDecimal fromData = product == null ? null : structuredPrice(product);
        if (fromData != null) {
            return fromData;
        }
        Element microdata = page.selectFirst("[itemprop=price]");
        if (microdata != null) {
            BigDecimal value = parsePrice(microdata.hasAttr("content") ? microdata.attr("content") : microdata.text());
            if (value != null) {
                return value;
            }
        }
        String fromMeta = meta(page, "product:price:amount");
        return parsePrice(fromMeta != null ? fromMeta : meta(page, "og:price:amount"));
    }

    /** A crossed-out price only next to THIS product's price element (bug B6: other products' prices are elsewhere). */
    private static BigDecimal crossedOutNearPrice(Document page) {
        Element price = page.selectFirst("[itemprop=price]:not(meta)");
        if (price == null) {
            return null;
        }
        Element area = price;
        for (int level = 0; level < 2 && area.parent() != null; level++) {
            area = area.parent();
        }
        Element crossed = area.selectFirst(CROSSED_OUT);
        return crossed == null ? null : parsePrice(crossed.text());
    }

    private static String currency(Document page, JsonNode product) {
        String fromData = product == null ? null : structuredCurrency(product);
        if (currencyCode(fromData) != null) {
            return fromData;
        }
        String fromMeta = meta(page, "product:price:currency");
        if (fromMeta == null) {
            fromMeta = meta(page, "og:price:currency");
        }
        if (fromMeta == null) {
            Element microdata = page.selectFirst("[itemprop=priceCurrency]");
            fromMeta = microdata == null ? null : microdata.attr("content");
        }
        return fromMeta;
    }

    private static String image(Document page, JsonNode product) {
        String fromData = product == null ? null : imageOf(product);
        return fromData != null ? fromData : meta(page, "og:image");
    }
}
