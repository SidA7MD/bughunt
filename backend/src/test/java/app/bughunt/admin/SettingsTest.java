package app.bughunt.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.bughunt.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** S-01 to S-09 live in the settings table with the defaults and bounds of docs/modules/admin.md section 2. */
@IntegrationTest
class SettingsTest {

    @Autowired
    private Settings settings;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void starts_with_the_documented_defaults() {
        assertThat(settings.current()).isEqualTo(new GameSettings(20, 3, 3, 60, 10, 10, 200, 200, 3));
    }

    @Test
    void refuses_a_value_outside_its_bounds_in_the_database() {
        assertThatThrownBy(() -> jdbc.sql("UPDATE admin.settings SET value = 101 WHERE key = 'S-01'").update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE admin.settings SET value = 4 WHERE key = 'S-03'").update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO admin.settings (key, value) VALUES ('S-10', 1)").update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
