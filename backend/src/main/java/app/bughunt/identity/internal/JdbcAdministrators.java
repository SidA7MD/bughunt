package app.bughunt.identity.internal;

import app.bughunt.identity.Administrators;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Active ADMIN accounts, read from {@code identity.accounts}. */
@Service
class JdbcAdministrators implements Administrators {

    private final JdbcClient jdbc;

    JdbcAdministrators(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<UUID> active() {
        return jdbc.sql("""
                        SELECT id FROM identity.accounts
                        WHERE 'ADMIN' = ANY (roles) AND status = 'ACTIVE'
                        ORDER BY id
                        """)
                .query(UUID.class)
                .list();
    }
}
