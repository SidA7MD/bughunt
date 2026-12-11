package app.bughunt.game.internal;

import static org.assertj.core.api.Assertions.assertThat;

import app.bughunt.support.Api;
import app.bughunt.support.Hunting;
import app.bughunt.support.IntegrationTest;
import app.bughunt.support.MutableClock;
import app.bughunt.support.ScriptedLlm;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

/** Inactivity expiry, S-04 (system design section 6.5), tested by moving the clock. */
@IntegrationTest
@Import(MutableClock.Config.class)
class HuntExpiryTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private MutableClock clock;

    @Autowired
    private ScriptedLlm llm;

    @Autowired
    private Expiry expiry;

    @Autowired
    private JdbcClient jdbc;

    private Api api;

    @BeforeEach
    void setUp() {
        llm.reset();
        api = new Api(mvc);
    }

    @Test
    void a_hunt_past_its_deadline_is_expired_before_any_action() throws Exception {
        String email = Api.newEmail();
        UUID device = UUID.randomUUID();
        Hunting learner = new Hunting(mvc, api.signIn(email, device).accessToken());
        JsonNode hunt = learner.newHunt();
        String id = hunt.get("id").asString();

        clock.advance(Duration.ofMinutes(61));
        learner = new Hunting(mvc, api.signIn(email, device).accessToken());

        Hunting.assertCode(learner.turn(id, hunt.get("version").asLong(), "Still there?"), 409,
                "HUNT_NOT_ACTIVE");
        JsonNode expired = learner.hunt(id);
        assertThat(expired.get("status").asString()).isEqualTo("EXPIRED");
        assertThat(expired.get("outcome").asString()).isEqualTo("MISSED");
        assertThat(expired.get("expiresAt").isNull()).isTrue();
        assertThat(expired.get("misconception").isNull()).isFalse();
        JsonNode sync = Api.json(learner.read("/v1/sync?since=0").getResponse().getContentAsString());
        assertThat(sync.get("events").toString()).contains("hunt.expired").contains("report.updated");
    }

    @Test
    void activity_moves_the_deadline_and_the_task_expires_forgotten_hunts() throws Exception {
        String email = Api.newEmail();
        UUID device = UUID.randomUUID();
        Hunting learner = new Hunting(mvc, api.signIn(email, device).accessToken());
        String id = learner.newHunt().get("id").asString();

        clock.advance(Duration.ofMinutes(50));
        learner = new Hunting(mvc, api.signIn(email, device).accessToken());
        learner.playTurn(id, "Hello again");
        clock.advance(Duration.ofMinutes(50));
        expiry.expireForgottenHunts();
        learner = new Hunting(mvc, api.signIn(email, device).accessToken());
        assertThat(learner.hunt(id).get("status").asString()).isEqualTo("ACTIVE");

        clock.advance(Duration.ofMinutes(11));
        expiry.expireForgottenHunts();

        assertThat(jdbc.sql("SELECT status FROM game.hunts WHERE id = :id::uuid").param("id", id)
                .query(String.class).single()).isEqualTo("EXPIRED");
    }
}
