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
    InstitutionService(Db db, ImportService audit,ClaimHistory history) { this.db=db; this.audit=audit;this.history=history; }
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
    Map<String,Object> detail(String id) { return db.one("SELECT * FROM institution_application WHERE claim_id=?",id); }
    void approve(String id) {
        db.one("SELECT id FROM institution_registry_lock WHERE id=1 FOR UPDATE");
        var data=application(id);
        checkDuplicate(data);
        String institutionId="INST-"+Db.id();
        db.update("INSERT INTO institution(id,name) VALUES(?,?)",institutionId,data.name());
        db.update("INSERT INTO institution_profile(institution_id,english_name,country,website,website_domain,email_domain,ror_id) VALUES(?,?,?,?,?,?,?)",
            institutionId,data.englishName(),data.country(),data.website(),websiteDomain(data.website()),data.emailDomain(),data.rorId());
        db.update("UPDATE institution_application SET approved_institution_id=? WHERE claim_id=?",institutionId,id);
    }
    @Transactional
    public Object createDirect(String id,String name,AuthService.Actor actor) {
        actor.admin();
        if (name.strip().isEmpty()) throw ApiException.bad("机构名称不能为空");
        db.one("SELECT id FROM institution_registry_lock WHERE id=1 FOR UPDATE");
        checkDuplicate(new Details(name.strip(),"","","","","",""));
        db.update("INSERT INTO institution(id,name) VALUES(?,?)",id,name.strip());
        audit.audit(actor.id(),id,"INSTITUTION_CREATED",null,null,"管理员新增机构");
        return Map.of("id",id);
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
    private static String websiteDomain(String value) {
        try {
            URI uri=URI.create(value);
            if (!("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme())) || uri.getHost()==null
                ||uri.getUserInfo()!=null||uri.getPort()>65535||uri.getPort()<-1) throw new IllegalArgumentException();
            return domain(uri.getHost());
        } catch (IllegalArgumentException ex) { throw ApiException.bad("官网须为有效HTTP/HTTPS网址，不能包含登录凭据"); }
    }
    private static Details normalize(Details data) {
        if (key(data.name()).isEmpty()||data.country().isBlank()||data.reason().isBlank()) throw ApiException.bad("机构名称、国家地区和申请理由不能为空");
        String website=data.website().strip(); websiteDomain(website);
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
        Set<String> names=new HashSet<>(); names.add(key(data.name()));
        if (!data.englishName().isBlank()) names.add(key(data.englishName()));
        Set<String> domains=new HashSet<>();
        if (!data.website().isBlank()) domains.add(websiteDomain(data.website()));
        if (!data.emailDomain().isBlank()) domains.add(data.emailDomain());
        for (var row:db.rows("SELECT i.id,i.name,p.english_name,p.website_domain,p.email_domain,p.ror_id FROM institution i LEFT JOIN institution_profile p ON p.institution_id=i.id")) {
            boolean match=names.contains(key(row.get("name").toString()))
                || row.get("englishName")!=null && !row.get("englishName").toString().isBlank() && names.contains(key(row.get("englishName").toString()))
                || domains.contains(row.get("websiteDomain")) || domains.contains(row.get("emailDomain"))
                || !data.rorId().isBlank() && data.rorId().equals(row.get("rorId"));
            if (match) throw ApiException.conflict("机构已存在或存在同名/域名/ROR冲突："+row.get("name")+"（"+row.get("id")+"），请核对后选择已有机构");
        }
    }
}
