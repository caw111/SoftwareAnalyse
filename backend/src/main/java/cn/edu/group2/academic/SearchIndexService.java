package cn.edu.group2.academic;

import java.util.*;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Order(0)
public class SearchIndexService implements ApplicationRunner {
    public static final String RULE_VERSION="weighted-bm25-v1";
    private final Db db;
    private final TransactionTemplate tx;
    private final AdvancedSearchIndex advanced;
    private final CatalogReleaseService releases;
    private record CorpusScope(long revision,boolean simulated) {}
    private record CorpusSize(double documents,double averageLength) {}
    private final Cache<CorpusScope,CorpusSize> corpusSizes=Caffeine.newBuilder().maximumSize(32).build();
    public SearchIndexService(Db db,PlatformTransactionManager manager,AdvancedSearchIndex advanced,CatalogReleaseService releases) {this.db=db;this.tx=new TransactionTemplate(manager);this.advanced=advanced;this.releases=releases;}
    /** Caller holds publication lock and transaction: a failed index never publishes new metadata. */
    public void index(String workId,long revision) {
        var row=db.one("SELECT * FROM work_revision WHERE id=? AND revision=?",workId,revision);
        var tf=new TreeMap<String,Double>();var textTerms=new HashSet<String>();
        add(tf,textTerms,Objects.toString(row.get("title"),""),4,true);
        add(tf,textTerms,Objects.toString(row.get("abstractText"),""),1,true);
        add(tf,textTerms,Objects.toString(row.get("venue"),""),2,false);
        add(tf,textTerms,Objects.toString(row.get("doi"),"")+" "+Objects.toString(row.get("identifier"),""),6,false);
        for(var person:db.rows("SELECT name FROM contributor_revision WHERE work_id=? AND revision=?",workId,revision)) add(tf,textTerms,person.get("name").toString(),2.5,false);
        for(var field:db.rows("SELECT field_name FROM work_field_revision WHERE work_id=? AND revision=?",workId,revision)) add(tf,textTerms,field.get("fieldName").toString(),2,false);
        double length=Math.max(1,tf.values().stream().mapToDouble(Double::doubleValue).sum());
        db.update("DELETE FROM search_term WHERE work_id=? AND revision=?",workId,revision);
        db.update("DELETE FROM search_document WHERE work_id=? AND revision=?",workId,revision);
        db.update("""
            INSERT INTO search_document(work_id,revision,token_count,text_present,rule_version,simulated,searchable,valid_to)
            VALUES(?,?,?,?,?,?,?,?)
            """,workId,revision,length,!textTerms.isEmpty(),RULE_VERSION+"/"+SearchTerms.VERSION,
            row.get("simulated"),!"DELETED".equals(row.get("lifecycleState")),row.get("validTo"));
        // JDBC batching bounds round-trips; all postings remain in the caller's transaction.
        var batch=tf.entrySet().stream().map(e->new Object[]{workId,revision,e.getKey(),e.getValue(),textTerms.contains(e.getKey())&&SearchTerms.isHotspot(e.getKey())}).toList();
        db.jdbc.batchUpdate("INSERT INTO search_term VALUES(?,?,?,?,?)",batch);
        advanced.index(workId,revision);
    }
    private static void add(Map<String,Double> tf,Set<String> textTerms,String value,double weight,boolean text) {
        for(String term:SearchTerms.tokens(value)) {tf.merge(term,weight,Double::sum);if(text)textTerms.add(term);}
    }
    @Override public void run(ApplicationArguments arguments) {
        // Migrated installations get a bounded, restartable index rebuild before readiness.
        while(Boolean.TRUE.equals(tx.execute(status->{
            db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
            long floor=releases.firstAvailableRevision();
            var missing=db.rows("SELECT w.id,w.revision FROM work_revision w WHERE (w.valid_to IS NULL OR w.valid_to>?) AND NOT EXISTS(SELECT 1 FROM search_document d WHERE d.work_id=w.id AND d.revision=w.revision) ORDER BY w.revision,w.id LIMIT 100",floor);
            for(var row:missing) index(row.get("id").toString(),((Number)row.get("revision")).longValue());
            return !missing.isEmpty();
        }))) { /* Each committed batch can be resumed by another replica. */ }
        // Filter projections have an independent version; existing text documents must not hide a missing projection.
        while(Boolean.TRUE.equals(tx.execute(status->{
            db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
            long floor=releases.firstAvailableRevision();
            var missing=db.rows("SELECT w.id,w.revision FROM work_revision w WHERE (w.valid_to IS NULL OR w.valid_to>?) AND NOT EXISTS(SELECT 1 FROM work_search_projection p WHERE p.work_id=w.id AND p.revision=w.revision AND p.rule_version=?) ORDER BY w.revision,w.id LIMIT 100",floor,AdvancedSearchIndex.RULE_VERSION);
            for(var row:missing) advanced.index(row.get("id").toString(),((Number)row.get("revision")).longValue());
            return !missing.isEmpty();
        }))) { /* Each projection batch and completion marker commit together. */ }
    }
    public record Ranking(String sql,List<Object> args) {}
    public Ranking ranking(long revision,boolean simulated,List<String> terms,boolean allTerms) {
        String marks=String.join(",",Collections.nCopies(terms.size(),"?"));
        String visible="d.revision<=? AND (d.valid_to IS NULL OR d.valid_to>?) AND d.simulated=? AND d.searchable AND NOT EXISTS(SELECT 1 FROM work_merge m WHERE m.source_id=d.work_id AND m.revision<=?)";
        var scope=List.<Object>of(revision,revision,simulated,revision);
        var population=corpusSizes.get(new CorpusScope(revision,simulated),ignored->{
            var row=db.one("SELECT COUNT(*) AS n,COALESCE(AVG(d.token_count),1) AS avg_length FROM search_document d WHERE "+visible,scope.toArray());
            return new CorpusSize(((Number)row.get("n")).doubleValue(),((Number)row.get("avgLength")).doubleValue());
        });
        var frequencyArgs=new ArrayList<Object>(terms);frequencyArgs.addAll(scope);
        var frequency=new HashMap<String,Long>();
        for(var row:db.rows("SELECT t.term,COUNT(*) AS df FROM search_term t WHERE t.term IN ("+marks+") AND EXISTS(SELECT 1 FROM search_document d WHERE d.work_id=t.work_id AND d.revision=t.revision AND "+visible+") GROUP BY t.term",frequencyArgs.toArray())) {
            frequency.put(row.get("term").toString(),((Number)row.get("df")).longValue());
        }
        // Compute full-corpus statistics once; H2 otherwise re-expands the grouped CTE per result row.
        double n=population.documents();var cases=new ArrayList<String>();var args=new ArrayList<Object>();
        for(String term:terms) {
            double df=frequency.getOrDefault(term,0L);
            cases.add("WHEN ? THEN CAST(? AS DOUBLE PRECISION)");
            args.add(term);
            args.add(Math.log(1.0+(n-df+0.5)/(df+0.5)));
        }
        String sql="""
            SELECT SUM((CASE t.term %s END)*(t.weighted_tf*2.2)
                /(t.weighted_tf+1.2*(0.25+0.75*d.token_count/CAST(? AS DOUBLE PRECISION))))
            FROM search_term t JOIN search_document d ON d.work_id=t.work_id AND d.revision=t.revision
            WHERE t.work_id=w.id AND t.revision=w.revision AND t.term IN (%s)
            """.formatted(String.join(" ",cases),marks);
        args.add(population.averageLength());
        args.addAll(terms);
        if(allTerms) {sql+=" HAVING COUNT(*)=?";args.add(terms.size());}
        return new Ranking(sql,args);
    }
}
