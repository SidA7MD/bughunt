package app.bughunt.identity.internal;

import app.bughunt.identity.LearnerStats;
import app.bughunt.identity.Role;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/** Response bodies of the Identity operations, named after the contract schemas. */
final class Views {

    private Views() {
    }

    /** RFC 3339 in UTC to the second, as every date of the contract. */
    static String time(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant.truncatedTo(ChronoUnit.SECONDS));
    }

    static AccountSummary summary(Accounts.Account account) {
        return new AccountSummary(account.id(), roles(account), account.suspended() ? "SUSPENDED" : "ACTIVE",
                account.displayName(), account.language());
    }

    static AuthTokens tokens(Sessions.SignedIn signedIn) {
        Sessions.Pair pair = signedIn.pair();
        return new AuthTokens(pair.accessToken(), time(pair.accessTokenExpiresAt()), pair.refreshToken(),
                time(pair.refreshTokenExpiresAt()), summary(signedIn.account()));
    }

    static Me me(Accounts.Account account, LearnerStats.Counts stats) {
        return new Me(account.id(), account.email(), account.displayName(), account.language(), roles(account),
                account.suspended() ? "SUSPENDED" : "ACTIVE",
                new MeStats(stats.huntsPlayed(), stats.mastered(), stats.detectedNotCorrected(), stats.blindSpots()),
                time(account.createdAt()), account.version());
    }

    private static List<String> roles(Accounts.Account account) {
        return account.roles().stream().sorted().map(Role::name).toList();
    }

    record AccountSummary(UUID id, List<String> roles, String status, String displayName, String language) {
    }

    record AuthTokens(String accessToken, String accessTokenExpiresAt, String refreshToken,
            String refreshTokenExpiresAt, AccountSummary account) {
    }

    record MeStats(int huntsPlayed, int mastered, int detectedNotCorrected, int blindSpots) {
    }

    record Me(UUID id, String email, String displayName, String language, List<String> roles, String status,
            MeStats stats, String createdAt, int version) {
    }
}
