package app.bughunt.platform.ratelimit;

import java.util.Objects;
import java.util.regex.Pattern;

/** A named quota per window, as announced in {@code RateLimit-Policy}. */
record RateLimitPolicy(String name, int quota, int windowSeconds) {

    private static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9-]{0,31}$");

    RateLimitPolicy {
        Objects.requireNonNull(name, "name");
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Policy name must match " + NAME);
        }
        if (quota < 1 || windowSeconds < 1) {
            throw new IllegalArgumentException("Quota and window must be positive");
        }
    }
}
