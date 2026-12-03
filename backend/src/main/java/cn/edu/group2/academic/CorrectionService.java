package cn.edu.group2.academic;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class CorrectionService {
    private final Db db;private final GovernanceService governance;private final ClaimHistory history;private final ImportService audit;private final ObjectMapper json;
    CorrectionService(Db db,GovernanceService governance,ClaimHistory history,ImportService audit,ObjectMapper json) {this.db=db;this.governance=governance;this.history=history;this.audit=audit;this.json=json;}
    public record Details(@NotBlank @Size(max=36) String workId,@NotNull @Min(0) Long baseRevision,@NotNull @Valid ImportService.WorkInput proposal,
        @NotBlank @Size(max=2048) String evidenceUrl,@NotBlank @Size(max=8000) String evidence) {}
    public record Edit(@NotNull @Min(0) Integer version,@NotNull @Valid Details details) {}
    @Transactional
    public Object create(Details input,AuthService.Actor actor) {
        actor.researcher();db.one("SELECT id FROM app_user WHERE id=? FOR UPDATE",actor.id());validate(input);
        String active=actor.id()+":CORRECTION:"+input.workId();
        if(db.count("SELECT COUNT(*) FROM claim WHERE active_key=?",active)>0) throw ApiException.conflict("已有该成果的纠错申请，请继续处理原申请");
        String id=Db.id();long now=Db.now();
        db.update("INSERT INTO claim(id,user_id,kind,target_id,target_label,evidence,contribution_role,state,version,material_version,active_key,reason,created_at,updated_at) VALUES(?,?,'CORRECTION',?,?,?,'','DRAFT',0,1,?,'',?,?)",id,actor.id(),input.workId(),input.proposal().title(),input.evidence().strip(),active,now,now);
        db.update("INSERT INTO correction_application(claim_id,work_id,base_revision,proposal_json,evidence_url) VALUES(?,?,?,?,?)",id,input.workId(),input.baseRevision(),json.writeValueAsString(input.proposal()),input.evidenceUrl());
        history.created(id,actor.id());audit.audit(actor.id(),id,"CREATE",null,"DRAFT","创建私有公共题录纠错申请");return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    @Transactional
    public Object edit(String id,Edit input,AuthService.Actor actor) {
        actor.researcher();var claim=db.one("SELECT * FROM claim WHERE id=? FOR UPDATE",id);
        if(!claim.get("userId").equals(actor.id())) throw ApiException.forbidden();
        if(!claim.get("kind").equals("CORRECTION")) throw ApiException.bad("请选择纠错申请");
        if(!Set.of("DRAFT","NEED_MORE_INFO").contains(claim.get("state"))||((Number)claim.get("version")).intValue()!=input.version()) throw ApiException.conflict("申请状态或版本已变化，请刷新后操作");
        var data=input.details();if(!data.workId().equals(claim.get("targetId"))) throw ApiException.bad("已有申请不能更换目标成果");validate(data);
        db.update("UPDATE correction_application SET base_revision=?,proposal_json=?,evidence_url=? WHERE claim_id=?",data.baseRevision(),json.writeValueAsString(data.proposal()),data.evidenceUrl(),id);
        db.update("UPDATE claim SET target_label=?,evidence=?,version=version+1,material_version=material_version+1,updated_at=? WHERE id=?",data.proposal().title(),data.evidence().strip(),Db.now(),id);
        history.changed(id,actor.id());audit.audit(actor.id(),id,"CORRECTION_MATERIAL_UPDATED",claim.get("state").toString(),claim.get("state").toString(),"更新纠错提案和依据");return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    private void validate(Details input) {
        governance.validate(input.proposal());GovernanceService.validUrl(input.evidenceUrl());
        var work=db.one("SELECT revision,type,simulated,lifecycle_state FROM work WHERE id=?",input.workId());
        if(db.count("SELECT COUNT(*) FROM work_redirect_current WHERE source_id=?",input.workId())>0) throw ApiException.conflict("成果已归并，请按规范ID重新核对纠错");
        if(work.get("lifecycleState").equals("DELETED")) throw ApiException.conflict("成果已软删除，不能提交或批准纠错");
        if(((Number)work.get("revision")).longValue()!=input.baseRevision()) throw ApiException.conflict("成果已变化，请重新核对最新版本并补充材料");
        if(!work.get("type").equals(input.proposal().type())||!work.get("simulated").equals(input.proposal().simulated())) throw ApiException.bad("科研人员纠错不能改变成果类型或真实/模拟标记，须由管理员治理");
    }
    void validateSubmission(String id) {var data=db.one("SELECT * FROM correction_application WHERE claim_id=?",id);validate(new Details(data.get("workId").toString(),((Number)data.get("baseRevision")).longValue(),json.readValue(data.get("proposalJson").toString(),ImportService.WorkInput.class),data.get("evidenceUrl").toString(),"材料核验"));}
    void approve(String id,String reason,AuthService.Actor actor) {
        var data=db.one("SELECT * FROM correction_application WHERE claim_id=?",id);
        long revision=governance.apply(data.get("workId").toString(),((Number)data.get("baseRevision")).longValue(),json.readValue(data.get("proposalJson").toString(),ImportService.WorkInput.class),reason,data.get("evidenceUrl").toString(),true,actor);
        db.update("UPDATE correction_application SET published_revision=? WHERE claim_id=?",revision,id);
    }
    Object detail(String id) {
        var data=db.one("SELECT * FROM correction_application WHERE claim_id=?",id);data.put("proposal",json.readTree(data.remove("proposalJson").toString()));
        data.put("current",governance.document(data.get("workId").toString()));data.put("currentRevision",db.count("SELECT revision FROM work WHERE id=?",data.get("workId")));return data;
    }
}
