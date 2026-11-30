package com.pricepulse.dto;

import com.pricepulse.model.Store;

/** A supported store as JSON (wireframe Screen 5: "Daraz | daraz.pk | PKR | Enabled"). */
public record StoreResponse(Long id, String name, String domain, String currency, boolean supported, long products) {

    public static StoreResponse from(Store store, long products) {
        return new StoreResponse(store.getId(), store.getName(), store.getDomain(), store.getCurrency(),
                store.isSupported(), products);
    }
}
