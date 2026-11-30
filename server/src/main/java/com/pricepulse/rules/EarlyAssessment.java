package com.pricepulse.rules;

/** What the early check thinks of a discount before there is enough history for a real verdict (Low confidence). */
public enum EarlyAssessment {
    LOOKS_FAIR,
    LOOKS_SUSPICIOUS,
    NO_DISCOUNT_CLAIMED
}
