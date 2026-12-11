package app.bughunt.engine;

import java.util.List;
import java.util.Objects;

/**
 * Everything the student needs for one reply, and nothing personal (docs/05-ai-student-engine.md section 6): no
 * e-mail, name, account, class or other learner's conversation.
 *
 * @param topicName  topic name in the hunt language
 * @param personaName the student's own name
 * @param correcting true once the learner named the belief (hunt status CORRECTING)
 * @param history    completed exchanges of this hunt, oldest first; failed turns excluded
 * @param message    the learner's new message
 */
public record StudentContext(HiddenBelief belief, String topicName, String language, boolean codeSwitching,
        String difficulty, String personaName, boolean correcting, List<Exchange> history, String message) {

    public StudentContext {
        Objects.requireNonNull(belief, "belief");
        history = List.copyOf(history);
        Objects.requireNonNull(message, "message");
    }

    public record Exchange(String learnerMessage, String studentReply) {
    }
}
