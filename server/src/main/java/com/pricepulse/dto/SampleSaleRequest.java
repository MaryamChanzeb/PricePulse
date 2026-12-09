package com.pricepulse.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Admin, step 2: announce the sale. sku null = every product; price null = the prepared sale price.
 * genuine: a real markdown from the regular price; otherwise the raised price is crossed out (a fake discount).
 * raiseFirst: do step 1 as well, for a one-click run.
 */
public record SampleSaleRequest(String sku, String label, LocalDate date, boolean genuine, BigDecimal price,
                                boolean raiseFirst) {
}
