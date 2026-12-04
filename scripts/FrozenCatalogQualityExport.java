import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Read-only public projection: never opens account, session, source settings or private application tables. */
class FrozenCatalogQualityExport {
    static String quote(String value) {
        if(value==null) return "null";
        var out=new StringBuilder("\"");
        for(char c:value.toCharArray()) switch(c) {
            case '"' -> out.append("\\\""); case '\\' -> out.append("\\\\");
            case '\n' -> out.append("\\n");case '\r' -> out.append("\\r");case '\t' -> out.append("\\t");
            default -> {if(c<32)out.append(String.format("\\u%04x",(int)c));else out.append(c);}
        }
        return out.append('"').toString();
    }
    static String row(ResultSet rows) throws SQLException {
        var out=new StringBuilder("{");var columns=rows.getMetaData();
        for(int i=1;i<=columns.getColumnCount();i++) {
            if(i>1)out.append(',');out.append(quote(columns.getColumnLabel(i))).append(':');Object value=rows.getObject(i);
            out.append(value==null?"null":value instanceof Number||value instanceof Boolean?value.toString():quote(rows.getString(i)));
        }
        return out.append('}').toString();
    }
    static String array(PreparedStatement statement,Object... args) throws SQLException {
        for(int i=0;i<args.length;i++)statement.setObject(i+1,args[i]);var out=new StringBuilder("[");
        try(var rows=statement.executeQuery()) {boolean first=true;while(rows.next()){if(!first)out.append(',');out.append(row(rows));first=false;}}
        return out.append(']').toString();
    }
    public static void main(String[] args) throws Exception {
        if(args.length!=4)throw new IllegalArgumentException("DATABASE.mv.db REVISION real|demo OUTPUT.ndjson");
        Path file=Path.of(args[0]).toAbsolutePath().normalize();long revision=Long.parseLong(args[1]);boolean simulated=args[2].equals("demo");
        if(!Files.isRegularFile(file)||!file.toString().endsWith(".mv.db")||!Set.of("demo","real").contains(args[2]))throw new IllegalArgumentException("Existing frozen database and explicit dataset required");
        String database=file.toString().substring(0,file.toString().length()-6).replace('\\','/');
        String url="jdbc:h2:file:"+database+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;ACCESS_MODE_DATA=r;IFEXISTS=TRUE;FILE_LOCK=NO;TRACE_LEVEL_FILE=0";
        Path output=Path.of(args[3]).toAbsolutePath().normalize();Files.createDirectories(output.getParent());
        try(var connection=DriverManager.getConnection(url,"sa","");var writer=Files.newBufferedWriter(output,StandardCharsets.UTF_8)) {
            connection.setReadOnly(true);long latest;try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT revision FROM catalog_release WHERE id=1")){rows.next();latest=rows.getLong(1);}
            if(revision<0||revision>latest)throw new IllegalArgumentException("Requested revision outside frozen database");
            String sourceColumns="s.id,s.source_name AS \"name\",s.source_key AS \"key\",s.source_url AS \"url\",s.checksum,s.fetched_at AS \"fetchedAt\",s.revision,CHAR_LENGTH(s.raw_json) AS \"rawLength\"";
            try(var works=connection.prepareStatement("SELECT w.id,w.type,w.title,w.date_value AS \"dateValue\",w.date_kind AS \"dateKind\",w.date_precision AS \"datePrecision\",w.year,w.doi,w.identifier,w.identifier_type AS \"identifierType\",w.authority,w.venue,CHAR_LENGTH(w.abstract_text) AS \"abstractLength\",w.citation_count AS \"citationCount\",w.citation_source AS \"citationSource\",w.oa_status AS \"oaStatus\",w.simulated,w.lifecycle_state AS \"lifecycleState\",w.source_updated_at AS \"sourceUpdatedAt\",w.details_json AS \"detailsJson\",w.revision AS \"contentRevision\" FROM work_revision w WHERE w.revision<=? AND (w.valid_to IS NULL OR w.valid_to>?) AND w.simulated=? AND w.lifecycle_state<>'DELETED' AND NOT EXISTS(SELECT 1 FROM work_merge m WHERE m.source_id=w.id AND m.revision<=?) ORDER BY w.id");
                var people=connection.prepareStatement("SELECT position,CASE WHEN name IS NOT NULL AND CHAR_LENGTH(TRIM(name))>0 THEN TRUE ELSE FALSE END AS \"namePresent\",role,scholar_id AS \"scholarId\",institution_id AS \"institutionId\",orcid,raw_affiliations_json AS \"rawAffiliationsJson\" FROM contributor_revision WHERE work_id=? AND revision=? ORDER BY position");
                var institutions=connection.prepareStatement("SELECT institution_id AS id FROM work_institution_revision WHERE work_id=? AND revision=? ORDER BY institution_id");
                var fields=connection.prepareStatement("SELECT field_name AS name FROM work_field_revision WHERE work_id=? AND revision=? ORDER BY field_name");
                var sources=connection.prepareStatement("SELECT "+sourceColumns+" FROM source_record s WHERE s.work_id=? AND s.accepted=TRUE AND s.revision<=? UNION SELECT "+sourceColumns+" FROM work_source_link l JOIN source_record s ON s.id=l.source_id WHERE l.work_id=? AND l.revision<=? AND s.accepted=TRUE AND s.revision<=? ORDER BY 1")) {
                works.setLong(1,revision);works.setLong(2,revision);works.setBoolean(3,simulated);works.setLong(4,revision);int count=0;
                try(var rows=works.executeQuery()) {while(rows.next()) {
                    String id=rows.getString("id"),outcome=row(rows);long content=rows.getLong("contentRevision");
                    writer.write(outcome.substring(0,outcome.length()-1)+",\"revision\":"+revision+",\"contributors\":"+array(people,id,content)+",\"institutions\":"+array(institutions,id,content)+",\"fields\":"+array(fields,id,content)+",\"sources\":"+array(sources,id,revision,id,revision,revision)+"}\n");count++;
                }}
                System.out.println("records="+count+" revision="+revision+" latest="+latest+" dataset="+args[2]);
            }
        }
    }
}
