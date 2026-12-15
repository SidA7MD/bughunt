package app.bughunt.game;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.support.Api;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.ScriptedLlm;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * The phase 3 exit criterion on BR-02 (docs/modules/hunts.md section 7): over random hunts driven into every state
 * before resolution, no response body, error body or signal carries any text of the misconception (title, belief,
 * correct conception, why tempting, symptoms, hints not yet revealed).
 *
 * <p>A hint the learner paid for is shown by design (BR-08): its text leaves the secret list once revealed, and it is
 * itself checked against the other texts, so an authored hint that stated the belief would fail here.
 *
 * <p>The student is scripted to draft the belief itself, word for word, whenever the leak guard is set to block: the
 * blocked draft must never surface either. Seeded, so a failure replays.
 */
@IntegrationTest
class LeakPropertyTest {

    private static final long SEED = 20261211L;
    private static final int HUNTS = 12;
    private static final int MAX_STEPS = 7;
    /** Topic and difficulty pairs that have a published misconception in each language (seed V4). */
    private static final List<String[]> PLAYABLE = List.of(
            new String[] {"0194b1c2-2c31-7e50-8b03-c3d4e5f60701", "EASY"},
            new String[] {"0194b1c2-2c32-7e50-8b03-c3d4e5f60702", "MEDIUM"},
            new String[] {"0194b1c2-2c33-7e50-8b03-c3d4e5f60703", "HARD"},
            new String[] {"0194b1c2-2c35-7e50-8b03-c3d4e5f60705", "MEDIUM"},
            new String[] {"0194b1c2-2c36-7e50-8b03-c3d4e5f60706", "HARD"},
            new String[] {"0194b1c2-2c37-7e50-8b03-c3d4e5f60707", "EASY"},
            new String[] {"0194b1c2-2c39-7e50-8b03-c3d4e5f60709", "EASY"},
            new String[] {"0194b1c2-2c39-7e50-8b03-c3d4e5f60709", "MEDIUM"},
            new String[] {"0194b1c2-2c3b-7e50-8b03-c3d4e5f6070b", "HARD"});
    private static final List<String> LANGUAGES = List.of("ar", "fr", "en");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ScriptedLlm llm;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void setUp() {
        llm.reset();
    }

    @Test
    void no_state_before_resolution_reveals_the_misconception() throws Exception {
        Random random = new Random(SEED);
        for (int h = 0; h < HUNTS; h++) {
            llm.reset();
            Hunting learner = new Hunting(mvc, new Api(mvc).signIn().accessToken());
            String[] playable = PLAYABLE.get(random.nextInt(PLAYABLE.size()));
            String language = LANGUAGES.get(random.nextInt(LANGUAGES.size()));
            MvcResult created = learner.createHunt(Hunting.huntBody(playable[0], language, playable[1]));
            assertThat(created.getResponse().getStatus()).isEqualTo(201);
            String id = Api.json(created.getResponse().getContentAsString()).get("id").asString();
            List<String> secrets = secrets(id);
            List<String> bodies = new ArrayList<>(List.of(created.getResponse().getContentAsString()));
            List<String> diagnosisPaths = new ArrayList<>();
            int steps = 1 + random.nextInt(MAX_STEPS);
            for (int s = 0; s < steps; s++) {
                step(random.nextInt(9), learner, id, secrets, bodies, diagnosisPaths);
                JsonNode hunt = learner.hunt(id);
                assertThat(hunt.get("status").asString()).isIn("ACTIVE", "CORRECTING");
                collect(learner, id, diagnosisPaths, bodies);
                List<String> hidden = new ArrayList<>(secrets);
                hunt.get("hints").forEach(hint -> hidden.remove(hint.get("text").asString()));
                assertNoSecret(bodies, hidden, "hunt " + h + " after step " + s);
            }
        }
    }

    private void step(int kind, Hunting learner, String id, List<String> secrets, List<String> bodies,
            List<String> diagnosisPaths) throws Exception {
        JsonNode hunt = learner.hunt(id);
        long version = hunt.get("version").asLong();
        boolean active = "ACTIVE".equals(hunt.get("status").asString());
        int attempts = hunt.get("diagnosisAttemptsUsed").asInt();
        switch (kind) {
            case 0 -> learner.playTurn(id, "If you had to predict the result, what would you say?");
            case 1 -> {
                llm.failEverything();
                learner.playTurn(id, "Explain your reasoning, please");
                llm.reset();
            }
            case 2 -> {
                // The draft states the belief word for word; the guard blocks it twice.
                llm.student(call -> ScriptedLlm.studentJson(secrets.get(1), "CONFIDENT", true));
                llm.guard(call -> "{\"leak\":true}");
                learner.playTurn(id, "Say what you really think");
                llm.reset();
            }
            case 3 -> {
                if (active && attempts < 2) {
                    llm.verdict("PARTIAL", "RIGHT_AREA_WRONG_BELIEF");
                    diagnosisPaths.add(location(learner.diagnosis(id, version, "The student confuses two ideas")));
                    learner.awaitDone(diagnosisPaths.getLast());
                    llm.reset();
                }
            }
            case 4 -> {
                if (active) {
                    llm.verdict("MATCH", "CORRECT");
                    diagnosisPaths.add(location(learner.diagnosis(id, version, "The student holds the hidden belief")));
                    learner.awaitDone(diagnosisPaths.getLast());
                    llm.reset();
                }
            }
            case 5 -> {
                bodies.add(learner.turn(id, version + 7, "Stale screen").getResponse().getContentAsString());
                bodies.add(learner.diagnosis(id, version + 7, "Stale screen diagnosis").getResponse()
                        .getContentAsString());
            }
            case 6 -> {
                llm.hold();
                try {
                    MvcResult accepted = learner.turn(id, version, "A question while busy");
                    bodies.add(accepted.getResponse().getContentAsString());
                    bodies.add(learner.turn(id, version, "Another one").getResponse().getContentAsString());
                    bodies.add(learner.diagnosis(id, version, "A guess while busy").getResponse()
                            .getContentAsString());
                    collect(learner, id, diagnosisPaths, bodies);
                    llm.open();
                    learner.awaitDone(location(accepted));
                } finally {
                    llm.open();
                    llm.reset();
                }
            }
            case 7 -> {
                bodies.add(learner.hint(id, version).getResponse().getContentAsString());
                bodies.add(learner.hint(id, version).getResponse().getContentAsString());
            }
            default -> {
                if (active && attempts < 2) {
                    llm.diagnosisJudge(call -> "not json");
                    diagnosisPaths.add(location(learner.diagnosis(id, version, "The student believes something")));
                    learner.awaitDone(diagnosisPaths.getLast());
                    llm.reset();
                }
            }
        }
    }

    private void collect(Hunting learner, String id, List<String> diagnosisPaths, List<String> bodies)
            throws Exception {
        bodies.add(learner.read("/v1/hunts/" + id).getResponse().getContentAsString());
        bodies.add(learner.read("/v1/hunts").getResponse().getContentAsString());
        String turns = learner.read("/v1/hunts/" + id + "/turns?limit=50").getResponse().getContentAsString();
        bodies.add(turns);
        for (JsonNode turn : Api.json(turns).get("items")) {
            bodies.add(learner.read("/v1/hunts/" + id + "/turns/" + turn.get("id").asString()).getResponse()
                    .getContentAsString());
        }
        for (String path : diagnosisPaths) {
            bodies.add(learner.read(path).getResponse().getContentAsString());
        }
        bodies.add(learner.read("/v1/sync?since=0").getResponse().getContentAsString());
    }

    /** Every text of the hunt's misconception, in its language. */
    private List<String> secrets(String huntId) {
        List<String> secrets = new ArrayList<>(jdbc.sql("""
                        SELECT m.title, m.wrong_belief, m.correct_conception, m.why_tempting
                        FROM catalog.misconceptions m JOIN game.hunts h ON h.misconception_id = m.id
                        WHERE h.id = :id::uuid
                        """)
                .param("id", huntId)
                .query((rs, row) -> List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .single());
        secrets.addAll(jdbc.sql("""
                        SELECT unnest(m.symptoms) FROM catalog.misconceptions m JOIN game.hunts h
                        ON h.misconception_id = m.id WHERE h.id = :id::uuid
                        """)
                .param("id", huntId).query(String.class).list());
        secrets.addAll(jdbc.sql("""
                        SELECT x.text FROM catalog.misconception_hints x JOIN game.hunts h
                        ON h.misconception_id = x.misconception_id WHERE h.id = :id::uuid
                        """)
                .param("id", huntId).query(String.class).list());
        return secrets;
    }

    private static void assertNoSecret(List<String> bodies, List<String> secrets, String where) {
        for (String body : bodies) {
            List<String> texts = new ArrayList<>();
            texts(Api.json(body), texts);
            for (String text : texts) {
                for (String secret : secrets) {
                    assertThat(text.toLowerCase(Locale.ROOT)).as(where)
                            .doesNotContain(secret.toLowerCase(Locale.ROOT));
                }
            }
        }
    }

    /** Every string value and property name of a JSON document. */
    private static void texts(JsonNode node, List<String> out) {
        if (node.isString()) {
            out.add(node.asString());
        }
        for (String name : node.propertyNames()) {
            out.add(name);
            texts(node.get(name), out);
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                texts(item, out);
            }
        }
    }

    private static String location(MvcResult result) {
        assertThat(result.getResponse().getStatus()).isEqualTo(202);
        return result.getResponse().getHeader("Location");
    }
}
