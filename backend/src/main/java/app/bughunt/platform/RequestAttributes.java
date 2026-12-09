package app.bughunt.platform;

/** Request attributes shared between modules without a dependency between them. */
public final class RequestAttributes {

    /**
     * Account id of an authenticated request, set by Identity before the rate limit runs, so authenticated calls are
     * counted per account (docs/01-conventions.md section 10) and anonymous ones per client address.
     */
    public static final String RATE_LIMIT_ACCOUNT = RequestAttributes.class.getName() + ".rateLimitAccount";

    private RequestAttributes() {
    }
}
