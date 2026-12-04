package cn.edu.group2.academic;

import java.net.*;
import java.text.Normalizer;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InstitutionService {
    private final Db db;
    private final ImportService audit;
    private final ClaimHistory history;
    private final InstitutionDirectoryService directory;
    InstitutionService(Db db, ImportService audit,ClaimHistory history,InstitutionDirectoryService directory) { this.db=db; this.audit=audit;this.history=history;this.directory=directory; }
    public record Details(@NotBlank @Size(max=200) String name, @NotNull @Size(max=200) String englishName,
        @NotBlank @Size(max=100) String country, @NotBlank @Size(max=2048) String website,
        @NotNull @Size(max=253) String emailDomain, @NotNull @Size(max=80) String rorId,
        @NotBlank @Size(max=8000) String reason) {}
    public record Edit(@NotNull @Min(0) Integer version, @NotNull @Valid Details details) {}

    @Transactional
    public Map<String,Object> create(Details input, AuthService.Actor actor) {
        requireApplicant(actor);
        var data=normalize(input);
        db.one("SELECT id FROM app_user WHERE id=? FOR UPDATE",actor.id());
        checkDuplicate(data);
        String active=actor.id()+":INSTITUTION:"+AuthService.hash(key(data.name()));
        var previous=db.rows("SELECT id FROM claim WHERE active_key=?",active);
        if (!previous.isEmpty()) throw ApiException.conflict("已有同名机构申请，请在我的申请中继续处理");
        String id=Db.id(); long now=Db.now();
        db.update("""
            INSERT INTO claim(id,user_id,kind,target_id,target_label,evidence,contribution_role,state,version,material_version,active_key,reason,created_at,updated_at)
            VALUES(?,?,'INSTITUTION',?,?,?,'','DRAFT',0,1,?,'',?,?)
            """,id,actor.id(),id,data.name(),data.reason(),active,now,now);
        db.update("INSERT INTO institution_application(claim_id,name,english_name,country,website,email_domain,ror_id) VALUES(?,?,?,?,?,?,?)",
            id,data.name(),data.englishName(),data.country(),data.website(),data.emailDomain(),data.rorId());
        history.created(id,actor.id());
        audit.audit(actor.id(),id,"CREATE",null,"DRAFT","创建私有机构申请草稿");
        return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    @Transactional
    public Map<String,Object> edit(String id, Edit input, AuthService.Actor actor) {
        requireApplicant(actor);
        var claim=db.one("SELECT * FROM claim WHERE id=? FOR UPDATE",id);
        if (!claim.get("userId").equals(actor.id())) throw ApiException.forbidden();
        if (!claim.get("kind").equals("INSTITUTION")) throw ApiException.bad("请选择机构申请");
        if (!Set.of("DRAFT","NEED_MORE_INFO").contains(claim.get("state"))) throw ApiException.conflict("仅草稿或待补充申请可修改机构资料");
        if (((Number)claim.get("version")).intValue()!=input.version()) throw ApiException.conflict("申请已变化，请刷新后重新编辑");
        var data=normalize(input.details());
        checkDuplicate(data);
        db.one("SELECT id FROM app_user WHERE id=? FOR UPDATE",actor.id());
        String active=actor.id()+":INSTITUTION:"+AuthService.hash(key(data.name()));
        if (db.count("SELECT COUNT(*) FROM claim WHERE active_key=? AND id<>?",active,id)>0) throw ApiException.conflict("已有同名机构申请，请继续处理原申请");
        db.update("UPDATE institution_application SET name=?,english_name=?,country=?,website=?,email_domain=?,ror_id=? WHERE claim_id=?",
            data.name(),data.englishName(),data.country(),data.website(),data.emailDomain(),data.rorId(),id);
        db.update("UPDATE claim SET target_label=?,evidence=?,active_key=?,version=version+1,material_version=material_version+1,updated_at=? WHERE id=?",
            data.name(),data.reason(),active,Db.now(),id);
        history.changed(id,actor.id());
        audit.audit(actor.id(),id,"INSTITUTION_MATERIAL_UPDATED",claim.get("state").toString(),claim.get("state").toString(),"更新机构申请资料");
        return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    void validateApplication(String id) { checkDuplicate(application(id)); }
    Map<String,Object> detail(String id) { var data=db.one("SELECT * FROM institution_application WHERE claim_id=?",id);data.put("duplicateCandidates",directory.candidates(new Details(data.get("name").toString(),data.get("englishName").toString(),data.get("country").toString(),data.get("website").toString(),data.get("emailDomain").toString(),data.get("rorId").toString(),""),null));return data; }
    void approve(String id,AuthService.Actor actor,String resolution,String reviewReason) {
        var data=application(id);
        var published=(Map<?,?>)directory.register(new InstitutionDirectoryService.Register("approve-institution:"+id,"INST-"+id,data,reviewReason,data.website(),"DISTINCT".equals(resolution)),actor);String institutionId=published.get("id").toString();
        db.update("UPDATE institution_application SET approved_institution_id=? WHERE claim_id=?",institutionId,id);
    }
    @Transactional
    public Object createDirect(String id,String name,AuthService.Actor actor) {
        return directory.createLegacy(id,name,actor);
    }
    private Details application(String id) {
        var data=detail(id);
        return new Details(data.get("name").toString(),data.get("englishName").toString(),data.get("country").toString(),
            data.get("website").toString(),data.get("emailDomain").toString(),data.get("rorId").toString(),"");
    }
    private static void requireApplicant(AuthService.Actor actor) {
        if (!Set.of("USER","RESEARCHER").contains(actor.role())) throw ApiException.forbidden();
    }
    static String key(String value) { return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+",""); }
    private static String domain(String value) {
        try {
            String host=IDN.toASCII(value.strip().toLowerCase(Locale.ROOT),IDN.USE_STD3_ASCII_RULES).replaceFirst("\\.$","").replaceFirst("^www\\.","");
            if (host.length()>253 || !host.matches("(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{1,62}")) throw new IllegalArgumentException();
            return host;
        } catch (IllegalArgumentException ex) { throw ApiException.bad("请填写有效域名，例如 example.edu.cn"); }
    }
    static String websiteDomain(String value) {
        try {
            URI uri=URI.create(value);
            if (!("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme())) || uri.getHost()==null
                ||uri.getUserInfo()!=null||uri.getPort()>65535||uri.getPort()<-1) throw new IllegalArgumentException();
            return domain(uri.getHost());
        } catch (IllegalArgumentException ex) { throw ApiException.bad("官网须为有效HTTP/HTTPS网址，不能包含登录凭据"); }
    }
    private static Details normalize(Details data) {
        var normalized=normalizeRegistry(data);if(normalized.country().isBlank()||normalized.website().isBlank()||normalized.reason().isBlank()) throw ApiException.bad("机构名称、国家地区、官网和申请理由不能为空");return normalized;
    }
    static Details normalizeRegistry(Details data) {
        if(data==null||data.name()==null||data.englishName()==null||data.country()==null||data.website()==null||data.emailDomain()==null||data.rorId()==null||data.reason()==null||key(data.name()).isEmpty()||data.name().length()>200||data.englishName().length()>200||data.country().length()>100||data.website().length()>2048||data.emailDomain().length()>253||data.rorId().length()>80||data.reason().length()>8000) throw ApiException.bad("机构资料字段无效或过长");
        String website=data.website().strip();if(!website.isBlank()) websiteDomain(website);
        String email=data.emailDomain().isBlank()?"":domain(data.emailDomain());
        String ror=data.rorId().strip().toLowerCase(Locale.ROOT).replaceFirst("^https?://ror\\.org/","").replaceFirst("/$","");
        if (!ror.isEmpty()) {
            if (!ror.matches("0[0-9a-hjkmnp-tv-z]{6}[0-9]{2}")) throw ApiException.bad("ROR ID格式无效");
            long value=0;
            String alphabet="0123456789abcdefghjkmnpqrstvwxyz";
            for (char digit:ror.substring(0,7).toCharArray()) value=value*32+alphabet.indexOf(digit);
            if (98-(value*100)%97!=Integer.parseInt(ror.substring(7))) throw ApiException.bad("ROR ID校验位无效");
        }
        return new Details(data.name().strip(),data.englishName().strip(),data.country().strip(),website,email,ror,data.reason().strip());
    }
    private void checkDuplicate(Details data) {
        directory.checkStrongRor(data,null);
    }
}
