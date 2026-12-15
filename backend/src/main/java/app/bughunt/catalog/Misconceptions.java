package app.bughunt.catalog;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Public interface of the Catalog module for playing hunts (docs/05-ai-student-engine.md section 9).
 *
 * <p>The content returned here is the hidden misconception: the Game module keeps it on the server and passes it to
 * the Engine, and shows it to a learner only after resolution (BR-02).
 */
public interface Misconceptions {

    /**
     * Ids of the PUBLISHED misconceptions for an active topic, a language and a difficulty. Empty when the topic is
     * unknown or inactive, or when none is published.
     */
    List<UUID> drawable(UUID topicId, String language, String difficulty);

    /** Full content, hints included; empty when the id is unknown. */
    Optional<Misconception> find(UUID misconceptionId);

    /** Topic references for hunt responses, active or not: a hunt outlives the deactivation of its topic. */
    Map<UUID, TopicSummary> topics(Collection<UUID> topicIds);

    /**
     * Title, topic and tags of misconceptions already met, for the learner report: never the belief or its fix.
     * Unknown ids are absent from the map.
     */
    Map<UUID, Summary> summaries(Collection<UUID> misconceptionIds);

    /**
     * {@code correctConception} and {@code whyTempting} are null only on an incomplete draft, which is never played: it
     * is not drawn, and a trial hunt needs it complete. {@code authorId} is null for curated seeds.
     */
    record Misconception(UUID id, UUID topicId, String language, String difficulty, String title, String wrongBelief,
            String correctConception, String whyTempting, List<String> symptoms, List<String> conceptTags,
            String sourceKind, String courseLabel, List<Hint> hints, String status, UUID authorId) {

        public Misconception {
            symptoms = List.copyOf(symptoms);
            conceptTags = List.copyOf(conceptTags);
            hints = List.copyOf(hints);
        }
    }

    record Hint(int level, String text) {
    }

    record Summary(UUID id, UUID topicId, String title, List<String> conceptTags) {

        public Summary {
            conceptTags = List.copyOf(conceptTags);
        }
    }

    /** {@code TopicSummary} of the contract. */
    record TopicSummary(UUID id, UUID subjectId, LocalizedText names) {
    }

    /** {@code LocalizedText} of the contract. */
    record LocalizedText(String ar, String fr, String en) {
    }
}
