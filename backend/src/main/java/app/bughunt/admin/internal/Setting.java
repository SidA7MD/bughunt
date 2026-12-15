package app.bughunt.admin.internal;

import app.bughunt.admin.GameSettings;
import java.util.function.ToIntFunction;

/**
 * S-01 to S-09: the field of the {@code Settings} schema, the key of {@code admin.settings} and the bounds of
 * docs/modules/admin.md section 2 (the database checks the same bounds).
 */
enum Setting {
    TURN_LIMIT("turnLimit", "S-01", 5, 100, GameSettings::turnLimit),
    DIAGNOSIS_ATTEMPT_LIMIT("diagnosisAttemptLimit", "S-02", 1, 10, GameSettings::diagnosisAttemptLimit),
    HINT_LIMIT("hintLimit", "S-03", 0, 3, GameSettings::hintLimit),
    INACTIVITY_EXPIRY_MINUTES("inactivityExpiryMinutes", "S-04", 10, 10080, GameSettings::inactivityExpiryMinutes),
    DAILY_HUNT_QUOTA("dailyHuntQuota", "S-05", 1, 100, GameSettings::dailyHuntQuota),
    HINT_PENALTY_POINTS("hintPenaltyPoints", "S-06", 0, 100, GameSettings::hintPenaltyPoints),
    DAILY_TURN_QUOTA("dailyTurnQuota", "S-07", 10, 2000, GameSettings::dailyTurnQuota),
    CLASS_MEMBER_LIMIT("classMemberLimit", "S-08", 1, 10000, GameSettings::classMemberLimit),
    MAX_ACTIVE_HUNTS("maxActiveHunts", "S-09", 1, 10, GameSettings::maxActiveHunts);

    private final String field;
    private final String key;
    private final int min;
    private final int max;
    private final ToIntFunction<GameSettings> read;

    Setting(String field, String key, int min, int max, ToIntFunction<GameSettings> read) {
        this.field = field;
        this.key = key;
        this.min = min;
        this.max = max;
        this.read = read;
    }

    String field() {
        return field;
    }

    String key() {
        return key;
    }

    boolean allows(long value) {
        return value >= min && value <= max;
    }

    int of(GameSettings settings) {
        return read.applyAsInt(settings);
    }

    static Setting byField(String field) {
        for (Setting setting : values()) {
            if (setting.field.equals(field)) {
                return setting;
            }
        }
        return null;
    }
}
