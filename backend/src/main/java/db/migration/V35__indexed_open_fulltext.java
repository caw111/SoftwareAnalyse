package db.migration;

import java.sql.SQLException;
import cn.edu.group2.academic.PaperAccessService;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V35__indexed_open_fulltext extends BaseJavaMigration {
    @Override public Integer getChecksum() {return 1;}
    @Override public void migrate(Context context) throws SQLException {
        var connection=context.getConnection();
        if(!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) return;
        try(var ddl=connection.createStatement()) {
            ddl.execute("CREATE INDEX work_revision_direct_fulltext_idx ON work_revision (simulated,revision,valid_to) WHERE "+PaperAccessService.postgresFulltextPredicate(""));
        }
    }
}
