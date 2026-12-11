package app.bughunt.engine;

import java.util.List;
import java.util.Objects;

/** The misconception as the engine uses it: the secret the leak guard protects (ADR 0002). */
public record HiddenBelief(String title, String wrongBelief, String correctConception, String whyTempting,
        List<String> symptoms) {

    public HiddenBelief {
        Objects.requireNonNull(wrongBelief, "wrongBelief");
        Objects.requireNonNull(correctConception, "correctConception");
        Objects.requireNonNull(whyTempting, "whyTempting");
        symptoms = List.copyOf(symptoms);
    }
}
