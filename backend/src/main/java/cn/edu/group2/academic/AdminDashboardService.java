package cn.edu.group2.academic;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class AdminDashboardService {
    static final List<String> CLAIM_KINDS=List.of("IDENTITY","PORTAL","PORTAL_NEW","INSTITUTION","OUTCOME","REVOKE","SUPPLEMENT","INDEX","CORRECTION");
    private final Db db;private final IndexRequestService indexes;
    AdminDashboardService(Db db,IndexRequestService indexes) {this.db=db;this.indexes=indexes;}
    static void paging(int page,int size) {if(page<0||size<1||size>100) throw ApiException.bad("页码从0开始，每页1–100条");}
    private static final String INDEX_ATTENTION="""
        c.kind='INDEX' AND c.state='APPROVED' AND (t.id IS NULL OR t.state IN ('FAILED','STOPPED','RETRYING')
          OR (t.state='SUCCESS' AND (t.completion_reason='LIMIT_REACHED' OR t.conflicts>0 OR t.invalid_excluded>0)))
        """;
    private static final String INDEX_JOIN=" FROM claim c JOIN index_application a ON a.claim_id=c.id LEFT JOIN crawl_task t ON t.id=a.current_task_id ";
    // Count all catalog breakdowns in one pass, in the same snapshot as the revision.
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=20)
    public Object statistics(AuthService.Actor actor) {
        actor.admin();
        var summary=db.one("""
            SELECT (SELECT COUNT(*) FROM app_user) AS users,
                   (SELECT COUNT(*) FROM app_user WHERE role='RESEARCHER') AS researchers,
                   (SELECT COUNT(*) FROM claim WHERE state='PENDING_REVIEW') AS pending_applications,
                   (SELECT COUNT(*) FROM claim WHERE state='UNDER_REVIEW') AS reviewing_applications,
                   (SELECT COUNT(*) FROM claim WHERE state='APPROVED') AS approved_applications,
                   (SELECT COUNT(*) FROM import_task) AS imports,
                   (SELECT revision FROM catalog_release WHERE id=1) AS catalog_revision
            """);
        var byType=new ArrayList<Map<String,Object>>();
        long real=0,demo=0,deleted=0;
        for(var row:db.rows("""
            SELECT w.type,
                COUNT(CASE WHEN w.lifecycle_state='DELETED' THEN 1 END) AS removed,
                COUNT(CASE WHEN w.lifecycle_state<>'DELETED' AND w.simulated THEN 1 END) AS simulated,
                COUNT(CASE WHEN w.lifecycle_state<>'DELETED' AND NOT w.simulated THEN 1 END) AS actual
            FROM work w LEFT JOIN work_redirect_current r ON r.source_id=w.id
            WHERE r.source_id IS NULL OR w.lifecycle_state='DELETED'
            GROUP BY w.type ORDER BY w.type
            """)) {
            long actual=((Number)row.get("actual")).longValue();
            long simulated=((Number)row.get("simulated")).longValue();
            if(actual+simulated>0) byType.add(Map.of("type",row.get("type"),"count",actual+simulated));
            real+=actual;
            demo+=simulated;
            deleted+=((Number)row.get("removed")).longValue();
        }
        summary.put("byType",byType);
        summary.put("byState",db.rows("SELECT state,COUNT(*) AS count FROM claim GROUP BY state ORDER BY state"));
        summary.put("realCatalogTotal",real);
        summary.put("demoCatalogTotal",demo);
        summary.put("deletedCatalogTotal",deleted);
        summary.put("catalogTotal",real+demo);
        return summary;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object summary(AuthService.Actor actor) {
        actor.admin();long now=Db.now();var grouped=db.rows("SELECT kind,state,COUNT(*) AS count FROM claim GROUP BY kind,state");var kinds=new ArrayList<Map<String,Object>>();
        for(String kind:CLAIM_KINDS) {
            var row=new LinkedHashMap<String,Object>();row.put("kind",kind);
            for(var state:Map.of("pending","PENDING_REVIEW","reviewing","UNDER_REVIEW","needsInfo","NEED_MORE_INFO").entrySet()) row.put(state.getKey(),grouped.stream().filter(g->g.get("kind").equals(kind)&&g.get("state").equals(state.getValue())).mapToLong(g->((Number)g.get("count")).longValue()).sum());
            kinds.add(row);
        }
        var result=new LinkedHashMap<String,Object>();result.put("claims",kinds);result.put("feedback",db.rows("SELECT state,COUNT(*) AS count FROM public_feedback GROUP BY state ORDER BY state"));
        result.put("feedbackPending",db.count("SELECT COUNT(*) FROM public_feedback WHERE state IN ('PENDING','UNDER_REVIEW')"));result.put("openConflicts",db.count("SELECT COUNT(*) FROM metadata_conflict WHERE state='OPEN'"));
        result.put("indexAttention",db.count("SELECT COUNT(*)"+INDEX_JOIN+"WHERE "+INDEX_ATTENTION));
        result.put("matchOpen",db.count("SELECT COUNT(*) FROM match_review WHERE state='OPEN'"));result.put("matchKinds",db.rows("SELECT kind,COUNT(*) AS count FROM match_review WHERE state='OPEN' GROUP BY kind ORDER BY kind"));
        result.put("expiredClaimLeases",db.count("SELECT COUNT(*) FROM claim WHERE state='UNDER_REVIEW' AND (lease_until IS NULL OR lease_until<=?)",now));result.put("expiredFeedbackLeases",db.count("SELECT COUNT(*) FROM public_feedback WHERE state='UNDER_REVIEW' AND (lease_until IS NULL OR lease_until<=?)",now));
        // Use one reporting day across clients. Count registrations even if an account later closed.
        long day = 86_400_000L;
        long start = now - Math.floorMod(now + 8 * 3_600_000L, day) - 6 * day;
        long[] registrations = new long[7];
        for (var bucket : db.rows("""
                SELECT FLOOR((created_at + 28800000) / 86400000) AS day_key, COUNT(*) AS entries
                FROM app_user WHERE created_at BETWEEN ? AND ? GROUP BY FLOOR((created_at + 28800000) / 86400000)
                """,start,now)) {
            int i = (int) (((Number) bucket.get("dayKey")).longValue() - (start + 28_800_000L) / day);
            registrations[i] = ((Number) bucket.get("entries")).longValue();
        }
        result.put("registrations", registrations);
        result.put("generatedAt",now);result.put("notes","待审与处理中按申请类型分别计数，待补充仍由申请人完善；过期占用不自动裁决，可在原审核入口重新领取。补采提醒按当前任务的失败、停止、重试、预算限制和来源质量问题统计，具体收录进度以申请详情为准。");return result;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object users(String q, String role, int page, int size, AuthService.Actor actor) {
        actor.admin();
        paging(page,size);
        String term = q.strip().toLowerCase(Locale.ROOT);
        if (term.length() > 100 || !Set.of("", "ADMIN", "USER", "RESEARCHER").contains(role))
            throw ApiException.bad("账号筛选条件无效");
        String where = " WHERE u.closed_at IS NULL";
        var args = new ArrayList<Object>();
        if (!role.isEmpty()) {
            where += " AND u.role=?";
            args.add(role);
        }
        if (!term.isEmpty()) {
            where += " AND (LOWER(u.username) LIKE ? ESCAPE '!' OR LOWER(u.display_name) LIKE ? ESCAPE '!')";
            String pattern = "%" + term.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            args.add(pattern);
            args.add(pattern);
        }
        long total = db.count("SELECT COUNT(*) FROM app_user u" + where, args.toArray());
        args.add(size);
        args.add((long)page * size);
        var items = db.rows("""
                SELECT u.username, u.display_name, u.role, u.created_at,
                       EXISTS (SELECT 1 FROM desk_identity i WHERE i.user_id=u.id) AS orcid_verified,
                       EXISTS (SELECT 1 FROM portal_binding p WHERE p.user_id=u.id) AS linked
                FROM app_user u
                """ + where + " ORDER BY u.created_at DESC,u.id LIMIT ? OFFSET ?",args.toArray());
        return Map.of("items",items,"total",total,"page",page,"size",size);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object claims(String kind,String state,int page,int size,AuthService.Actor actor) {
        actor.admin();paging(page,size);
        if((!kind.isBlank()&&!CLAIM_KINDS.contains(kind))||!Set.of("","DRAFT","PENDING_REVIEW","UNDER_REVIEW","EXPIRED","NEED_MORE_INFO","APPROVED","REJECTED","WITHDRAWN","NO_DATA").contains(state)) throw ApiException.bad("申请类型或状态筛选无效");
        String where="1=1";var args=new ArrayList<Object>();if(!kind.isBlank()) {where+=" AND c.kind=?";args.add(kind);}
        if("EXPIRED".equals(state)) {
            where+=" AND c.state='UNDER_REVIEW' AND (c.lease_until IS NULL OR c.lease_until<=?)";
            args.add(Db.now());
        } else if(!state.isBlank()) {where+=" AND c.state=?";args.add(state);}
        long total=db.count("SELECT COUNT(*) FROM claim c WHERE "+where,args.toArray());args.add(size);args.add((long)page*size);
        var items=db.rows("SELECT c.*,u.display_name AS applicant_name FROM claim c JOIN app_user u ON u.id=c.user_id WHERE "+where+" ORDER BY c.updated_at DESC,c.id LIMIT ? OFFSET ?",args.toArray());indexes.decorate(items);
        return Map.of("items",items,"total",total,"page",page,"size",size,"kind",kind,"state",state);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object indexAttention(int page,int size,AuthService.Actor actor) {
        actor.admin();paging(page,size);long total=db.count("SELECT COUNT(*)"+INDEX_JOIN+"WHERE "+INDEX_ATTENTION);
        var items=db.rows("SELECT c.id,c.target_label,c.updated_at,t.id AS task_id,t.state AS task_state,t.error_code,t.completion_reason,t.conflicts,t.invalid_excluded,"+
            "CASE WHEN t.id IS NULL THEN 'TASK_MISSING' WHEN t.state IN ('FAILED','STOPPED','RETRYING') THEN t.state WHEN t.conflicts>0 THEN 'REVIEW_REQUIRED' ELSE 'PARTIAL' END AS attention"+INDEX_JOIN+"WHERE "+INDEX_ATTENTION+" ORDER BY c.updated_at DESC,c.id LIMIT ? OFFSET ?",size,(long)page*size);
        return Map.of("items",items,"total",total,"page",page,"size",size);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object imports(Integer page,int size,Long snapshot,AuthService.Actor actor) {
        actor.admin();if(page==null) return db.rows("SELECT * FROM import_task ORDER BY created_at DESC,id DESC LIMIT 100");paging(page,size);
        if(snapshot!=null&&snapshot<0) throw ApiException.bad("导入记录时间边界无效");long upper=snapshot==null?Db.now():Math.min(snapshot,Db.now());
        return Map.of("items",db.rows("SELECT * FROM import_task WHERE created_at<=? ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",upper,size,(long)page*size),"total",db.count("SELECT COUNT(*) FROM import_task WHERE created_at<=?",upper),"page",page,"size",size,"snapshot",upper);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object audit(Integer page,int size,Long snapshot,AuthService.Actor actor) {
        actor.admin();if(page==null) return db.rows("SELECT * FROM audit_event ORDER BY sequence_no DESC LIMIT 200");paging(page,size);
        if(snapshot!=null&&snapshot<0) throw ApiException.bad("审计记录序号边界无效");long latest=db.count("SELECT COALESCE(MAX(sequence_no),0) FROM audit_event"),upper=snapshot==null?latest:Math.min(snapshot,latest);
        return Map.of("items",db.rows("SELECT a.*,u.display_name AS actor_name FROM audit_event a JOIN app_user u ON u.id=a.actor_id WHERE a.sequence_no<=? ORDER BY a.sequence_no DESC LIMIT ? OFFSET ?",upper,size,(long)page*size),"total",db.count("SELECT COUNT(*) FROM audit_event WHERE sequence_no<=?",upper),"page",page,"size",size,"snapshot",upper);
    }
}
