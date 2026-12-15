package app.bughunt.identity.internal;

import app.bughunt.identity.DisplayNames;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Display names read from {@code identity.accounts}. */
@Service
class JdbcDisplayNames implements DisplayNames {

    private final JdbcClient jdbc;

    JdbcDisplayNames(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<UUID, String> of(Collection<UUID> accountIds) {
        Map<UUID, String> names = new HashMap<>();
        if (accountIds.isEmpty()) {
            return names;
        }
        jdbc.sql("""
                        SELECT id, display_name FROM identity.accounts
                        WHERE id IN (:ids) AND display_name IS NOT NULL
                        """)
                .param("ids", accountIds.stream().distinct().toList())
                .query((rs, row) -> names.put(rs.getObject("id", UUID.class), rs.getString("display_name")))
                .list();
        return names;
    }
}
