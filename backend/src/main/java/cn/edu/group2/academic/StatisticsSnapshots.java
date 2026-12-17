package cn.edu.group2.academic;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class StatisticsSnapshots {
    private final Db db;
    private final ObjectMapper json;
    private final CatalogReleaseService releases;

    StatisticsSnapshots(Db db,ObjectMapper json,CatalogReleaseService releases) {
        this.db=db;this.json=json;this.releases=releases;
    }

    static CatalogService.Query standard(String dataset,String type,long revision) {
        return new CatalogService.Query("",type,"","","",null,null,dataset,"relevance",0,20,revision);
    }

    static boolean scheduled(CatalogService.Query scope) {
        return (scope.type().isEmpty()||scope.type().equals("PAPER"))
            &&scope.equals(standard(scope.dataset(),scope.type(),scope.revision()));
    }

    private String hash(CatalogService.Query scope) {
        return StatisticsTaskService.key(json,StatisticsTaskService.normalized(scope,0));
    }

    boolean due(CatalogService.Query scope,long minimumInterval) {
        var rows=db.rows("""
            SELECT target_revision,completed_at FROM public_statistics_snapshot
            WHERE scope_hash=? ORDER BY target_revision DESC LIMIT 1
            """,hash(scope));
        if(rows.isEmpty()) return true;
        var row=rows.getFirst();
        return ((Number)row.get("targetRevision")).longValue()<scope.revision()
            &&((Number)row.get("completedAt")).longValue()<=Db.now()-minimumInterval;
    }

    Map<String,Object> load(CatalogService.Query scope,boolean allowPrevious) {
        var rows=allowPrevious&&scheduled(scope)?db.rows("""
            SELECT target_revision,completed_at,result_json FROM public_statistics_snapshot
            WHERE scope_hash=? AND target_revision<=? ORDER BY target_revision DESC LIMIT 1
            """,hash(scope),scope.revision()):db.rows("""
            SELECT target_revision,completed_at,result_json FROM public_statistics_snapshot WHERE snapshot_key=?
            """,StatisticsTaskService.key(json,scope));
        if(rows.isEmpty()) return null;
        var row=rows.getFirst();
        long revision=((Number)row.get("targetRevision")).longValue();
        if(revision!=scope.revision()) {
            try {releases.resolve(revision);}
            catch(ApiException ex) {if(ex.status==410) return null;throw ex;}
        }
        var result=json.readValue(row.get("resultJson").toString(),
            new tools.jackson.core.type.TypeReference<Map<String,Object>>() {});
        result.put("snapshotAt",row.get("completedAt"));
        result.put("currentRevision",scope.revision());
        return result;
    }

    @Transactional
    public long save(CatalogService.Query scope,Map<String,Object> result) {
        releases.requireAvailable(scope.revision());
        long completed=Db.now();
        boolean standard=scheduled(scope);
        String key=StatisticsTaskService.key(json,scope),hash=hash(scope);
        db.update("""
            INSERT INTO public_statistics_snapshot
                (snapshot_key,scope_hash,target_revision,scheduled_scope,completed_at,result_json)
            VALUES(?,?,?,?,?,?) ON CONFLICT DO NOTHING
            """,key,hash,scope.revision(),standard,completed,json.writeValueAsString(result));
        // Keep two revisions per dashboard. Custom queries share a separate bounded cache.
        if(standard) db.update("""
            DELETE FROM public_statistics_snapshot WHERE snapshot_key IN (
                SELECT snapshot_key FROM public_statistics_snapshot WHERE scope_hash=?
                ORDER BY target_revision DESC OFFSET 2)
            """,hash);
        else db.update("""
            DELETE FROM public_statistics_snapshot WHERE snapshot_key IN (
                SELECT snapshot_key FROM public_statistics_snapshot WHERE scheduled_scope=FALSE
                ORDER BY completed_at DESC,snapshot_key OFFSET 32)
            """);
        return completed;
    }
}
