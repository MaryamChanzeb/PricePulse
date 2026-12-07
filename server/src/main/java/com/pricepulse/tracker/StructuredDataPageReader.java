package com.pricepulse.tracker;

import com.fasterxml.jackson.databind.JsonNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    private static final String NOT_THIS_PRODUCT = "header, footer, nav, [class*=product-tile], [class*=product-item], "
            + "[class*=product-card], [class*=card__], [class*=grid-tile], [class*=related], [class*=recommend], [class*=drawer], "
            + "[class*=cart-item]";
    private static final Pattern AMOUNT = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?\\s*%?");
    private static final int MAX_PRICE_BLOCK = 120; // "Regular price PKR 4,990 Sale price PKR 3,490 -30%"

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
        if (claimed == null) {
            claimed = crossedOutBesideSamePrice(page, price);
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

    /**
     * Shops such as Outfitters publish only the sale price as product data and show the "was" price as plain text. Take
     * a crossed-out amount only when the same small block also shows this product's current price, and never one from
     * a product tile, a menu or the cart (bug B14: without it a sale was saved as a regular price).
     */
    private static BigDecimal crossedOutBesideSamePrice(Document page, BigDecimal price) {
        for (Element crossed : page.select(CROSSED_OUT)) {
            BigDecimal was = parsePrice(crossed.text());
            if (was == null || was.compareTo(price) <= 0 || crossed.closest(NOT_THIS_PRODUCT) != null) {
                continue;
            }
            Element block = crossed.parent();
            for (int level = 0; level < 3 && block != null && block.text().length() <= MAX_PRICE_BLOCK; level++) {
                if (showsOnly(block.text(), price, was)) {
                    return was;
                }
                block = block.parent();
            }
        }
        return null;
    }

    /** The text shows the current price, and no amount other than it and the "was" price ("-30%" is not an amount). */
    private static boolean showsOnly(String text, BigDecimal price, BigDecimal was) {
        boolean priceShown = false;
        Matcher amounts = AMOUNT.matcher(text);
        while (amounts.find()) {
            BigDecimal amount = parsePrice(amounts.group());
            if (amount == null || amounts.group().endsWith("%")) {
                continue;
            }
            if (amount.compareTo(price) == 0) {
                priceShown = true;
            } else if (amount.compareTo(was) != 0) {
                return false; // a third price: this block is about more than one product
            }
        }
        return priceShown;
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
