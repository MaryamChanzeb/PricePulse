package com.pricepulse.tracker;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** The server-side readers find the same values as the extension's adapters, and nothing when unsure. */
class PageReadersTest {

    private final PageReaders readers = new PageReaders(List.of(
            new DarazPageReader(), new SampleStorePageReader(), new StructuredDataPageReader()));

    private Optional<PageProduct> read(String url, String html) {
        return readers.read(new FetchedPage(URI.create(url), "text/html", html));
    }

    @Test
    void structuredProductDataWithAStrikethroughPriceIsRead() {
        String html = """
                <html><head><script type="application/ld+json">
                {"@context":"https://schema.org","@graph":[{"@type":"WebPage"},
                 {"@type":"Product","name":"Lawn Suit 3pc","sku":"LS-301","image":["https://shop.pk/a.jpg"],
                  "offers":{"@type":"Offer","price":"4,990","priceCurrency":"PKR",
                   "priceSpecification":{"@type":"UnitPriceSpecification","priceType":"https://schema.org/StrikethroughPrice","price":"6990"}}}]}
                </script></head><body><h1>Lawn Suit</h1></body></html>
                """;

        PageProduct product = read("https://shop.pk/products/lawn-suit", html).orElseThrow();

        assertThat(product.sku()).isEqualTo("LS-301");
        assertThat(product.title()).isEqualTo("Lawn Suit 3pc");
        assertThat(product.price()).isEqualByComparingTo("4990");
        assertThat(product.claimedOriginalPrice()).isEqualByComparingTo("6990");
        assertThat(product.discountBadgeShown()).isTrue();
        assertThat(product.currency()).isEqualTo("PKR");
        assertThat(product.imageUrl()).isEqualTo("https://shop.pk/a.jpg");
    }

    @Test
    void microdataAndACrossedOutPriceNextToItAreRead() {
        String html = """
                <html><body><h1 itemprop="name">Desk Lamp</h1>
                <div class="box"><div class="prices"><span itemprop="price" content="1500">Rs 1,500</span>
                <del>Rs 2,000</del></div></div>
                <div class="related"><del>Rs 99,999</del></div></body></html>
                """;

        PageProduct product = read("https://lamps.pk/item/desk-lamp/", html).orElseThrow();

        assertThat(product.price()).isEqualByComparingTo("1500");
        assertThat(product.claimedOriginalPrice()).isEqualByComparingTo("2000"); // not the related product's price
        assertThat(product.sku()).isEqualTo("page:/item/desk-lamp"); // no product code: the address, as in GenericAdapter
    }

    @Test
    void aPageWithoutProductDataGivesNothingInsteadOfAGuess() {
        String html = "<html><body><h1>Summer Sale</h1><p class='price'>Rs 2,999</p></body></html>";

        assertThat(read("https://shop.pk/sale", html)).isEmpty();
    }

    @Test
    void aWasPriceThatIsNotHigherIsNotADiscountClaim() {
        String html = """
                <script type="application/ld+json">{"@type":"Product","name":"Mug","sku":"M1",
                 "offers":{"price":"500","priceSpecification":{"priceType":"ListPrice","price":"500"}}}</script>
                """;

        PageProduct product = read("https://shop.pk/products/mug", html).orElseThrow();

        assertThat(product.claimedOriginalPrice()).isNull();
        assertThat(product.discountBadgeShown()).isFalse();
    }

    @Test
    void sampleStorePagesAreReadLikeTheSampleStoreAdapter() {
        String html = """
                <main class="product" data-product-sku="speaker-mini"><h1 class="product-title">Bluetooth Speaker Mini</h1>
                <div class="price-box"><span class="price-now">Rs. 2,999</span><span class="price-was">Rs. 7,999</span>
                <span class="discount-badge">-63%</span></div></main>
                """;

        PageProduct product = read("http://localhost:8080/sample-store/speaker-mini.html", html).orElseThrow();

        assertThat(product.sku()).isEqualTo("speaker-mini");
        assertThat(product.price()).isEqualByComparingTo(new BigDecimal("2999"));
        assertThat(product.claimedOriginalPrice()).isEqualByComparingTo(new BigDecimal("7999"));
        assertThat(product.discountBadgeShown()).isTrue();
        assertThat(read("http://localhost:8080/sample-store/index.html", "<h1>Sample Store</h1>")).isEmpty();
    }

    @Test
    void darazTakesTheProductCodeFromTheAddressLikeTheExtension() {
        String html = """
                <script type="application/ld+json">{"@type":"Product","name":"Haier 20L Oven","sku":"other",
                 "offers":{"price":"25999"}}</script>
                """;

        PageProduct product = read("https://www.daraz.pk/products/haier-20l-i1969609715-s14056026528.html", html)
                .orElseThrow();

        assertThat(product.sku()).isEqualTo("1969609715-14056026528");
        assertThat(product.price()).isEqualByComparingTo("25999");
        assertThat(read("https://www.daraz.pk/products/haier-20l-i1969609715-s14056026528.html",
                "<html><body>price built by JavaScript</body></html>")).isEmpty();
    }

    private static final String OUTFITTERS_STYLE = "<script type=\"application/ld+json\">{\"@type\":\"Product\",\"name\":\"Perfume\","
            + "\"offers\":{\"price\":\"3490\",\"priceCurrency\":\"PKR\"}}</script><h1>Perfume</h1>";

    @Test
    void theWasPriceIsReadBesideTheSameSalePrice() {
        PageProduct product = read("https://shop.pk/products/perfume", OUTFITTERS_STYLE
                + "<div class='price'><span><s class='price-item'>PKR 4,990</s></span><span>PKR 3,490</span><span>-30%</span></div>").orElseThrow();

        assertThat(product.claimedOriginalPrice()).isEqualByComparingTo("4990");
        assertThat(product.discountBadgeShown()).isTrue();
    }

    @Test
    void anotherProductsWasPriceIsNotTaken() {
        PageProduct product = read("https://shop.pk/products/perfume", OUTFITTERS_STYLE
                + "<div class='price'>PKR 3,490</div>"
                + "<div class='price'><s>PKR 9,990</s> PKR 7,990</div>"
                + "<div class='product-card'><s>PKR 5,990</s> PKR 3,490</div>").orElseThrow();

        assertThat(product.claimedOriginalPrice()).isNull();
    }
}
