package com.group6.bms.module1.internal;

import java.time.LocalDateTime;

/** A movie with its review totals. The age rating is null if the movie has none. */
record Movie(int id, String name, Genre genre, Language language, double startingRating, int durationMinutes,
             AgeRating ageRating, LocalDateTime releaseDate, LocalDateTime showingUntil,
             int reviewCount, int scoreSum) {

    /** The starting rating counts as this many votes. */
    private static final int STARTING_VOTES = 5;
    private static final double DEFAULT_STARTING_RATING = 6.0;

    enum Genre { COMEDY, ROMANTIC, THRILLER, ACTION, SCIFICTION, HORROR, ANIMATED, ANIME, CRIMINAL, DOCUMENTARY }

    enum Language { ENGLISH, HINDI, PUNJABI, TELUGU, MALLAYALAM, TAMIL, MARATHI, BHOJPURI, KANNADA }

    /** Worked out from the movie's dates, never stored. */
    enum ReleaseStatus { COMING_SOON, NOW_SHOWING, ENDED }

    /** Malaysian-style age ratings. A Java name cannot start with a digit, hence AGE_16 and AGE_18. */
    enum AgeRating {
        U("U", 0), P12("P12", 12), AGE_16("16", 16), AGE_18("18", 18);

        final String label;
        final int minimumAge;

        AgeRating(String label, int minimumAge) {
            this.label = label;
            this.minimumAge = minimumAge;
        }
    }

    /** (5 x starting rating + sum of scores) / (5 + number of reviews), so one extreme score cannot swing it. */
    double rating() {
        double starting = startingRating > 0 ? startingRating : DEFAULT_STARTING_RATING;
        return (STARTING_VOTES * starting + scoreSum) / (STARTING_VOTES + reviewCount);
    }

    ReleaseStatus statusAt(LocalDateTime now) {
        if (now.isBefore(releaseDate)) {
            return ReleaseStatus.COMING_SOON;
        }
        return now.isAfter(showingUntil) ? ReleaseStatus.ENDED : ReleaseStatus.NOW_SHOWING;
    }
}
