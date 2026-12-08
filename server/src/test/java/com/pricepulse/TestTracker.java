package com.pricepulse;

import com.pricepulse.tracker.TrackerConfig;

import java.util.List;

/** The tracker settings of application.properties, with no pause between pages so tests run fast. */
public final class TestTracker {

    private TestTracker() {
    }

    public static TrackerConfig defaults() {
        return new TrackerConfig(true, 100, 3, 60, 5, 20, 0, 10, 3072, "PricePulse/1.0 (test)",
                List.of("localhost:8080"), true, 20, true, "https://web.archive.org", 60, 5);
    }
}
