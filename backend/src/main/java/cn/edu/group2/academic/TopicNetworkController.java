package cn.edu.group2.academic;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.*;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** A relationship is supported by papers carrying both published theme annotations. */
@RestController
@RequestMapping("/api/topic-network")
@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ, timeout=35)
public class TopicNetworkController {
    private final Db db;
    private final CatalogReleaseService releases;
    private record Scope(String dataset, long revision) {}
    private final Cache<Scope,Map<String,Object>> graphs = Caffeine.newBuilder()
        .maximumSize(16).expireAfterWrite(Duration.ofMinutes(10)).build();
    private static final int PAGE_SIZE = 8;

    TopicNetworkController(Db db, CatalogReleaseService releases) {
        this.db = db;
        this.releases = releases;
    }

    private Scope scope(String dataset, Long revision) {
        if (!Set.of("real","demo").contains(dataset)) throw ApiException.bad("数据目录无效");
        return new Scope(dataset,releases.resolve(revision));
    }

    // Counts and supporting papers must use the same catalog, publication and merge boundaries.
    private static final String VISIBLE = """
        FROM paper_theme a
        JOIN paper_enrichment p ON p.work_id=a.work_id AND p.work_revision=a.work_revision
        JOIN work_revision w ON w.id=a.work_id AND w.revision=a.work_revision
        WHERE w.simulated=? AND w.type='PAPER' AND w.lifecycle_state NOT IN ('DELETED','RETRACTED')
          AND w.revision<=? AND (w.valid_to IS NULL OR w.valid_to>?) AND p.published_revision<=?
          AND NOT EXISTS(SELECT 1 FROM work_merge m WHERE m.source_id=w.id AND m.revision<=?)
        """;

    private List<Object> parameters(Scope scope) {
        long v=scope.revision();
        return new ArrayList<>(List.of(scope.dataset().equals("demo"),v,v,v,v));
    }

    @GetMapping
    public Map<String,Object> network(@RequestParam(defaultValue="real") String dataset,
                                      @RequestParam(required=false) Long revision) {
        // Always check retention before consulting the cache.
        return graphs.get(scope(dataset,revision),this::aggregate);
    }

    private Map<String,Object> aggregate(Scope scope) {
        var pairs = db.rows("""
            SELECT visible.theme AS topic, b.theme AS related, COUNT(*) AS papers
            FROM (SELECT a.work_id,a.work_revision,a.theme
            """ + VISIBLE + """
            ) visible JOIN paper_theme b ON visible.work_id=b.work_id AND visible.work_revision=b.work_revision
              AND visible.theme<=b.theme
            GROUP BY visible.theme,b.theme ORDER BY papers DESC,visible.theme,b.theme
            """,parameters(scope).toArray());
        var nodes=new ArrayList<Map<String,Object>>();
        var edges=new ArrayList<Map<String,Object>>();
        for (var pair:pairs) {
            String a=pair.get("topic").toString(),b=pair.get("related").toString();
            if (!ResearchTopics.keys().containsAll(List.of(a,b))) continue;
            // A theme is unique within each paper revision, so its diagonal counts individual papers.
            if (a.equals(b)) nodes.add(Map.of("topic",a,"papers",pair.get("papers")));
            else edges.add(pair);
        }
        return Map.of("dataset",scope.dataset(),"revision",scope.revision(),"nodes",nodes,"edges",edges);
    }

    @GetMapping("/papers")
    public Map<String,Object> papers(@RequestParam(defaultValue="real") String dataset,
            @RequestParam long revision,@RequestParam String topic,@RequestParam(defaultValue="") String related,
            @RequestParam(defaultValue="") String after) {
        if (!ResearchTopics.keys().contains(topic) || topic.equals(related)
            || (!related.isEmpty() && !ResearchTopics.keys().contains(related)))
            throw ApiException.bad("请选择已支持的研究主题");
        if (after.length()>36) throw ApiException.bad("成果编号无效");
        var scope=scope(dataset,revision);
        var args=parameters(scope);
        args.add(topic);
        args.add(after);
        String other="";
        if (!related.isEmpty()) {
            other="""
                AND EXISTS(SELECT 1 FROM paper_theme b WHERE b.work_id=a.work_id
                    AND b.work_revision=a.work_revision AND b.theme=?)
                """;
            args.add(related);
        }
        args.add(PAGE_SIZE+1);
        var works=db.rows("SELECT w.id,w.title,w.year,w.venue " + VISIBLE
                + " AND a.theme=? AND a.work_id>? " + other + " ORDER BY a.work_id LIMIT ?",args.toArray());
        boolean more=works.size()>PAGE_SIZE;
        return Map.of("dataset",dataset,"revision",revision,"topic",topic,"related",related,
            "items",more?works.subList(0,PAGE_SIZE):works,"hasMore",more);
    }
}
