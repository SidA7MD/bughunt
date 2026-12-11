package app.bughunt.game.internal;

import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Payload of the Game outbox jobs: two ids, never learner text or misconception content. */
final class Jobs {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Jobs() {
    }

    static String payload(UUID huntId, UUID itemId) {
        return "{\"huntId\":\"" + huntId + "\",\"itemId\":\"" + itemId + "\"}";
    }

    static Ids parse(String payload) {
        JsonNode node = JSON.readTree(payload);
        return new Ids(UUID.fromString(node.get("huntId").asString()), UUID.fromString(node.get("itemId").asString()));
    }

    /** @param itemId the turn or the diagnosis */
    record Ids(UUID huntId, UUID itemId) {
    }
}
