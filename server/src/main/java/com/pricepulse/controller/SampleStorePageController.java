package com.pricepulse.controller;

import com.pricepulse.dto.SampleProductResponse;
import com.pricepulse.dto.SampleStoreResponse;
import com.pricepulse.service.SampleStoreCatalog;
import com.pricepulse.service.SampleStoreFront;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The shop pages of the Sample Store, made on the server with the prices of this moment. They use the same marks as the
 * other Sample Store pages (data-product-sku, .price-now, .price-was), so the extension and the tracker read them
 * like any shop. live.js reloads an open page when an admin changes the store.
 */
@RestController
public class SampleStorePageController {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final SampleStoreFront front;

    public SampleStorePageController(SampleStoreFront front) {
        this.front = front;
    }

    @GetMapping(SampleStoreCatalog.PATH)
    public ResponseEntity<String> shop() {
        SampleStoreResponse store = front.show();
        StringBuilder cards = new StringBuilder();
        for (SampleProductResponse product : store.products()) {
            cards.append(card(product));
        }
        return html(page(store, "Men's clothing and footwear", """
                <section class="hero"><h1>Made for every day. Cut for every occasion.</h1>
                <p>Shoes, kurtas and shirts for men, delivered across Pakistan.</p></section>
                <main class="shop"><h2>New season</h2><ul class="grid">%s</ul></main>""".formatted(cards)));
    }

    @GetMapping(SampleStoreCatalog.PATH + "{sku}.html")
    public ResponseEntity<String> product(@PathVariable("sku") String sku) {
        SampleStoreResponse store = front.show();
        SampleProductResponse product = store.products().stream()
                .filter(each -> each.sku().equals(sku)).findFirst().orElse(null);
        if (product == null) {
            return ResponseEntity.notFound().build();
        }
        String sale = product.wasPrice() == null ? "" : """
                <span class="price-was">%s</span> <span class="discount-badge">-%d%%</span>"""
                .formatted(rupees(product.wasPrice()), product.percentOff());
        String sizes = product.category().equals("Footwear")
                ? "<span>40</span><span>41</span><span>42</span><span>43</span><span>44</span>"
                : "<span>S</span><span>M</span><span>L</span><span>XL</span>";
        return html(page(store, product.title(), """
                <main class="product" data-product-sku="%s">
                  <div class="picture"><img src="%s" data-fallback="%s" alt="%s" width="600" height="600"></div>
                  <div class="info"><p class="category">%s</p><h1 class="product-title">%s</h1>
                    <div class="price-box"><span class="price-now">%s</span> %s</div>
                    <p>%s</p><p class="sizes">%s</p>
                    <button type="button" class="cart" disabled>Add to cart</button>
                    <p class="small">Cash on delivery. 7-day exchange.</p></div>
                </main>""".formatted(escape(product.sku()), escape(product.image()), escape(product.fallbackImage()), escape(product.title()),
                escape(product.category()), escape(product.title()), rupees(product.price()), sale,
                escape(product.description()), sizes)));
    }

    private static String card(SampleProductResponse product) {
        String was = product.wasPrice() == null ? "" : "<s class=\"card-was\">" + rupees(product.wasPrice()) + "</s>";
        String flag = product.percentOff() == null ? ""
                : "<span class=\"flag\">Sale -" + product.percentOff() + "%</span>";
        return """
                <li class="card"><a class="card-image" href="%1$s"><img src="%2$s" data-fallback="%8$s" alt="%3$s" width="600" height="600" loading="lazy">%4$s</a>
                <a class="card-title" href="%1$s">%3$s</a><span class="category">%5$s</span>
                <div class="card-prices"><span class="card-price">%6$s</span> %7$s</div></li>
                """.formatted(escape(product.page()), escape(product.image()), escape(product.title()), flag,
                escape(product.category()), rupees(product.price()), was, escape(product.fallbackImage()));
    }

    private static String page(SampleStoreResponse store, String title, String body) {
        String banner = store.sale() == null ? "" : """
                <div class="sale-banner" role="status"><strong>%s</strong><span>%s</span></div>"""
                .formatted(escape(store.sale().label()), DAY.format(store.sale().date()));
        return """
                <!DOCTYPE html>
                <html lang="en"><head><meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <title>%1$s - Zaydan Men &amp; Footwear</title><link rel="stylesheet" href="%2$szaydan.css"></head>
                <body data-version="%3$s">
                <div class="sample-note">SAMPLE STORE for testing Price Pulse. Not a real shop; prices and history are SAMPLE DATA.</div>
                %4$s
                <header class="top"><a class="brand" href="%2$s">ZAYDAN <small>Men &amp; Footwear</small></a></header>
                %5$s
                <footer>Zaydan is a made-up brand of the Price Pulse project. Product photos: Unsplash (Unsplash License).</footer>
                <script src="%2$slive.js"></script></body></html>
                """.formatted(escape(title), SampleStoreCatalog.PATH, escape(store.version()), banner, body);
    }

    private static ResponseEntity<String> html(String page) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8)).body(page);
    }

    private static String rupees(BigDecimal amount) {
        return "Rs. " + new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.ENGLISH)).format(amount);
    }

    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text);
    }
}
