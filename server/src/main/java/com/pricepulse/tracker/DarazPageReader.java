package com.pricepulse.tracker;

import com.fasterxml.jackson.databind.JsonNode;
import org.jsoup.nodes.Document;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Twin of DarazAdapter for daraz.pk product pages (/products/...-i<item>-s<sku>.html).
 * The product code comes from the address, exactly as in the extension, so both create the same product row.
 * The price comes from the product data in the page. Daraz builds much of its page with JavaScript, which the
 * server does not run: when the price is not in the HTML, the page is skipped (graceful fallback).
 */
@Component
@Order(10)
public class DarazPageReader extends ProductPageReader {

    private static final Pattern IDS = Pattern.compile("-i(\\d+)(?:-s(\\d+))?\\.html$");

    @Override
    public boolean handles(URI pageUri) {
        String host = pageUri.getHost() == null ? "" : pageUri.getHost().toLowerCase(Locale.ROOT);
        return host.equals("daraz.pk") || host.equals("www.daraz.pk");
    }

    /** "/products/x-i123-s456.html" -> "123-456" (same as DarazAdapter.getSku). */
    static String skuFromPath(String path) {
        if (path == null || !path.startsWith("/products/")) {
            return null;
        }
        Matcher matcher = IDS.matcher(path);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(2) == null ? matcher.group(1) : matcher.group(1) + "-" + matcher.group(2);
    }

    @Override
    public Optional<PageProduct> read(Document page, URI pageUri) {
        String sku = skuFromPath(pageUri.getPath());
        JsonNode product = structuredProduct(page).orElse(null);
        if (sku == null || product == null) {
            return Optional.empty();
        }
        BigDecimal price = structuredPrice(product);
        BigDecimal was = structuredOriginalPrice(product);
        return product(sku, text(product, "name"), imageOf(product), price, was, was != null, "PKR");
    }
}
