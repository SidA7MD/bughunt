package app.bughunt.admin.internal;

import app.bughunt.admin.GameSettings;
import app.bughunt.admin.Settings;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Reads S-01 to S-09 from {@code admin.settings} on every call: a change applies at once to new hunts. */
@Service
class JdbcSettings implements Settings {

    private final JdbcClient jdbc;

    JdbcSettings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public GameSettings current() {
        Map<String, Integer> values = jdbc.sql("SELECT key, value FROM admin.settings")
                .query((rs, row) -> Map.entry(rs.getString("key"), rs.getInt("value")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return new GameSettings(
                required(values, "S-01"),
                required(values, "S-02"),
                required(values, "S-03"),
                required(values, "S-04"),
                required(values, "S-05"),
                required(values, "S-06"),
                required(values, "S-07"),
                required(values, "S-08"),
                required(values, "S-09"));
    }

    private static int required(Map<String, Integer> values, String key) {
        Integer value = values.get(key);
        if (value == null) {
            throw new IllegalStateException("Setting missing from admin.settings: " + key);
        }
        return value;
    }
}
