package com.pricepulse.dto;

import java.time.LocalDate;
import java.util.List;

/** The Sample Store now. version changes whenever an admin changes the store, so open shop pages know when to reload. */
public record SampleStoreResponse(String name, String version, Sale sale, List<SampleProductResponse> products) {

    /** The banner of the sale; null when nothing is on sale. */
    public record Sale(String label, LocalDate date) {
    }
}
