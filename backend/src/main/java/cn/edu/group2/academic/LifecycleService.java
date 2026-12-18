package cn.edu.group2.academic;

import java.util.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class LifecycleService {
    private final Db db;private final CatalogRevisionStore snapshots;private final SearchIndexService index;private final ImportService audit;private final ObjectMapper json;
    private final CatalogReleaseService releases;
    LifecycleService(Db db,CatalogRevisionStore snapshots,SearchIndexService index,ImportService audit,ObjectMapper json,CatalogReleaseService releases) {this.db=db;this.snapshots=snapshots;this.index=index;this.audit=audit;this.json=json;this.releases=releases;}
    public record Action(@NotBlank @Size(max=100) String requestKey,@NotNull @Min(0) Long baseRevision,@NotBlank String action,
        @NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl) {}
    @Transactional
    public Object action(String id,Action input,AuthService.Actor actor) {
        actor.admin();GovernanceService.validUrl(input.evidenceUrl());
        if(input.reason()==null||input.reason().isBlank()||input.reason().length()>2000||input.requestKey()==null||input.requestKey().isBlank()||input.requestKey().length()>100||input.baseRevision()==null) throw ApiException.bad("请填写完整版本、请求编号和依据");
        long release=db.count("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        String hash=AuthService.hash(json.writeValueAsString(List.of(id,input,actor.id())));
        var replay=db.rows("SELECT * FROM lifecycle_change WHERE request_key=?",input.requestKey());
        if(!replay.isEmpty()) {if(!hash.equals(replay.getFirst().get("requestHash"))) throw ApiException.conflict("请求编号已用于不同操作");return replay.getFirst();}
        var current=db.one("SELECT * FROM work WHERE id=? FOR UPDATE",id);long base=((Number)current.get("revision")).longValue();
        if(db.count("SELECT COUNT(*) FROM work_redirect_current WHERE source_id=?",id)>0) throw ApiException.conflict("成果已归并，请按规范ID治理生命周期");
        if(base!=input.baseRevision()) throw ApiException.conflict("成果修订已变化，请刷新后重新处理");
        String before=current.get("lifecycleState").toString(),next=switch(input.action()) {
            case "DELETE" -> {if(before.equals("DELETED")) throw ApiException.conflict("成果已软删除");yield "DELETED";}
            case "RESTORE" -> {if(!before.equals("DELETED")) throw ApiException.conflict("只有软删除成果可以恢复");yield Objects.toString(current.get("preDeleteState"),"ACTIVE");}
            case "RETRACT" -> {if(!before.equals("ACTIVE")) throw ApiException.conflict("只有有效成果可以标记撤稿或失效");yield "RETRACTED";}
            case "REINSTATE" -> {if(!before.equals("RETRACTED")) throw ApiException.conflict("只有撤稿或失效成果可以解除标记");yield "ACTIVE";}
            default -> throw ApiException.bad("生命周期操作不受支持");
        };
        long revision=release+1;String change=Db.id();
        db.update("UPDATE work SET lifecycle_state=?,pre_delete_state=?,revision=? WHERE id=?",next,next.equals("DELETED")?before:null,revision,id);
        snapshots.publish(id,revision);index.index(id,revision);
        db.update("INSERT INTO lifecycle_change VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",change,id,input.requestKey(),hash,base,revision,before,next,actor.id(),input.reason().strip(),input.evidenceUrl(),json.writeValueAsString(current),json.writeValueAsString(db.one("SELECT * FROM work WHERE id=?",id)),Db.now());
        audit.audit(actor.id(),id,"WORK_LIFECYCLE",before,next,input.reason().strip());
        releases.publish(revision);
        return db.one("SELECT * FROM lifecycle_change WHERE id=?",change);
    }
    @Transactional(readOnly=true,timeout=20)
    public Object list(String q,String state,int page,int size,AuthService.Actor actor) {
        actor.admin();if(q.length()>500||!Set.of("","ACTIVE","RETRACTED","DELETED").contains(state)||page<0||size<1||size>100||(long)page*size>10000) throw ApiException.bad("生命周期查询参数不合法");
        String condition="NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=work.id)";
        var args=new ArrayList<Object>();
        if(!q.isEmpty()) {
            condition+=" AND (LOWER(title) LIKE ? OR id=?)";
            args.add("%"+q.toLowerCase(Locale.ROOT).replace("%","").replace("_","")+"%");
            args.add(q);
        }
        if(!state.isBlank()) {condition+=" AND lifecycle_state=?";args.add(state);}
        long total=db.count("SELECT COUNT(*) FROM work WHERE "+condition,args.toArray());args.add(size);args.add((long)page*size);
        return Map.of("items",db.rows("SELECT id,title,type,year,simulated,revision,lifecycle_state FROM work WHERE "+condition+" ORDER BY revision DESC,id LIMIT ? OFFSET ?",args.toArray()),"total",total,"page",page,"size",size);
    }
    public Object history(String id,AuthService.Actor actor) {actor.admin();db.one("SELECT id FROM work WHERE id=?",id);return db.rows("SELECT c.*,u.display_name AS actor_name FROM lifecycle_change c JOIN app_user u ON u.id=c.actor_id WHERE c.work_id=? ORDER BY revision DESC",id);}
}
