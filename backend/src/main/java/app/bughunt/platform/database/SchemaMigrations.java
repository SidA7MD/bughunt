package app.bughunt.platform.database;

import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One schema per module, one migration sequence per schema (docs/08-data-model.md): each schema has its own
 * Flyway history table and its migrations in {@code db/migration/<schema>}.
 *
 * <p>Runs once every bean exists and before the web server or any scheduled task starts, so no request ever
 * sees a schema that is not migrated. Migrations are additive only.
 */
@Component
class SchemaMigrations implements SmartInitializingSingleton {

    private final DataSource dataSource;
    private final List<String> schemas;

    SchemaMigrations(DataSource dataSource, @Value("${bughunt.database.schemas}") List<String> schemas) {
        this.dataSource = dataSource;
        this.schemas = List.copyOf(schemas);
    }

    @Override
    public void afterSingletonsInstantiated() {
        for (String schema : schemas) {
            Flyway.configure()
                    .dataSource(dataSource)
                    .schemas(schema)
                    .createSchemas(true)
                    .locations("classpath:db/migration/" + schema)
                    .failOnMissingLocations(true)
                    .load()
                    .migrate();
        }
    }
}
