package com.example.bookmyshow.module1.enums;

/** Malaysian-style age ratings. A Java name cannot start with a digit, hence AGE_16 and AGE_18. */
public enum AgeRating {
    U("U", 0),
    P12("P12", 12),
    AGE_16("16", 16),
    AGE_18("18", 18);

    private final String label;
    private final int minimumAge;

    AgeRating(String label, int minimumAge) {
        this.label = label;
        this.minimumAge = minimumAge;
    }

    public String getLabel() {
        return label;
    }

    public int getMinimumAge() {
        return minimumAge;
    }
}
