package app.bughunt.admin.internal;

import app.bughunt.admin.GameSettings;
import app.bughunt.admin.Settings;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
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
        return revision().values();
    }

    /**
     * The values with their revision, read at once: the highest row version and the latest change. An update gives
     * every row it changes the next version, so the revision grows with each change.
     */
    Revision revision() {
        List<Row> rows = jdbc.sql("SELECT key, value, version, updated_at FROM admin.settings")
                .query((rs, row) -> new Row(rs.getString("key"), rs.getInt("value"), rs.getLong("version"),
                        rs.getTimestamp("updated_at").toInstant()))
                .list();
        Map<String, Integer> values = rows.stream().collect(Collectors.toMap(Row::key, Row::value));
        GameSettings settings = new GameSettings(
                required(values, "S-01"),
                required(values, "S-02"),
                required(values, "S-03"),
                required(values, "S-04"),
                required(values, "S-05"),
                required(values, "S-06"),
                required(values, "S-07"),
                required(values, "S-08"),
                required(values, "S-09"));
        return new Revision(settings, rows.stream().mapToLong(Row::version).max().orElseThrow(),
                rows.stream().map(Row::updatedAt).max(Comparator.naturalOrder()).orElseThrow());
    }

    record Revision(GameSettings values, long version, Instant updatedAt) {
    }

    private record Row(String key, int value, long version, Instant updatedAt) {
    }

    private static int required(Map<String, Integer> values, String key) {
        Integer value = values.get(key);
        if (value == null) {
            throw new IllegalStateException("Setting missing from admin.settings: " + key);
        }
        return value;
    }
}
