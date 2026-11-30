package com.pricepulse.dto;

import com.pricepulse.model.Verdict;

import java.util.List;
import java.util.Map;

/** FR-39: number of observations and verdicts per store, plus two totals for the admin panel. */
public record AdminSummaryResponse(long shoppers, long flaggedWaiting, List<StoreSummary> stores) {

    public record StoreSummary(Long storeId, String name, String domain, boolean supported,
                               long products, long observations, Map<Verdict, Long> verdicts) {
    }
}
