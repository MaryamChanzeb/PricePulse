package com.pricepulse.rules;

import java.util.List;

/** The confidence of a verdict and the signals behind it, in plain words (shown under the verdict). */
public record ConfidenceFinding(ConfidenceLevel level, List<String> signals) {

    public ConfidenceFinding {
        signals = List.copyOf(signals);
    }
}
