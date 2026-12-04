package cn.edu.group2.academic;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.ObjectMapper;

@Service
public class StatisticsTaskService {
    private static final String RULE_VERSION="public-catalog-statistics-v1";
    private static final String COLUMNS="""
        id,parent_task_id,dataset,target_revision,state,query_json,
        error_code,error_message,created_at,started_at,completed_at
        """;
    private final Db db;
    private final ObjectMapper json;
    private final CatalogService catalog;
    private final CatalogReleaseService releases;

    StatisticsTaskService(Db db,ObjectMapper json,CatalogService catalog,CatalogReleaseService releases) {
        this.db=db;this.json=json;this.catalog=catalog;this.releases=releases;
    }

    static CatalogService.Query normalized(CatalogService.Query q,long revision) {
        return new CatalogService.Query(q.q(),q.type(),q.scholar(),q.institution(),q.field(),q.from(),q.to(),
            q.dataset(),"relevance",0,20,revision,q.excludeRetracted(),q.criteria());
    }

    static String key(ObjectMapper json,CatalogService.Query normalized) {
        return AuthService.hash(RULE_VERSION+"\n"+json.writeValueAsString(normalized));
    }

    @Transactional
    public Map<String,Object> create(AuthService.Actor actor,MultiValueMap<String,String> parameters) {
        actor.admin();
        return enqueue(actor,catalog.requestQuery(parameters),null);
    }

    @Transactional
    public Map<String,Object> retry(AuthService.Actor actor,String id) {
        actor.admin();
        var task=db.one("SELECT state,query_json FROM statistics_task WHERE id=?",id);
        if(!"FAILED".equals(task.get("state"))) throw ApiException.conflict("只能重试失败的统计任务");
        var query=json.readValue(task.get("queryJson").toString(),CatalogService.Query.class);
        releases.requireAvailable(query.revision());
        return enqueue(actor,query,id);
    }

    private Map<String,Object> enqueue(AuthService.Actor actor,CatalogService.Query query,String parentId) {
        var scope=normalized(query,query.revision());
        String id=Db.id();
        db.update("""
            INSERT INTO statistics_task (id,parent_task_id,created_by,scope_hash,snapshot_key,dataset,target_revision,
                query_json,state,created_at) VALUES(?,?,?,?,?,?,?,?,'PENDING',?)
            """,id,parentId,actor.id(),key(json,normalized(query,0)),key(json,scope),scope.dataset(),scope.revision(),
                json.writeValueAsString(scope),Db.now());
        return detail(actor,id);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> list(AuthService.Actor actor,int page,int size) {
        actor.admin();
        if(page<0||size<1||size>100) throw ApiException.bad("任务页码或每页条数不合法");
        long current=releases.resolve(null),first=releases.firstAvailableRevision();
        var rows=db.rows("SELECT "+COLUMNS+" FROM statistics_task ORDER BY sequence_no DESC LIMIT ? OFFSET ?",size,(long)page*size);
        for(var row:rows) decorate(row,first,current);
        return Map.of("items",rows,"page",page,"size",size,"total",db.count("SELECT COUNT(*) FROM statistics_task"));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> detail(AuthService.Actor actor,String id) {
        actor.admin();
        long current=releases.resolve(null),first=releases.firstAvailableRevision();
        var row=db.one("SELECT "+COLUMNS+",result_json,scope_hash FROM statistics_task WHERE id=?",id);
        var previous=db.rows("SELECT "+COLUMNS+",result_json FROM statistics_task WHERE scope_hash=? AND id<>? "+
            "AND state='SUCCESS' AND target_revision BETWEEN ? AND ? ORDER BY target_revision DESC,sequence_no DESC LIMIT 1",
            row.remove("scopeHash"),id,first,current);
        decorate(row,first,current);
        for(var success:previous) decorate(success,first,current);
        row.put("previousSuccess",previous.isEmpty()?null:previous.getFirst());
        return row;
    }

    private void decorate(Map<String,Object> row,long first,long current) {
        long target=((Number)row.get("targetRevision")).longValue();
        boolean available=target>=first&&target<=current;
        row.put("releaseAvailable",available);
        row.put("stale",target<current);
        row.put("filters",json.readValue(row.remove("queryJson").toString(),CatalogService.Query.class));
        if(row.containsKey("resultJson")) {
            Object result=row.remove("resultJson");
            row.put("result",available&&result!=null?json.readTree(result.toString()):null);
        }
    }

    record Lease(String id,String token,String queryJson) {}

    @Transactional
    public Lease claimNext() {
        long now=Db.now();
        db.update("""
            UPDATE statistics_task SET state='FAILED',error_code='WORKER_INTERRUPTED',error_message='执行租约已结束，可重试',
                completed_at=?,lease_token=NULL,lease_until=NULL WHERE state='RUNNING' AND lease_until<=?
            """,now,now);
        var rows=db.rows("SELECT id,query_json FROM statistics_task WHERE state='PENDING' ORDER BY sequence_no LIMIT 1");
        if(rows.isEmpty()) return null;
        var row=rows.getFirst();
        String id=row.get("id").toString(),token=Db.id();
        int claimed=db.update("""
            UPDATE statistics_task SET state='RUNNING',lease_token=?,lease_until=?,started_at=?
            WHERE id=? AND state='PENDING'
            """,token,now+120_000,now,id);
        return claimed==1?new Lease(id,token,row.get("queryJson").toString()):null;
    }

    @Transactional
    public void complete(Lease lease,CatalogService.Query query,Map<String,Object> result) {
        var tree=json.valueToTree(result);
        long total=tree.at("/metrics/total").asLong(-1),sum=0;
        for(var type:tree.path("types")) sum+=type.path("count").asLong(-1);
        if(tree.path("revision").asLong(-1)!=query.revision()||!query.dataset().equals(tree.path("dataset").asText())
            ||total<0||!tree.path("types").isArray()||total!=sum||tree.at("/coverage/total").asLong(-1)!=total)
            throw new ApiException(500,"STATISTICS_MISMATCH","统计结果与固定版本或分类计数不一致");
        // Publication and retention use the same catalog lock. Recheck after the read-only computation.
        db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        releases.requireAvailable(query.revision());
        long now=Db.now();
        db.update("""
            UPDATE statistics_task SET state='SUCCESS',result_json=?,completed_at=?,lease_token=NULL,lease_until=NULL
            WHERE id=? AND state='RUNNING' AND lease_token=? AND lease_until>?
            """,json.writeValueAsString(result),now,lease.id(),lease.token(),now);
    }

    @Transactional
    public void fail(Lease lease,String code,String message) {
        long now=Db.now();
        db.update("""
            UPDATE statistics_task SET state='FAILED',error_code=?,error_message=?,completed_at=?,lease_token=NULL,lease_until=NULL
            WHERE id=? AND state='RUNNING' AND lease_token=? AND lease_until>?
            """,code,message,now,lease.id(),lease.token(),now);
    }
}
