package cn.edu.group2.academic;

import java.net.URI;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PortalApplicationService {
    private final Db db;
    private final ImportService audit;
    private final ClaimHistory history;
    private final InstitutionDirectoryService institutions;
    private final CatalogReleaseService releases;
    PortalApplicationService(Db db,ImportService audit,ClaimHistory history,InstitutionDirectoryService institutions,CatalogReleaseService releases) {this.db=db;this.audit=audit;this.history=history;this.institutions=institutions;this.releases=releases;}
    public record Details(@NotBlank @Size(max=100) String name,@NotBlank @Size(max=80) String institutionId,
        @NotNull @Size(max=2000) String bio,@NotBlank @Size(max=2048) String sourceUrl,
        @NotNull @Size(max=80) String orcid,boolean simulated,@NotBlank @Size(max=8000) String evidence) {}
    public record Edit(@NotNull @Min(0) Integer version,@NotNull @Valid Details details) {}
    @Transactional
    public Map<String,Object> create(Details input,AuthService.Actor actor) {
        requireUnbound(actor.id()); actor.researcher();
        var data=normalize(input);
        String key=actor.id()+":PORTAL_NEW";
        if(db.count("SELECT COUNT(*) FROM claim WHERE active_key=?",key)>0) throw ApiException.conflict("已有新建门户申请，请在我的申请中处理");
        String id=Db.id();long now=Db.now();
        db.update("INSERT INTO claim(id,user_id,kind,target_id,target_label,evidence,contribution_role,state,version,material_version,active_key,reason,created_at,updated_at) VALUES(?,?,'PORTAL_NEW',?,?,?,'','DRAFT',0,1,?,'',?,?)",
            id,actor.id(),id,data.name(),data.evidence(),key,now,now);
        db.update("INSERT INTO portal_application(claim_id,name,institution_id,bio,source_url,orcid,simulated) VALUES(?,?,?,?,?,?,?)",
            id,data.name(),data.institutionId(),data.bio(),data.sourceUrl(),data.orcid(),data.simulated());
        history.created(id,actor.id());audit.audit(actor.id(),id,"CREATE",null,"DRAFT","创建新建门户申请");
        return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    @Transactional
    public Map<String,Object> edit(String id,Edit input,AuthService.Actor actor) {
        actor.researcher();
        var claim=db.one("SELECT * FROM claim WHERE id=? FOR UPDATE",id);
        if(!claim.get("userId").equals(actor.id())) throw ApiException.forbidden();
        if(!claim.get("kind").equals("PORTAL_NEW")) throw ApiException.bad("请选择新建门户申请");
        if(!Set.of("DRAFT","NEED_MORE_INFO").contains(claim.get("state")) || ((Number)claim.get("version")).intValue()!=input.version())
            throw ApiException.conflict("申请状态或版本已变化，请刷新后操作");
        requireUnbound(actor.id());var data=normalize(input.details());
        db.update("UPDATE portal_application SET name=?,institution_id=?,bio=?,source_url=?,orcid=?,simulated=? WHERE claim_id=?",
            data.name(),data.institutionId(),data.bio(),data.sourceUrl(),data.orcid(),data.simulated(),id);
        db.update("UPDATE claim SET target_label=?,evidence=?,version=version+1,material_version=material_version+1,updated_at=? WHERE id=?",data.name(),data.evidence(),Db.now(),id);
        history.changed(id,actor.id());audit.audit(actor.id(),id,"PORTAL_MATERIAL_UPDATED",claim.get("state").toString(),claim.get("state").toString(),"更新新建门户资料");
        return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    void validate(String id,String user) {
        requireUnbound(user);
        var data=db.one("SELECT a.institution_id FROM portal_application a JOIN claim c ON c.id=a.claim_id WHERE a.claim_id=? AND c.user_id=?",id,user);
        institutions.requireSelectable(data.get("institutionId").toString());
    }
    Map<String,Object> detail(String id) {
        var data=db.one("SELECT a.*,i.name AS institution_name FROM portal_application a JOIN institution i ON i.id=a.institution_id WHERE claim_id=?",id);
        long revision=db.count("SELECT revision FROM catalog_release WHERE id=1");String canonical=institutions.canonical(data.get("institutionId").toString(),revision);var profile=institutions.profile(canonical,revision);
        data.put("canonicalInstitutionId",canonical);data.put("institutionName",profile.get("name"));data.put("institutionState",profile.get("state"));
        data.put("candidates",db.rows("""
            SELECT s.id,s.name,s.institution_id,s.simulated,p.orcid,CASE WHEN b.user_id IS NULL THEN FALSE ELSE TRUE END AS claimed
            FROM scholar s LEFT JOIN scholar_profile p ON p.scholar_id=s.id LEFT JOIN portal_binding b ON b.scholar_id=s.id
            WHERE s.simulated=? AND ((
            """+InstitutionSql.canonical("s.institution_id",revision)+"=? AND LOWER(s.name)=LOWER(?)) OR (?<>'' AND (p.orcid=? OR EXISTS(SELECT 1 FROM contributor c WHERE c.scholar_id=s.id AND c.orcid=?)))) ORDER BY s.id LIMIT 50",
            data.get("simulated"),canonical,data.get("name"),data.get("orcid"),data.get("orcid"),data.get("orcid")));
        return data;
    }
    void approve(String id,String user,String resolution) {
        long release=db.count("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        validate(id,user);
        if(resolution==null || !(resolution.equals("CREATE")||resolution.startsWith("LINK:"))) throw ApiException.bad("请明确选择新建，或关联已有学者ID");
        db.one("SELECT id FROM portal_registry_lock WHERE id=1 FOR UPDATE");
        var data=db.one("SELECT * FROM portal_application WHERE claim_id=?",id);
        String scholar;
        if(resolution.equals("CREATE")) {
            String orcid=data.get("orcid").toString();
            if(!orcid.isBlank() && db.count("SELECT COUNT(*) FROM scholar s LEFT JOIN scholar_profile p ON p.scholar_id=s.id WHERE s.simulated=? AND (p.orcid=? OR EXISTS(SELECT 1 FROM contributor c WHERE c.scholar_id=s.id AND c.orcid=?))",data.get("simulated"),orcid,orcid)>0)
                throw ApiException.conflict("该ORCID已有学者记录，请核对候选并明确关联已有ID");
            scholar="PORTAL-"+Db.id();
            db.update("INSERT INTO scholar(id,name,institution_id,bio,simulated) VALUES(?,?,?,?,?)",scholar,data.get("name"),data.get("institutionId"),data.get("bio"),data.get("simulated"));
            db.update("INSERT INTO scholar_profile(scholar_id,orcid,source_url) VALUES(?,?,?)",scholar,orcid,data.get("sourceUrl"));
            db.update("INSERT INTO scholar_directory_state VALUES(?,?)",scholar,release+1);
            releases.publish(release+1);
        } else {
            scholar=resolution.substring(5);
            var existing=db.one("SELECT * FROM scholar WHERE id=? FOR UPDATE",scholar);
            String existingInstitution=Objects.toString(existing.get("institutionId"),"");
            if(existingInstitution.isBlank()||!institutions.current(existingInstitution).get("canonicalId").equals(institutions.current(data.get("institutionId").toString()).get("canonicalId"))||!existing.get("simulated").equals(data.get("simulated"))) throw ApiException.conflict("所选学者的机构或数据集不符，请要求申请人补充核对");
        }
        if(db.count("SELECT COUNT(*) FROM portal_binding WHERE scholar_id=?",scholar)>0) throw ApiException.conflict("目标门户已有管理人，请人工处理争议");
        db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",user,scholar);
        db.update("UPDATE portal_application SET approved_scholar_id=?,resolution=? WHERE claim_id=?",scholar,resolution,id);
    }
    private void requireUnbound(String user) {
        var account=db.one("SELECT role FROM app_user WHERE id=? FOR UPDATE",user);
        if(!account.get("role").equals("RESEARCHER")) throw ApiException.forbidden();
        if(db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",user)>0) throw ApiException.conflict("账号已有管理门户，不能重复认领");
    }
    private Details normalize(Details input) {
        if(input.name().isBlank()||input.evidence().isBlank()) throw ApiException.bad("姓名及核验依据不能为空");
        try {
            var uri=URI.create(input.sourceUrl().strip());
            if(!Set.of("http","https").contains(Objects.toString(uri.getScheme(),"").toLowerCase(Locale.ROOT))||uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getPort()<-1||uri.getPort()>65535)
                throw new IllegalArgumentException();
        } catch(IllegalArgumentException ex) {throw ApiException.bad("来源须为有效HTTP/HTTPS地址，不能包含登录凭据");}
        institutions.requireSelectable(input.institutionId());
        return new Details(input.name().strip(),input.institutionId(),input.bio().strip(),input.sourceUrl().strip(),ProfileService.normalizeOrcid(input.orcid()),input.simulated(),input.evidence().strip());
    }
}
