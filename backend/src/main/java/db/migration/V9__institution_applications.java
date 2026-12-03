package db.migration;

import java.sql.*;
import java.util.*;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V9__institution_applications extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 1; }
    @Override public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        var constraints = new ArrayList<String>();
        // V1 used an unnamed CHECK: H2 and PostgreSQL generate different constraint names.
        try (var query = connection.prepareStatement("""
            SELECT tc.constraint_name,cc.check_clause FROM information_schema.table_constraints tc
            JOIN information_schema.check_constraints cc ON tc.constraint_schema=cc.constraint_schema AND tc.constraint_name=cc.constraint_name
            WHERE tc.table_schema=? AND tc.table_name='claim' AND tc.constraint_type='CHECK'
            """)) {
            query.setString(1, connection.getSchema());
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    String clause=rows.getString(2).toLowerCase(Locale.ROOT);
                    // PostgreSQL also exposes the column's NOT NULL as a CHECK in information_schema.
                    if (clause.contains("kind") && clause.contains("'identity'") && clause.contains("'outcome'")) constraints.add(rows.getString(1));
                }
            }
        }
        if (constraints.size() != 1) throw new SQLException("Expected one allowed-kind CHECK in schema " + connection.getSchema() + ", found " + constraints);
        try (var sql = connection.createStatement()) {
            sql.execute("ALTER TABLE claim DROP CONSTRAINT \"" + constraints.getFirst().replace("\"", "\"\"") + "\"");
            sql.execute("ALTER TABLE claim ADD CONSTRAINT claim_kind_allowed CHECK (kind IN ('IDENTITY','PORTAL','OUTCOME','REVOKE','INSTITUTION'))");
            sql.execute("CREATE TABLE institution_registry_lock (id INTEGER PRIMARY KEY)");
            sql.execute("INSERT INTO institution_registry_lock VALUES(1)");
            sql.execute("""
                CREATE TABLE institution_application (
                  claim_id VARCHAR(36) PRIMARY KEY REFERENCES claim(id),
                  name VARCHAR(200) NOT NULL, english_name VARCHAR(200) NOT NULL, country VARCHAR(100) NOT NULL,
                  website VARCHAR(2048) NOT NULL, email_domain VARCHAR(253) NOT NULL, ror_id VARCHAR(9) NOT NULL,
                  approved_institution_id VARCHAR(80) REFERENCES institution(id)
                )
                """);
            sql.execute("""
                CREATE TABLE institution_profile (
                  institution_id VARCHAR(80) PRIMARY KEY REFERENCES institution(id),
                  english_name VARCHAR(200) NOT NULL, country VARCHAR(100) NOT NULL,
                  website VARCHAR(2048) NOT NULL, website_domain VARCHAR(253) NOT NULL,
                  email_domain VARCHAR(253) NOT NULL, ror_id VARCHAR(9) NOT NULL
                )
                """);
        }
    }
}
