package app.bughunt.admin;

/** Current values of S-01 to S-09, named as the {@code Settings} schema of the contract names them. */
public record GameSettings(
        int turnLimit,
        int diagnosisAttemptLimit,
        int hintLimit,
        int inactivityExpiryMinutes,
        int dailyHuntQuota,
        int hintPenaltyPoints,
        int dailyTurnQuota,
        int classMemberLimit,
        int maxActiveHunts) {
}
