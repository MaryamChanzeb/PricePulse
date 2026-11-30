package com.pricepulse.rules;

/** The outcome of the early check: what it thinks and why, in plain words. */
public record EarlyFinding(EarlyAssessment assessment, String reason) {
}
