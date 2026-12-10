package db.migration;

import java.sql.SQLException;
import cn.edu.group2.academic.PaperAccessService;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import tools.jackson.databind.ObjectMapper;

public class V32__open_fulltext_projection extends BaseJavaMigration {
    @Override public Integer getChecksum() {return 1;}

    @Override public void migrate(Context context) throws SQLException {
        var connection=context.getConnection();
        try(var ddl=connection.createStatement()) {
            ddl.execute("ALTER TABLE work_revision ADD COLUMN oa_fulltext BOOLEAN NOT NULL DEFAULT FALSE");
        }
        // PostgreSQL uses the V35 predicate index, so old revisions need no row updates.
        if("PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) return;
        var json=new ObjectMapper();
        try(var read=connection.prepareStatement("SELECT id,revision,details_json FROM work_revision WHERE type='PAPER' AND oa_status='OPEN'");
            var write=connection.prepareStatement("UPDATE work_revision SET oa_fulltext=TRUE WHERE id=? AND revision=?")) {
            read.setFetchSize(512);
            try(var rows=read.executeQuery()) {
                int pending=0;
                while(rows.next()) {
                    if(!PaperAccessService.hasDirectFullText(json.readTree(rows.getString(3)))) continue;
                    write.setString(1,rows.getString(1));write.setLong(2,rows.getLong(2));write.addBatch();
                    if(++pending==512) {write.executeBatch();pending=0;}
                }
                if(pending>0) write.executeBatch();
            }
        }
        try(var ddl=connection.createStatement()) {
            ddl.execute("CREATE INDEX work_revision_open_fulltext_idx ON work_revision (oa_fulltext,simulated,revision,valid_to)");
        }
    }
}
