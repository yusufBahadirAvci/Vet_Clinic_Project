package com.vetclinic.adoption.web;

import java.time.LocalDate;

/** Age filter of the public list: lower bound included, upper bound excluded. */
public enum AgeGroup {
    BABY("Baby (under 1 year)", 0, 1),
    YOUNG("Young (1–3 years)", 1, 3),
    ADULT("Adult (3–8 years)", 3, 8),
    SENIOR("Senior (8+ years)", 8, null);

    private final String label;
    private final int minYears;
    private final Integer maxYears;

    AgeGroup(String label, int minYears, Integer maxYears) {
        this.label = label;
        this.minYears = minYears;
        this.maxYears = maxYears;
    }

    public String getLabel() {
        return label;
    }

    /** Latest birth date in the group (a pet born on this day is exactly {@code minYears} old). */
    public LocalDate bornOnOrBefore(LocalDate today) {
        return today.minusYears(minYears);
    }

    /** Pets of this group were born after this date; null = no upper age limit. */
    public LocalDate bornAfter(LocalDate today) {
        return maxYears == null ? null : today.minusYears(maxYears);
    }
}
