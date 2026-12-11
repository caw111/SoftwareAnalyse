package db.migration;

import java.sql.SQLException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V38__catalog_browse_indexes extends BaseJavaMigration {
    @Override public Integer getChecksum() {return 1;}

    @Override public void migrate(Context context) throws SQLException {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) return;
        try(var ddl=connection.createStatement()) {
            ddl.execute("""
                CREATE INDEX work_revision_browse_scope_idx ON work_revision (simulated,type,year,revision)
                INCLUDE (id,valid_to,citation_count,oa_status,date_value,created_at,lifecycle_state) WHERE lifecycle_state<>'DELETED'
                """);
            ddl.execute("""
                CREATE INDEX work_revision_recent_idx ON work_revision (simulated,created_at DESC,id)
                INCLUDE (revision,type,year,lifecycle_state) WHERE valid_to IS NULL AND lifecycle_state<>'DELETED'
                """);
        }
    }
}
