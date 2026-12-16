package db.migration;

import java.sql.SQLException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V56__search_progress_and_visibility extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws SQLException {
        var connection = context.getConnection();
        try (var ddl = connection.createStatement()) {
            ddl.execute("""
                CREATE TABLE search_concept_cursor (
                    model VARCHAR(48) PRIMARY KEY,
                    revision BIGINT NOT NULL,
                    work_id VARCHAR(36) NOT NULL
                )
                """);
            if ("PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) {
                // Only these documents can invalidate a real posting at or after its revision.
                ddl.execute("""
                    CREATE INDEX search_document_exceptions_idx ON search_document (work_id,revision)
                    INCLUDE (simulated,searchable,valid_to)
                    WHERE simulated OR NOT searchable OR valid_to IS NOT NULL
                    """);
            }
        }
    }
}
