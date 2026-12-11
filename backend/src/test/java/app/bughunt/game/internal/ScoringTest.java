package app.bughunt.game.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** docs/modules/hunts.md section 5, table-driven over attempts, hints and turns left. */
class ScoringTest {

    @ParameterizedTest(name = "attempt {0}, solved {1}, hints {2} x {3}, turns left {4} -> {5}")
    @CsvSource({
            // attempt (0 = never), solved, hints, penalty, turnsLeft, points, find, fix, hintPenalty, efficiency
            "1, true,  0, 10, 10, 170, 100, 50,  0, 20",
            "2, true,  1, 10, 0,  120, 80,  50, 10, 0",
            "3, false, 0, 10, 5,  60,  60,  0,   0, 0",
            "4, true,  0, 10, 2,  104, 50,  50,  0, 4",
            "7, false, 0, 10, 0,  50,  50,  0,   0, 0",
            "0, false, 3, 10, 0,  0,   0,   0,  30, 0",
            "1, false, 3, 50, 0,  0,   100, 0, 150, 0"
    })
    void scores_by_the_documented_formula(int attempt, boolean solved, int hints, int penalty, int turnsLeft,
            int points, int find, int fix, int hintPenalty, int efficiency) {
        Scoring.Score score = Scoring.score(attempt == 0 ? Optional.empty() : Optional.of(attempt), solved, hints,
                penalty, turnsLeft);

        assertThat(score).isEqualTo(new Scoring.Score(1, points, find, fix, hintPenalty, efficiency));
    }
}
