package db.migration;

import java.sql.SQLException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V27__catalog_search_indexes extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws SQLException {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) return;
        try(var sql=connection.createStatement()) {
            sql.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");
            sql.execute("""
                CREATE INDEX work_revision_topic_title_idx ON work_revision
                USING gin (LOWER(REPLACE(title,'-',' ')) gin_trgm_ops) WHERE type='PAPER'
                """);
            sql.execute("CREATE INDEX work_revision_normalized_doi_idx ON work_revision (LOWER(COALESCE(doi,'')))");
            sql.execute("CREATE INDEX work_revision_normalized_identifier_idx ON work_revision (LOWER(COALESCE(identifier,'')))");
            sql.execute("ANALYZE work_revision");
        }
    }
}
