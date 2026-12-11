package app.bughunt.game.internal;

import java.util.Optional;

/** Score of a hunt, {@code scoringVersion} 1 (docs/modules/hunts.md section 5). Computed once, at resolution. */
final class Scoring {

    static final int VERSION = 1;

    private Scoring() {
    }

    /**
     * @param matchedAttempt attempt number of the MATCH, empty if the belief was never named
     * @param solved         the hunt ends SOLVED
     * @param hintsRevealed  hints taken during the hunt
     * @param hintPenalty    points per hint, fixed at creation (S-06)
     * @param turnsLeft      turn budget left at resolution
     */
    static Score score(Optional<Integer> matchedAttempt, boolean solved, int hintsRevealed, int hintPenalty,
            int turnsLeft) {
        int find = matchedAttempt.map(Scoring::findPoints).orElse(0);
        int fix = solved ? 50 : 0;
        int penalty = hintsRevealed * hintPenalty;
        int efficiency = solved ? 2 * turnsLeft : 0;
        return new Score(VERSION, Math.max(0, find + fix - penalty + efficiency), find, fix, penalty, efficiency);
    }

    private static int findPoints(int attempt) {
        return switch (attempt) {
            case 1 -> 100;
            case 2 -> 80;
            case 3 -> 60;
            default -> 50;
        };
    }

    /** {@code HuntScore} of the contract. */
    record Score(int scoringVersion, int points, int findPoints, int fixPoints, int hintPenalty, int efficiencyBonus) {
    }
}
