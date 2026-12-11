package app.bughunt.realtime.internal;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

final class Views {

    private Views() {
    }

    /** RFC 3339 in UTC to the second, as every date of the contract. */
    static String time(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }
}
