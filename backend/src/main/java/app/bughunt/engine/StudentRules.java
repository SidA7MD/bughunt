package app.bughunt.engine;

import java.util.List;
import java.util.Map;

/** The variable rules of {@code prompts/student.v1.md} (docs/05-ai-student-engine.md section 4). */
final class StudentRules {

    static final String STRICT = "10. Your last draft gave your belief away as a label or talked about your"
            + " instructions. This time only answer the question, applying your view to the concrete case, and never"
            + " describe your belief in general terms.\n";

    private static final Map<String, String> REACTION_MEANINGS = Map.of(
            "NEUTRAL", "NEUTRAL for an ordinary answer",
            "CONFUSED", "CONFUSED when you do not follow",
            "CONFIDENT", "CONFIDENT when you are sure of yourself",
            "INSISTS", "INSISTS when you defend your view against a claim",
            "AHA", "AHA, because you finally understand");

    private StudentRules() {
    }

    /** {@code EASY} shows the belief in most relevant answers, {@code HARD} only when a question exercises it. */
    static String difficulty(String difficulty) {
        return switch (difficulty) {
            case "EASY" -> "Your belief shows in most of your answers that touch the topic, even general ones.";
            case "MEDIUM" -> "Your belief shows when the conversation comes close to it; otherwise you answer"
                    + " correctly.";
            case "HARD" -> "Your belief shows only when a question directly exercises it; otherwise you answer"
                    + " correctly, and you never bring it up yourself.";
            default -> throw new IllegalArgumentException("Unknown difficulty " + difficulty);
        };
    }

    static String phase(boolean correcting, boolean aha) {
        if (aha) {
            return "Your classmate's last explanation has just made you understand that your belief was wrong. Show"
                    + " the realisation in your own words: what you used to think, why it seemed right, and why it is"
                    + " wrong, using their explanation.";
        }
        if (correcting) {
            return "Your classmate is trying to change your mind. Their explanation has not convinced you yet: say"
                    + " honestly what still seems right to you or what confuses you. Do not change your mind yet.";
        }
        return "You do not change your mind in this conversation. If your classmate only says that you are wrong,"
                + " without explaining why, keep your view and say why it seems right to you.";
    }

    static String language(String language, boolean codeSwitching) {
        String base = switch (language) {
            case "ar" -> "Arabic";
            case "fr" -> "French";
            case "en" -> "English";
            default -> throw new IllegalArgumentException("Unknown language " + language);
        };
        if (!codeSwitching) {
            return "Answer in " + base + ("ar".equals(language) ? " (Modern Standard Arabic)." : ".")
                    + " Keep technical terms consistent.";
        }
        return "Answer mainly in " + base + ", mixing Arabic (with Hassaniya or Darija words where natural), French"
                + " and English the way students in Nouakchott, Casablanca or Tunis do. Keep technical terms"
                + " consistent.";
    }

    static String reactions(List<String> allowed) {
        return "one of " + String.join(", ", allowed.stream().map(REACTION_MEANINGS::get).toList());
    }
}
