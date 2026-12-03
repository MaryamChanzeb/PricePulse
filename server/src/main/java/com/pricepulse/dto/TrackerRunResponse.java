package com.pricepulse.dto;

import java.util.List;

/**
 * Result of one run of the automatic tracker (POST /api/admin/tracker/run, and the server log every 6 hours).
 * problems: up to 20 short reasons, such as "Smart Watch X2: The site answered HTTP 403".
 */
public record TrackerRunResponse(boolean started, int pagesChecked, int pricesRecorded, int pricesFlagged,
                                 int unchanged, int notReadable, int failed, List<String> problems) {

    /** Another run is still going: this one did nothing. */
    public static TrackerRunResponse alreadyRunning() {
        return new TrackerRunResponse(false, 0, 0, 0, 0, 0, 0, List.of("The tracker is already running"));
    }
}
