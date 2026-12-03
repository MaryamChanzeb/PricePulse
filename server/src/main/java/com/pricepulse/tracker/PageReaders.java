package com.pricepulse.tracker;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;
import java.util.Optional;

/**
 * Picks the reader for a page, like content.js picks the adapter: the first reader (by @Order) that handles the
 * address reads it. Spring passes in every @Component that extends ProductPageReader.
 */
@Component
public class PageReaders {

    private final List<ProductPageReader> readers;

    public PageReaders(List<ProductPageReader> readers) {
        this.readers = List.copyOf(readers);
    }

    public Optional<PageProduct> read(FetchedPage page) {
        URI uri = page.uri();
        for (ProductPageReader reader : readers) {
            if (reader.handles(uri)) {
                Document document = Jsoup.parse(page.body(), uri.toString());
                return reader.read(document, uri);
            }
        }
        return Optional.empty();
    }
}
