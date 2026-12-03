package com.pricepulse.tracker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server-side twin of the extension's BaseAdapter: reads one kind of product page.
 * Subclasses: SampleStorePageReader, DarazPageReader and StructuredDataPageReader (any shop that publishes
 * standard product data). PageReaders asks each subclass in turn - polymorphism, as in the rule classes.
 *
 * Unlike the browser, the server cannot see which elements are visible and runs no JavaScript, so it relies on
 * the product data shops publish for search engines. Like every adapter, a reader returns empty when unsure:
 * a wrong price would spoil the shared history.
 */
public abstract class ProductPageReader {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern NUMBER = Pattern.compile("(\\d[\\d,]*(?:\\.\\d+)?)");

    /** Is this reader meant for pages at this address? */
    public abstract boolean handles(URI pageUri);

    /** The product on the page, or empty when this is not a product page or no price can be read. */
    public abstract Optional<PageProduct> read(Document page, URI pageUri);

    // ---------- shared helpers (same rules as BaseAdapter in the extension) ----------

    /** "Rs. 2,999" -> 2999.00 ; null when there is no positive number. */
    protected static BigDecimal parsePrice(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = NUMBER.matcher(text.replaceAll("\\s+", " "));
        if (!matcher.find()) {
            return null;
        }
        try {
            BigDecimal value = new BigDecimal(matcher.group(1).replace(",", ""));
            return value.signum() > 0 ? value.setScale(2, RoundingMode.HALF_UP) : null;
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    /** The schema.org "Product" inside <script type="application/ld+json">, if the page has one. */
    protected static Optional<JsonNode> structuredProduct(Document page) {
        for (Element script : page.select("script[type=application/ld+json]")) {
            JsonNode parsed;
            try {
                parsed = JSON.readTree(script.data());
            } catch (Exception notJson) {
                continue;
            }
            Optional<JsonNode> found = findProduct(parsed);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    private static Optional<JsonNode> findProduct(JsonNode node) {
        if (node == null) {
            return Optional.empty();
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                Optional<JsonNode> found = findProduct(item);
                if (found.isPresent()) {
                    return found;
                }
            }
            return Optional.empty();
        }
        if (node.has("@graph")) {
            return findProduct(node.get("@graph"));
        }
        JsonNode type = node.get("@type");
        boolean isProduct = type != null && (type.asText().equals("Product")
                || (type.isArray() && type.toString().contains("\"Product\"")));
        return isProduct ? Optional.of(node) : Optional.empty();
    }

    /** offers (or the first offer of a list). */
    protected static JsonNode offer(JsonNode product) {
        JsonNode offers = product.get("offers");
        if (offers != null && offers.isArray()) {
            return offers.size() > 0 ? offers.get(0) : null;
        }
        return offers;
    }

    /** offers.price, or offers.lowPrice for a price range. */
    protected static BigDecimal structuredPrice(JsonNode product) {
        JsonNode offer = offer(product);
        if (offer == null) {
            return null;
        }
        JsonNode price = offer.has("price") ? offer.get("price") : offer.get("lowPrice");
        return price == null ? null : parsePrice(price.asText());
    }

    /** Google's StrikethroughPrice / ListPrice in offers.priceSpecification: the "was" price. */
    protected static BigDecimal structuredOriginalPrice(JsonNode product) {
        JsonNode offer = offer(product);
        JsonNode specs = offer == null ? null : offer.get("priceSpecification");
        if (specs == null) {
            return null;
        }
        Iterable<JsonNode> list = specs.isArray() ? specs : java.util.List.of(specs);
        for (JsonNode spec : list) {
            String type = spec.path("priceType").asText("");
            if (type.matches("(?i).*(Strikethrough|ListPrice|SRP|MSRP).*")) {
                BigDecimal value = parsePrice(spec.path("price").asText(null));
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    protected static String structuredCurrency(JsonNode product) {
        JsonNode offer = offer(product);
        return offer == null ? null : offer.path("priceCurrency").asText(null);
    }

    protected static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || value.isContainerNode()) {
            return null;
        }
        String text = value.asText().trim();
        return text.isEmpty() ? null : text;
    }

    protected static String imageOf(JsonNode product) {
        JsonNode image = product.get("image");
        if (image == null) {
            return null;
        }
        if (image.isArray()) {
            image = image.size() > 0 ? image.get(0) : null;
        }
        if (image == null) {
            return null;
        }
        return image.isTextual() ? image.asText() : text(image, "url");
    }

    /** <meta property="..." content="..."> (or name="..."), trimmed; null if missing. */
    protected static String meta(Document page, String property) {
        Element element = page.selectFirst("meta[property=" + property + "], meta[name=" + property + "]");
        if (element == null) {
            return null;
        }
        String content = element.attr("content").trim();
        return content.isEmpty() ? null : content;
    }

    /** Trimmed text of the first element matching the CSS selector; null if missing or empty. */
    protected static String textOf(Document page, String selector) {
        Element element = page.selectFirst(selector);
        if (element == null) {
            return null;
        }
        String text = element.text().trim();
        return text.isEmpty() ? null : text;
    }

    /** A 3-letter code such as PKR, or null. */
    protected static String currencyCode(String value) {
        if (value != null && value.trim().matches("[A-Za-z]{3}")) {
            return value.trim().toUpperCase(Locale.ROOT);
        }
        return null;
    }

    /**
     * Builds the result with the same checks as the extension: a price is required, a "was" price counts only
     * when it is higher than the price, and text is cut to the database limits.
     */
    protected static Optional<PageProduct> product(String sku, String title, String imageUrl, BigDecimal price,
                                                   BigDecimal claimedOriginalPrice, boolean discountBadgeShown,
                                                   String currency) {
        if (sku == null || sku.isBlank() || title == null || title.isBlank() || price == null) {
            return Optional.empty();
        }
        BigDecimal claimed = claimedOriginalPrice != null && claimedOriginalPrice.compareTo(price) > 0
                ? claimedOriginalPrice : null;
        String image = imageUrl == null || imageUrl.isBlank() ? null : cut(imageUrl.trim(), 1000);
        return Optional.of(new PageProduct(cut(sku.trim(), 100), cut(title.trim(), 500), image, price, claimed,
                discountBadgeShown, currencyCode(currency)));
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}
