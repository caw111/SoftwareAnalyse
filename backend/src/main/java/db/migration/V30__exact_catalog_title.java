package db.migration;

import java.sql.SQLException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V30__exact_catalog_title extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws SQLException {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) return;
        try(var sql=connection.createStatement()) {
            sql.execute("CREATE INDEX work_revision_exact_title_idx ON work_revision (MD5(LOWER(title)))");
            sql.execute("ANALYZE work_revision");
        }
    }
}
