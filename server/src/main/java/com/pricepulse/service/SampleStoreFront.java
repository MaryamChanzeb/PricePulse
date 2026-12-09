package com.pricepulse.service;

import com.pricepulse.dto.SampleProductResponse;
import com.pricepulse.dto.SampleRaiseRequest;
import com.pricepulse.dto.SampleSaleRequest;
import com.pricepulse.dto.SampleStoreResponse;
import com.pricepulse.exception.ValidationException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * The Sample Store as its pages show it. Open pages ask every few seconds, so the answer is kept in memory and read from
 * the database again only after an admin's change, or after 30 seconds (a shopper's visit can add to the history).
 * The sale's name and date are kept in memory too: after a server restart a running sale keeps its prices and is simply
 * called "Sale".
 */
@Service
public class SampleStoreFront {

    static final String DEFAULT_LABEL = "12.12 Mega Sale";
    private static final int MAX_LABEL = 60;
    private static final Duration KEEP = Duration.ofSeconds(30);
    private static final ZoneId ZONE = ZoneId.of("Asia/Karachi");

    private final SampleStoreService store;

    // all guarded by "this"
    private SampleStoreResponse shown;
    private Instant loadedAt;
    private SampleStoreResponse.Sale sale;
    private long version = System.currentTimeMillis();

    public SampleStoreFront(SampleStoreService store) {
        this.store = store;
    }

    public synchronized SampleStoreResponse show() {
        if (shown == null || loadedAt.plus(KEEP).isBefore(Instant.now())) {
            List<SampleProductResponse> products = store.load();
            boolean onSale = products.stream().anyMatch(product -> product.stage().equals(SampleStoreService.SALE));
            SampleStoreResponse.Sale banner = null;
            if (onSale) {
                banner = sale != null ? sale : new SampleStoreResponse.Sale("Sale", LocalDate.now(ZONE));
            }
            shown = new SampleStoreResponse(SampleStoreCatalog.STORE_NAME, String.valueOf(version), banner, products);
            loadedAt = Instant.now();
        }
        return shown;
    }

    /** Step 1. */
    public synchronized SampleStoreResponse raise(SampleRaiseRequest request) {
        store.raise(request.sku(), request.price(), Instant.now());
        return changed();
    }

    /** Step 2, or both steps in one click (raiseFirst; a genuine sale has no rise before it). */
    public synchronized SampleStoreResponse startSale(SampleSaleRequest request) {
        String label = request.label() == null || request.label().isBlank() ? DEFAULT_LABEL : request.label().trim();
        if (label.length() > MAX_LABEL) {
            throw new ValidationException("The sale name can have at most " + MAX_LABEL + " characters");
        }
        store.startSale(request.sku(), request.genuine(), request.price(), request.raiseFirst() && !request.genuine(),
                Instant.now());
        sale = new SampleStoreResponse.Sale(label, request.date() == null ? LocalDate.now(ZONE) : request.date());
        return changed();
    }

    public synchronized SampleStoreResponse reset() {
        store.reset(Instant.now());
        sale = null;
        return changed();
    }

    /** The change is committed: read the store again and tell open pages to reload. */
    private SampleStoreResponse changed() {
        version++;
        shown = null;
        return show();
    }
}
