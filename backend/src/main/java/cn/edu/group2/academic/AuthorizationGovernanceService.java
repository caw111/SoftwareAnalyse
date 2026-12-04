package cn.edu.group2.academic;

import java.util.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class AuthorizationGovernanceService {
    private final Db db;private final ImportService audit;private final ObjectMapper json;
    AuthorizationGovernanceService(Db db,ImportService audit,ObjectMapper json) {this.db=db;this.audit=audit;this.json=json;}
    public record Revoke(@NotBlank @Size(max=100) String requestKey,@NotBlank String action,@Positive long bindingId,
        @Min(0) Integer annotationVersion,@NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl) {}
    @Transactional
    public Object revoke(String userId,Revoke input,AuthService.Actor actor) {
        actor.admin();GovernanceService.validUrl(input.evidenceUrl());
        if(!Set.of("UNBIND_PORTAL","REVOKE_OUTCOME").contains(input.action())||input.reason().isBlank()||input.reason().length()>2000||input.requestKey().isBlank()||input.requestKey().length()>100) throw ApiException.bad("关联治理操作或依据无效");
        db.one("SELECT id FROM app_user WHERE id=? FOR UPDATE",userId);
        String hash=AuthService.hash(json.writeValueAsString(List.of(userId,input,actor.id())));
        var prior=db.rows("SELECT * FROM authorization_change WHERE request_key=?",input.requestKey());
        if(!prior.isEmpty()) {if(!hash.equals(prior.getFirst().get("requestHash"))) throw ApiException.conflict("请求编号已用于其他关联治理");return prior.getFirst();}
        Map<String,Object> binding;List<Map<String,Object>> outcomes;
        if(input.action().equals("UNBIND_PORTAL")) {
            binding=db.one("SELECT * FROM portal_binding WHERE user_id=? FOR UPDATE",userId);
            if(((Number)binding.get("bindingId")).longValue()!=input.bindingId()) throw ApiException.conflict("门户授权已变化，请重新核对");
            outcomes=db.rows("SELECT * FROM outcome_binding WHERE user_id=? ORDER BY work_id FOR UPDATE",userId);
        } else {
            binding=db.one("SELECT * FROM outcome_binding WHERE user_id=? AND binding_id=? FOR UPDATE",userId,input.bindingId());
            if(input.annotationVersion()==null||((Number)binding.get("annotationVersion")).intValue()!=input.annotationVersion()) throw ApiException.conflict("本人附加资料已变化，请刷新后重新处理");
            outcomes=List.of(binding);
        }
        String id=Db.id();long now=Db.now();
        db.update("INSERT INTO authorization_change VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",id,userId,input.requestKey(),hash,input.action(),binding.get("scholarId"),input.action().equals("REVOKE_OUTCOME")?binding.get("workId"):null,input.bindingId(),actor.id(),input.reason().strip(),input.evidenceUrl(),outcomes.size(),now);
        for(var outcome:outcomes) {
            db.update("INSERT INTO outcome_binding_archive VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",Db.id(),id,userId,outcome.get("workId"),outcome.get("scholarId"),outcome.get("bindingId"),outcome.get("contributionRole"),outcome.get("personalTags"),outcome.get("personalNote"),outcome.get("displayOrder"),outcome.get("annotationVersion"),now);
            db.update("DELETE FROM outcome_binding WHERE user_id=? AND work_id=?",userId,outcome.get("workId"));
        }
        if(input.action().equals("UNBIND_PORTAL")) db.update("DELETE FROM portal_binding WHERE user_id=?",userId);
        audit.audit(actor.id(),userId,input.action(),input.action().equals("UNBIND_PORTAL")?"BOUND":"CONFIRMED","REVOKED",input.reason().strip());
        return db.one("SELECT * FROM authorization_change WHERE id=?",id);
    }
    public Object list(String q,int page,int size,AuthService.Actor actor) {
        actor.admin();if(q.length()>100||page<0||size<1||size>100||(long)page*size>10000) throw ApiException.bad("关联治理查询参数不合法");
        String where="(u.id=? OR p.scholar_id=? OR LOWER(u.display_name) LIKE ? OR LOWER(u.username) LIKE ?)";String like="%"+q.toLowerCase(Locale.ROOT).replace("%","").replace("_","")+"%";var args=new ArrayList<Object>(List.of(q,q,like,like));
        long total=db.count("SELECT COUNT(*) FROM app_user u JOIN portal_binding p ON p.user_id=u.id WHERE "+where,args.toArray());args.add(size);args.add((long)page*size);
        return Map.of("items",db.rows("SELECT u.id,u.username,u.display_name,u.role,p.scholar_id,p.binding_id,s.name AS scholar_name FROM app_user u JOIN portal_binding p ON p.user_id=u.id JOIN scholar s ON s.id=p.scholar_id WHERE "+where+" ORDER BY u.id LIMIT ? OFFSET ?",args.toArray()),"total",total,"page",page,"size",size);
    }
    public Object detail(String userId,AuthService.Actor actor) {
        actor.admin();db.one("SELECT id FROM app_user WHERE id=?",userId);
        return Map.of("portal",db.rows("SELECT p.*,s.name FROM portal_binding p JOIN scholar s ON s.id=p.scholar_id WHERE p.user_id=?",userId),
            "outcomes",db.rows("SELECT b.binding_id,b.annotation_version,b.work_id,b.scholar_id,b.contribution_role,w.title,w.type FROM outcome_binding b JOIN work w ON w.id=b.work_id WHERE b.user_id=? ORDER BY w.id",userId),
            "changes",db.rows("SELECT * FROM authorization_change WHERE user_id=? ORDER BY created_at DESC,id",userId));
    }
    public Object archive(AuthService.Actor actor) {
        if(!Set.of("USER","RESEARCHER").contains(actor.role())) throw ApiException.forbidden();
        return db.rows("SELECT a.id AS archive_id,w.id,w.title,w.type,w.year,w.lifecycle_state,a.scholar_id,a.personal_tags,a.personal_note,a.display_order,a.archived_at,c.reason,c.evidence_url FROM outcome_binding_archive a JOIN work w ON w.id=a.work_id JOIN authorization_change c ON c.id=a.change_id WHERE a.user_id=? ORDER BY a.archived_at DESC,a.id",actor.id());
    }
}
