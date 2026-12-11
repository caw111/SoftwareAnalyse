package cn.edu.group2.academic;

import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class PaperEnrichmentService {
    private static final int PAGE_SIZE=600;
    private final Db db;
    private final ObjectMapper json;
    private final CatalogReleaseService releases;
    private final TransactionTemplate tx;
    private final boolean enabled;
    private volatile boolean ready;

    PaperEnrichmentService(Db db,ObjectMapper json,CatalogReleaseService releases,PlatformTransactionManager transactions,
                           @Value("${app.demo:true}") boolean demo,@Value("${app.paper-enrichment.enabled:true}") boolean enabled) {
        this.db=db;this.json=json;this.releases=releases;this.enabled=enabled&&!demo;
        tx=new TransactionTemplate(transactions);
        tx.setTimeout(45);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ready() {ready=true;}

    @Scheduled(fixedDelayString="${app.paper-enrichment.poll-ms:1500}")
    public void tick() {
        if(!ready||!enabled) return;
        try {processPage();} catch(RuntimeException ex) {
            LoggerFactory.getLogger(getClass()).warn("Paper enrichment will retry its uncommitted batch",ex);
        }
    }

    private record Cursor(long revision,String id) {}
    private record Candidate(String id,long revision,PaperMetadata.Metadata metadata) {}

    private Cursor cursor() {
        var row=db.one("SELECT work_revision,work_id FROM paper_enrichment_cursor WHERE id=1");
        return new Cursor(((Number)row.get("workRevision")).longValue(),row.get("workId").toString());
    }

    boolean processPage() {
        var cursor=cursor();
        long through=releases.resolve(null);
        var rows=tx.execute(status->db.rows("""
            SELECT page.*, (SELECT s.raw_json FROM source_record s WHERE s.work_id=page.id
                AND s.source_name=page.primary_source_name AND s.accepted AND s.revision<=?
                ORDER BY s.revision DESC,s.id LIMIT 1) AS evidence
            FROM (
                SELECT w.id,w.revision,w.title,w.abstract_text,w.venue,w.primary_source_name
                FROM work_revision w
                WHERE w.revision>=? AND w.revision<=? AND (w.revision>? OR w.id>?)
                    AND NOT w.simulated AND w.type='PAPER' AND w.valid_to IS NULL AND w.lifecycle_state<>'DELETED'
                    AND NOT EXISTS (SELECT 1 FROM work_merge m WHERE m.source_id=w.id AND m.revision<=?)
                ORDER BY w.revision,w.id LIMIT ?
            ) page ORDER BY page.revision,page.id
            """,through,cursor.revision(),through,cursor.revision(),cursor.id(),through,PAGE_SIZE));
        if(rows.isEmpty()) {
            db.update("""
                UPDATE paper_enrichment_cursor SET scanned_catalog_revision=?,updated_at=?
                WHERE id=1 AND work_revision=? AND work_id=?
                    AND (scanned_catalog_revision IS NULL OR scanned_catalog_revision<?)
                """,through,Db.now(),cursor.revision(),cursor.id(),through);
            return false;
        }
        var candidates=rows.stream().map(row->new Candidate(row.get("id").toString(),
            ((Number)row.get("revision")).longValue(),PaperMetadata.classify(row.get("title").toString(),
                row.get("abstractText").toString(),row.get("venue").toString(),Objects.toString(row.get("primarySourceName"),""),
                row.get("evidence")==null?tools.jackson.databind.node.NullNode.getInstance():json.readTree(row.get("evidence").toString())))).toList();
        tx.executeWithoutResult(status->publish(cursor,through,candidates));
        return true;
    }

    private void publish(Cursor cursor,long through,List<Candidate> candidates) {
        long release=db.count("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        if(!cursor().equals(cursor)) return;
        long next=release+1;
        var papers=new ArrayList<Object[]>();
        var themes=new ArrayList<Object[]>();
        var institutions=new ArrayList<Object[]>();
        var fields=new HashSet<String>();
        for(var entry:db.rows("SELECT name FROM paper_enrichment_field")) fields.add(entry.get("name").toString());
        for(var candidate:candidates) {
            var metadata=candidate.metadata();
            papers.add(new Object[]{candidate.id(),candidate.revision(),next,metadata.field(),metadata.fieldSource()});
            if(metadata.field()!=null&&fields.add(metadata.field()))
                db.update("INSERT INTO paper_enrichment_field VALUES(?,?)",metadata.field(),next);
            for(String theme:metadata.themes()) themes.add(new Object[]{candidate.id(),candidate.revision(),theme});
            for(var affiliation:metadata.affiliations()) institutions.add(new Object[]{
                candidate.id(),candidate.revision(),affiliation.key(),affiliation.name(),affiliation.url()});
        }
        db.jdbc.batchUpdate("INSERT INTO paper_enrichment VALUES(?,?,?,?,?)",papers);
        if(!themes.isEmpty()) db.jdbc.batchUpdate("INSERT INTO paper_theme VALUES(?,?,?)",themes);
        if(!institutions.isEmpty()) db.jdbc.batchUpdate("INSERT INTO paper_source_institution VALUES(?,?,?,?,?)",institutions);
        var last=candidates.getLast();
        db.update("""
            UPDATE paper_enrichment_cursor SET work_revision=?,work_id=?,processed=processed+?,
                scanned_catalog_revision=?,updated_at=? WHERE id=1
            """,last.revision(),last.id(),papers.size(),candidates.size()<PAGE_SIZE?Long.valueOf(through):null,Db.now());
        releases.publish(next);
    }

    public Object progress() {
        var result=new LinkedHashMap<>(db.one("""
            SELECT processed,scanned_catalog_revision,updated_at FROM paper_enrichment_cursor WHERE id=1
            """));
        result.put("enabled",enabled);
        return result;
    }
}
