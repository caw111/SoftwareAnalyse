package db.migration;

import java.sql.SQLException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V33__catalog_venue_lookup extends BaseJavaMigration {
    @Override public Integer getChecksum() {return 1;}
    @Override public void migrate(Context context) throws SQLException {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) return;
        try(var ddl=connection.createStatement()) {
            ddl.execute("CREATE INDEX work_search_value_exact_venue_idx ON work_search_value(value_key,work_id,revision) WHERE field_name='venue'");
            ddl.execute("ANALYZE work_search_value");
        }
    }
}
