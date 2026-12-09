package com.pricepulse.dto;

import java.math.BigDecimal;

/** Admin, step 1: raise a price before the sale. sku null = every product; price null = the prepared price. */
public record SampleRaiseRequest(String sku, BigDecimal price) {
}
