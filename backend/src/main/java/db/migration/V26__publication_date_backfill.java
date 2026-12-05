package db.migration;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Locale;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V26__publication_date_backfill extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }

    @Override public void migrate(Context context) throws SQLException {
        var connection = context.getConnection();
        // V3 used an unnamed CHECK. PostgreSQL and H2 assign different constraint names.
        var names = new ArrayList<String>();
        try (var query = connection.prepareStatement("""
            SELECT tc.constraint_name, cc.check_clause FROM information_schema.table_constraints tc
            JOIN information_schema.check_constraints cc ON tc.constraint_schema=cc.constraint_schema AND tc.constraint_name=cc.constraint_name
            WHERE tc.table_schema=? AND tc.table_name='crawl_task' AND tc.constraint_type='CHECK'
            """)) {
            query.setString(1, connection.getSchema());
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    String clause = rows.getString(2).toLowerCase(Locale.ROOT);
                    if (clause.contains("mode") && clause.contains("'bounded'") && clause.contains("'incremental'")) names.add(rows.getString(1));
                }
            }
        }
        if (names.size() != 1) throw new SQLException("Expected one crawl_task.mode constraint, found " + names);
        try (var sql = connection.createStatement()) {
            sql.execute("ALTER TABLE crawl_task DROP CONSTRAINT \"" + names.getFirst().replace("\"", "\"\"") + "\"");
            sql.execute("ALTER TABLE crawl_task ADD CONSTRAINT crawl_task_mode_allowed CHECK (mode IN ('BOUNDED','INCREMENTAL','BACKFILL'))");
            sql.execute("ALTER TABLE crawl_task ADD COLUMN backfill_offset BIGINT NOT NULL DEFAULT 0");
        }
    }
}
