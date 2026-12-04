import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.io.*;
import java.util.*;

/** Offline, read-only export of public MOST outcomes; no account/configuration tables are queried. */
class ReviewEvidenceExport {
    static String quote(String value) {
        if (value == null) return "null";
        var out = new StringBuilder("\"");
        for (char c : value.toCharArray()) switch (c) {
            case '"' -> out.append("\\\""); case '\\' -> out.append("\\\\");
            case '\n' -> out.append("\\n"); case '\r' -> out.append("\\r"); case '\t' -> out.append("\\t");
            default -> { if (c < 32) out.append(String.format("\\u%04x", (int)c)); else out.append(c); }
        }
        return out.append('"').toString();
    }
    static String row(ResultSet row) throws SQLException {
        var out = new StringBuilder("{"); var columns = row.getMetaData();
        for (int i = 1; i <= columns.getColumnCount(); i++) {
            if (i > 1) out.append(','); out.append(quote(columns.getColumnLabel(i))).append(':');
            Object value = row.getObject(i);
            out.append(value == null ? "null" : value instanceof Number || value instanceof Boolean ? value.toString() : quote(row.getString(i)));
        }
        return out.append('}').toString();
    }
    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) throw new IllegalArgumentException("Usage: ReviewEvidenceExport.java DATABASE_WITHOUT_MV_DB_SUFFIX OUTPUT_NDJSON [SIMULATION_SAMPLE_IDS_TXT]");
        Path db = Path.of(args[0]).toAbsolutePath().normalize(), output = Path.of(args[1]).toAbsolutePath().normalize();
        if (!Files.isRegularFile(Path.of(db + ".mv.db"))) throw new IllegalArgumentException("Existing evidence database not found");
        String url = "jdbc:h2:file:" + db.toString().replace('\\','/') + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;ACCESS_MODE_DATA=r;IFEXISTS=TRUE;FILE_LOCK=NO;TRACE_LEVEL_FILE=0";
        Files.createDirectories(output.getParent());
        try (var connection = DriverManager.getConnection(url, "sa", ""); var writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            connection.setReadOnly(true);
            boolean openAlex = args.length == 3 && args[2].equals("--openalex");
            boolean projectsPatents = args.length == 3 && args[2].equals("--projects-patents");
            boolean crossref = args.length == 3 && args[2].equals("--crossref-270");
            boolean namedSource = openAlex || projectsPatents || crossref;
            var ids = args.length == 3 && !namedSource ? new TreeSet<>(Files.readAllLines(Path.of(args[2]), StandardCharsets.UTF_8)) : new TreeSet<String>();
            for (String id : ids) if (!id.matches("[0-9a-f-]{36}")) throw new IllegalArgumentException("Sample IDs must be UUIDs");
            if (args.length == 3 && !namedSource && ids.size() != 401) throw new IllegalArgumentException("Expected 401 fixed simulation sample IDs");
            String where = openAlex ? "s.source_name='OpenAlex' AND w.simulated=FALSE" : projectsPatents ? "s.source_name IN ('NSFC Life Sciences Projects','CNIPA Patent Gold Award List') AND w.simulated=FALSE" : crossref ? "s.source_name='Crossref' AND w.simulated=FALSE" : args.length == 2 ? "s.source_name='MOST National Natural Science Awards' AND w.simulated=FALSE" : "s.source_name='\u8bfe\u7a0b\u6a21\u62df\u6570\u636e v1' AND w.simulated=TRUE AND w.id IN ('" + String.join("','", ids) + "')";
            String sql = "SELECT w.id,w.type,w.title,w.date_value AS \"dateValue\",w.date_kind AS \"dateKind\",w.date_precision AS \"datePrecision\",w.year,w.identifier,w.identifier_type AS \"identifierType\",w.authority,w.simulated,w.revision,w.doi,w.venue,w.abstract_text AS \"abstractText\",w.citation_count AS \"citationCount\",w.citation_source AS \"citationSource\",w.oa_status AS \"oaStatus\",w.lifecycle_state AS \"lifecycleState\",w.source_updated_at AS \"sourceUpdatedAt\",w.details_json AS \"detailsJson\",s.source_name AS \"sourceName\",s.source_key AS \"sourceKey\",s.source_url AS \"sourceUrl\",s.checksum,s.raw_json AS \"sourceRawJson\",s.normalized_json AS \"normalizedInputJson\" FROM source_record s JOIN work w ON w.id=s.work_id JOIN source_head h ON h.last_source_id=s.id WHERE " + where + " AND s.accepted=TRUE ORDER BY s.source_key";
            try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql); var people = connection.prepareStatement("SELECT position,scholar_id AS \"scholarId\",name,role,institution_id AS \"institutionId\",raw_affiliations_json AS \"rawAffiliationsJson\" FROM contributor WHERE work_id=? ORDER BY position")) {
                int count = 0;
                while (rows.next()) {
                    String outcome = row(rows); var contributors = new StringBuilder("["); people.setString(1, rows.getString("id"));
                    try (var persons = people.executeQuery()) { boolean first = true; while (persons.next()) { if (!first) contributors.append(','); contributors.append(row(persons)); first = false; } }
                    writer.write(outcome.substring(0, outcome.length()-1) + ",\"contributors\":" + contributors.append(']') + "}\n"); count++;
                }
                System.out.println("Exported public review records: " + count);
                int expected = openAlex ? 4 : projectsPatents ? 145 : crossref ? 270 : args.length == 2 ? 95 : 401;
                if (count != expected) throw new IllegalStateException("Expected " + expected + " public records, got " + count);
            }
        }
    }
}
