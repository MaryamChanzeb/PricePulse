package com.pricepulse.tracker;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.util.Optional;

/**
 * Twin of SampleStoreAdapter: the Sample Store test pages (/sample-store/*.html, labelled SAMPLE DATA).
 * Lets the tracker be tested on this computer without reading a real shop.
 */
@Component
@Order(20)
public class SampleStorePageReader extends ProductPageReader {

    @Override
    public boolean handles(URI pageUri) {
        return pageUri.getPath() != null && pageUri.getPath().startsWith("/sample-store/");
    }

    @Override
    public Optional<PageProduct> read(Document page, URI pageUri) {
        Element root = page.selectFirst("[data-product-sku]");
        if (root == null) {
            return Optional.empty(); // the list page, not a product
        }
        BigDecimal price = parsePrice(textOf(page, ".price-now"));
        BigDecimal was = parsePrice(textOf(page, ".price-was"));
        return product(root.attr("data-product-sku"), textOf(page, ".product-title"), null, price, was,
                page.selectFirst(".discount-badge") != null, "PKR");
    }
}
