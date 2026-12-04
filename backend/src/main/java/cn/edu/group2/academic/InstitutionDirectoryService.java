package cn.edu.group2.academic;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;

@Service
public class InstitutionDirectoryService {
    private final Db db;private final ObjectMapper json;
    InstitutionDirectoryService(Db db,ObjectMapper json) {this.db=db;this.json=json;}
    public record Register(@NotBlank @Size(max=100) String requestKey,@Size(max=80) String id,@NotNull @Valid InstitutionService.Details details,@NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl,boolean duplicatesReviewed) {}
    public record Edit(@NotBlank @Size(max=100) String requestKey,@NotNull @Min(0) Integer version,@NotNull @Valid InstitutionService.Details details,@NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl,boolean duplicatesReviewed) {}
    public record State(@NotBlank @Size(max=100) String requestKey,@NotNull @Min(0) Integer version,@NotNull Boolean enabled,@NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl) {}
    public record Merge(@NotBlank @Size(max=100) String requestKey,@NotBlank @Size(max=80) String sourceId,@NotBlank @Size(max=80) String targetId,@NotNull @Min(0) Integer sourceVersion,@NotNull @Min(0) Integer targetVersion,@NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl,boolean duplicateConfirmed) {}
    private static String text(Map<String,Object> row,String key) {return Objects.toString(row.get(key),"");}
    private static int version(Map<String,Object> row) {return ((Number)row.get("version")).intValue();}
    private long latest() {return db.count("SELECT revision FROM catalog_release WHERE id=1");}
    private long release(Long requested) {long latest=latest(),value=requested==null?latest:requested;if(value<0||value>latest) throw new ApiException(410,"RELEASE_UNAVAILABLE","指定机构目录版本不存在");return value;}
    public String canonical(String id,long release) {var rows=db.rows("SELECT canonical_id FROM institution_identity_revision WHERE institution_id=? AND revision<=? AND (valid_to IS NULL OR valid_to>?)",id,release,release);return rows.isEmpty()?id:text(rows.getFirst(),"canonicalId");}
    public Map<String,Object> current(String id) {return profile(id,latest());}
    public String requireSelectable(String id) {var row=current(id);if(!text(row,"state").equals("ACTIVE")||!id.equals(row.get("canonicalId"))) throw ApiException.conflict("机构已停用或归并，请核对状态并明确选择可用规范机构");return id;}
    public Map<String,Object> profile(String id,long revision) {var rows=profiles(revision,id);if(rows.isEmpty()) throw ApiException.notFound();return rows.getFirst();}
    private List<Map<String,Object>> profiles(long revision,String id) {
        var args=new ArrayList<Object>(List.of(revision,revision,revision,revision,revision));if(id!=null) args.add(id);
        return db.rows("SELECT i.id,COALESCE(v.name,i.name) AS name,COALESCE(v.english_name,p.english_name,'') AS english_name,COALESCE(v.country,p.country,'') AS country,"+
            "COALESCE(v.website,p.website,'') AS website,COALESCE(v.website_domain,p.website_domain,'') AS website_domain,COALESCE(v.email_domain,p.email_domain,'') AS email_domain,COALESCE(v.ror_id,p.ror_id,'') AS ror_id,"+
            "COALESCE(v.state,'ACTIVE') AS state,COALESCE(v.version,0) AS version,COALESCE(v.revision,0) AS revision,COALESCE(v.legacy_snapshot,TRUE) AS legacy_snapshot,COALESCE(s.created_revision,0) AS created_revision,COALESCE(m.canonical_id,i.id) AS canonical_id "+
            "FROM institution i LEFT JOIN institution_profile p ON p.institution_id=i.id LEFT JOIN institution_revision v ON v.id=i.id AND v.revision<=? AND (v.valid_to IS NULL OR v.valid_to>?) "+
            "LEFT JOIN institution_identity_revision m ON m.institution_id=i.id AND m.revision<=? AND (m.valid_to IS NULL OR m.valid_to>?) LEFT JOIN institution_state s ON s.institution_id=i.id WHERE COALESCE(s.created_revision,0)<=?"+(id==null?"":" AND i.id=?")+" ORDER BY i.id",args.toArray());
    }
    private List<Map<String,Object>> aliases(long revision) {
        var rows=db.rows("SELECT institution_id,alias_type,alias_text,created_revision,evidence_url,'GOVERNANCE' AS source FROM institution_governance_alias WHERE created_revision<=? ORDER BY created_revision,id",revision);
        rows.addAll(db.rows("SELECT a.target_id AS institution_id,'NAME' AS alias_type,a.alias_text,r.published_revision AS created_revision,a.evidence_url,'MATCH_REVIEW' AS source FROM entity_alias a JOIN match_review r ON r.id=a.review_id WHERE a.kind='INSTITUTION' AND r.published_revision<=? ORDER BY a.created_at,a.id",revision));return rows;
    }
    private Map<String,Object> decorate(Map<String,Object> row,List<Map<String,Object>> all,List<Map<String,Object>> aliases) {
        var result=new LinkedHashMap<>(row);var related=all.stream().filter(r->r.get("canonicalId").equals(row.get("canonicalId"))).map(r->text(r,"id")).toList();result.put("relatedIds",related);result.put("aliases",aliases.stream().filter(a->related.contains(text(a,"institutionId"))).toList());return result;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object page(String q,String state,int page,int size,Long requested) {
        if(q==null||q.length()>200||!Set.of("all","active","disabled").contains(state)||page<0||size<1||size>100) throw ApiException.bad("机构查询、状态或分页参数无效");
        long revision=release(requested);var all=profiles(revision,null);var aliases=aliases(revision);String needle=InstitutionService.key(q.strip().replaceFirst("(?i)^https?://ror\\.org/","").replaceFirst("/$",""));
        var groups=new HashMap<String,List<Map<String,Object>>>();var canonical=new HashMap<String,String>();for(var row:all) {String owner=text(row,"canonicalId");groups.computeIfAbsent(owner,k->new ArrayList<>()).add(row);canonical.put(text(row,"id"),owner);}var groupAliases=new HashMap<String,List<Map<String,Object>>>();for(var alias:aliases) {String owner=canonical.get(text(alias,"institutionId"));if(owner!=null) groupAliases.computeIfAbsent(owner,k->new ArrayList<>()).add(alias);}
        var matches=new ArrayList<Map<String,Object>>();
        for(var row:all) {
            if(!row.get("id").equals(row.get("canonicalId"))||!state.equals("all")&&!text(row,"state").equalsIgnoreCase(state)) continue;
            var related=groups.get(text(row,"id"));
            boolean found=needle.isEmpty()||related.stream().anyMatch(r->List.of("id","name","englishName","rorId").stream().anyMatch(k->InstitutionService.key(text(r,k)).contains(needle)))||groupAliases.getOrDefault(text(row,"id"),List.of()).stream().anyMatch(a->InstitutionService.key(text(a,"aliasText")).contains(needle));
            if(found) matches.add(row);
        }
        matches.sort(Comparator.comparing((Map<String,Object> r)->text(r,"name")).thenComparing(r->text(r,"id")));long offset=(long)page*size;
        var items=offset>=matches.size()?List.of():matches.subList((int)offset,(int)Math.min(offset+size,matches.size())).stream().map(r->decorate(r,all,aliases)).toList();
        return Map.of("items",items,"total",matches.size(),"page",page,"size",size,"revision",revision);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object detail(String id,Long requested) {
        long revision=release(requested);var raw=profile(id,revision);var all=profiles(revision,null);var result=decorate(profile(text(raw,"canonicalId"),revision),all,aliases(revision));
        result.put("requestedId",id);result.put("canonicalId",raw.get("canonicalId"));result.put("merged",!id.equals(raw.get("canonicalId")));result.put("rawProfile",raw);result.put("catalogRevision",revision);result.put("duplicateCandidates",candidates(new InstitutionService.Details(text(result,"name"),text(result,"englishName"),text(result,"country"),text(result,"website"),text(result,"emailDomain"),text(result,"rorId"),""),text(result,"id"),all));return result;
    }
    public List<Map<String,Object>> candidates(InstitutionService.Details data,String exclude) {
        return candidates(data,exclude==null?null:canonical(exclude,latest()),profiles(latest(),null));
    }
    private List<Map<String,Object>> candidates(InstitutionService.Details data,String excluded,List<Map<String,Object>> all) {
        var names=new HashSet<String>();names.add(InstitutionService.key(data.name()));if(!data.englishName().isBlank()) names.add(InstitutionService.key(data.englishName()));var domains=new HashSet<String>();if(!data.website().isBlank()) domains.add(InstitutionService.websiteDomain(data.website()));if(!data.emailDomain().isBlank()) domains.add(data.emailDomain());
        var result=new ArrayList<Map<String,Object>>();for(var row:all) {
            if(row.get("canonicalId").equals(excluded)) continue;var reasons=new ArrayList<String>();if(names.contains(InstitutionService.key(text(row,"name")))||!text(row,"englishName").isBlank()&&names.contains(InstitutionService.key(text(row,"englishName")))) reasons.add("NAME");if(domains.contains(row.get("websiteDomain"))||domains.contains(row.get("emailDomain"))) reasons.add("DOMAIN");
            if(!reasons.isEmpty()) {var item=new LinkedHashMap<>(row);item.put("matchReasons",reasons);result.add(item);}
        }return result;
    }
    private static String candidateNames(List<Map<String,Object>> candidates) {return candidates.stream().limit(10).map(row->row.get("name")+"（"+row.get("id")+"；"+row.get("matchReasons")+"）").reduce((a,b)->a+"；"+b).orElse("");}
    public void checkStrongRor(InstitutionService.Details data,String exclude) {
        if(data.rorId().isBlank()) return;long revision=latest();String excluded=exclude==null?null:canonical(exclude,revision);
        for(var row:profiles(revision,null)) if(!row.get("canonicalId").equals(excluded)&&data.rorId().equals(row.get("rorId"))) throw ApiException.conflict("ROR已对应机构 "+row.get("id")+"，请核对既有规范机构");
        for(var alias:aliases(revision)) if(text(alias,"aliasType").equals("ROR")&&data.rorId().equals(alias.get("aliasText"))&&!canonical(text(alias,"institutionId"),revision).equals(excluded)) throw ApiException.conflict("ROR已保留为既有机构历史标识，请核对旧编号去向");
    }
    private long lock() {long revision=db.count("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");db.one("SELECT id FROM institution_registry_lock WHERE id=1 FOR UPDATE");return revision;}
    private void ensure(String id) {if(db.count("SELECT COUNT(*) FROM institution_state WHERE institution_id=?",id)>0) return;var row=current(id);db.update("INSERT INTO institution_state VALUES(?,'ACTIVE',0,0,0)",id);snapshot(row,0,"ACTIVE",0,true);db.update("INSERT INTO institution_identity_revision VALUES(?,0,NULL,?)",id,id);}
    private Map<String,Object> prior(String key,String hash) {var rows=db.rows("SELECT * FROM institution_change WHERE request_key=?",key);if(rows.isEmpty()) return null;if(!text(rows.getFirst(),"requestHash").equals(hash)) throw ApiException.conflict("请求编号已用于不同的机构操作");return rows.getFirst();}
    private String hash(String action,String id,Object input,AuthService.Actor actor) {return AuthService.hash(json.writeValueAsString(List.of(action,id,input,actor.id())));}
    private void request(String key,String reason,String evidence) {if(key==null||key.isBlank()||key.length()>100||reason==null||reason.isBlank()||reason.length()>2000||evidence==null||evidence.length()>2048) throw ApiException.bad("需提供请求编号、核验理由及证据网址");GovernanceService.validUrl(evidence);}
    private void expected(Map<String,Object> row,Integer expected) {if(expected==null||version(row)!=expected) throw ApiException.conflict("机构版本已变化，请刷新后重新核对");}
    private void rawCanonical(Map<String,Object> row) {if(!row.get("id").equals(row.get("canonicalId"))||text(row,"state").equals("MERGED")) throw ApiException.conflict("该机构已归并，请明确进入规范机构处理");}
    private String change(String key,String hash,String action,String id,String source,String target,long revision,Object before,Object after,String reason,String evidence,AuthService.Actor actor) {
        String event=Db.id();db.update("INSERT INTO institution_change VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",event,key,hash,action,id,source,target,revision,actor.id(),reason.strip(),evidence.strip(),json.writeValueAsString(before),json.writeValueAsString(after),Db.now());
        var subjects=new HashSet<String>();subjects.add(id);if(source!=null) subjects.add(source);if(target!=null) subjects.add(target);for(String subject:subjects) db.update("INSERT INTO institution_change_subject VALUES(?,?)",event,subject);
        db.update("INSERT INTO audit_event(id,actor_id,object_id,action,before_state,after_state,reason,created_at) VALUES(?,?,?,?,NULL,NULL,?,?)",Db.id(),actor.id(),id,"INSTITUTION_"+action,reason.strip(),Db.now());return event;
    }
    private void snapshot(Map<String,Object> data,long revision,String state,int version,boolean legacy) {
        String id=text(data,"id");db.update("UPDATE institution_revision SET valid_to=? WHERE id=? AND valid_to IS NULL AND revision<?",revision,id,revision);
        db.update("INSERT INTO institution_revision VALUES(?,?,NULL,?,?,?,?,?,?,?,?,?,?)",id,revision,text(data,"name"),text(data,"englishName"),text(data,"country"),text(data,"website"),text(data,"websiteDomain"),text(data,"emailDomain"),text(data,"rorId"),state,version,legacy);
        db.update("UPDATE institution_state SET state=?,version=?,revision=? WHERE institution_id=?",state,version,revision,id);
    }
    private void identity(String id,String canonical,long revision) {db.update("UPDATE institution_identity_revision SET valid_to=? WHERE institution_id=? AND valid_to IS NULL AND revision<?",revision,id,revision);db.update("INSERT INTO institution_identity_revision VALUES(?,?,NULL,?)",id,revision,canonical);}
    private void alias(Map<String,Object> row,String event,long revision,String evidence) {
        for(var entry:Map.of("NAME","name","ENGLISH","englishName","ROR","rorId").entrySet()) {String value=text(row,entry.getValue());if(value.isBlank()) continue;String key=InstitutionService.key(value),hash=AuthService.hash(key);if(db.count("SELECT COUNT(*) FROM institution_governance_alias WHERE institution_id=? AND alias_type=? AND alias_hash=?",row.get("id"),entry.getKey(),hash)==0) db.update("INSERT INTO institution_governance_alias VALUES(?,?,?,?,?,?,?,?,?)",Db.id(),row.get("id"),entry.getKey(),value,key,hash,event,revision,evidence);}
    }
    private Map<String,Object> details(String id,InstitutionService.Details data) {var row=new LinkedHashMap<String,Object>();row.put("id",id);row.put("name",data.name());row.put("englishName",data.englishName());row.put("country",data.country());row.put("website",data.website());row.put("websiteDomain",data.website().isBlank()?"":InstitutionService.websiteDomain(data.website()));row.put("emailDomain",data.emailDomain());row.put("rorId",data.rorId());return row;}
    private void writeProfile(String id,InstitutionService.Details data) {db.update("UPDATE institution SET name=? WHERE id=?",data.name(),id);if(db.count("SELECT COUNT(*) FROM institution_profile WHERE institution_id=?",id)==0) db.update("INSERT INTO institution_profile VALUES(?,?,?,?,?,?,?)",id,data.englishName(),data.country(),data.website(),data.website().isBlank()?"":InstitutionService.websiteDomain(data.website()),data.emailDomain(),data.rorId());else db.update("UPDATE institution_profile SET english_name=?,country=?,website=?,website_domain=?,email_domain=?,ror_id=? WHERE institution_id=?",data.englishName(),data.country(),data.website(),data.website().isBlank()?"":InstitutionService.websiteDomain(data.website()),data.emailDomain(),data.rorId(),id);}
    @Transactional
    public Object register(Register input,AuthService.Actor actor) {
        actor.admin();request(input.requestKey(),input.reason(),input.evidenceUrl());return registerInternal(input,actor);
    }
    @Transactional
    public Object createLegacy(String id,String name,AuthService.Actor actor) {
        actor.admin();if(id==null||id.isBlank()||id.length()>80||name==null||name.isBlank()||name.length()>200) throw ApiException.bad("机构ID或名称无效");
        return registerInternal(new Register("legacy-register:"+id,id,new InstitutionService.Details(name,"","","","","","兼容旧管理入口，尚未提供机构来源资料"),"管理员兼容入口新增机构，未提供来源资料","internal:legacy-admin-institutions",false),actor);
    }
    private Object registerInternal(Register input,AuthService.Actor actor) {
        long revision=lock();String hash=hash("REGISTER",Objects.toString(input.id(),""),input,actor);var prior=prior(input.requestKey(),hash);if(prior!=null) return detail(text(prior,"institutionId"),null);
        var data=InstitutionService.normalizeRegistry(input.details());checkStrongRor(data,null);var candidates=candidates(data,null);if(!input.duplicatesReviewed()&&!candidates.isEmpty()) throw ApiException.conflict("存在名称或域名候选，请核对后明确确认独立登记："+candidateNames(candidates));
        String id=input.id()==null||input.id().isBlank()?"INST-"+Db.id():input.id().strip();if(id.length()>80) throw ApiException.bad("机构ID最多80字");db.update("INSERT INTO institution VALUES(?,?)",id,data.name());writeProfile(id,data);long next=revision+1;db.update("INSERT INTO institution_state VALUES(?,'ACTIVE',0,?,?)",id,next,next);snapshot(details(id,data),next,"ACTIVE",0,false);identity(id,id,next);
        change(input.requestKey(),hash,"REGISTER",id,null,null,next,Map.of(),currentAt(id,next),input.reason(),input.evidenceUrl(),actor);db.update("UPDATE catalog_release SET revision=? WHERE id=1",next);return detail(id,next);
    }
    private Map<String,Object> currentAt(String id,long revision) {return profile(id,revision);}
    @Transactional
    public Object edit(String id,Edit input,AuthService.Actor actor) {
        actor.admin();request(input.requestKey(),input.reason(),input.evidenceUrl());long revision=lock();String hash=hash("EDIT",id,input,actor);if(prior(input.requestKey(),hash)!=null) return detail(id,null);ensure(id);var before=current(id);rawCanonical(before);expected(before,input.version());var data=InstitutionService.normalizeRegistry(input.details());checkStrongRor(data,id);var candidates=candidates(data,id);if(!input.duplicatesReviewed()&&!candidates.isEmpty()) throw ApiException.conflict("存在名称或域名候选，请核对后明确确认独立机构："+candidateNames(candidates));
        long next=revision+1;writeProfile(id,data);snapshot(details(id,data),next,text(before,"state"),version(before)+1,false);String event=change(input.requestKey(),hash,"EDIT",id,null,null,next,before,currentAt(id,next),input.reason(),input.evidenceUrl(),actor);alias(before,event,next,input.evidenceUrl());db.update("UPDATE catalog_release SET revision=? WHERE id=1",next);return detail(id,next);
    }
    @Transactional
    public Object state(String id,State input,AuthService.Actor actor) {
        actor.admin();request(input.requestKey(),input.reason(),input.evidenceUrl());long revision=lock();String hash=hash("STATE",id,input,actor);if(prior(input.requestKey(),hash)!=null) return detail(id,null);ensure(id);var before=current(id);rawCanonical(before);expected(before,input.version());if(input.enabled()==null) throw ApiException.bad("请明确启用或停用");String state=input.enabled()?"ACTIVE":"DISABLED";long next=revision+1;snapshot(before,next,state,version(before)+1,false);change(input.requestKey(),hash,input.enabled()?"ENABLE":"DISABLE",id,null,null,next,before,currentAt(id,next),input.reason(),input.evidenceUrl(),actor);db.update("UPDATE catalog_release SET revision=? WHERE id=1",next);return detail(id,next);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object preview(String source,String target,AuthService.Actor actor) {actor.admin();var a=current(source);var b=current(target);mergeable(a,b);long revision=latest();return Map.of("source",detail(source,revision),"target",detail(target,revision),"sourceVersion",a.get("version"),"targetVersion",b.get("version"),"revision",revision,"notes","仅归并重复登记的同一机构；原ID、原名、旧ROR、来源署名、历史目录及全部门户/成果授权保留。真实机构重组、拆分和上下级不得据此归并。");}
    private void mergeable(Map<String,Object> source,Map<String,Object> target) {
        rawCanonical(source);rawCanonical(target);if(source.get("id").equals(target.get("id"))) throw ApiException.bad("源和目标机构不能相同");if(!text(target,"state").equals("ACTIVE")) throw ApiException.conflict("规范目标须为启用机构");
        long revision=latest();var members=new HashSet<String>();var rors=new TreeSet<String>();
        for(var row:profiles(revision,null)) if(row.get("canonicalId").equals(source.get("id"))||row.get("canonicalId").equals(target.get("id"))) {members.add(text(row,"id"));if(!text(row,"rorId").isBlank()) rors.add(text(row,"rorId"));}
        for(var alias:aliases(revision)) if(members.contains(text(alias,"institutionId"))&&text(alias,"aliasType").equals("ROR")&&!text(alias,"aliasText").isBlank()) rors.add(text(alias,"aliasText"));
        if(rors.size()>1) throw ApiException.conflict("规范组的当前或历史ROR强标识冲突，须先厘清依据，不能通过空ROR机构中转归并");
    }

    @Transactional
    public Object merge(Merge input,AuthService.Actor actor) {
        actor.admin();request(input.requestKey(),input.reason(),input.evidenceUrl());long revision=lock();String hash=hash("MERGE",input.sourceId(),input,actor);var prior=prior(input.requestKey(),hash);if(prior!=null) return detail(input.targetId(),null);if(!input.duplicateConfirmed()) throw ApiException.bad("须明确核对这是同一机构的重复登记，不是真实机构重组");ensure(input.sourceId());ensure(input.targetId());var source=current(input.sourceId());var target=current(input.targetId());expected(source,input.sourceVersion());expected(target,input.targetVersion());mergeable(source,target);
        var members=profiles(revision,null).stream().filter(r->r.get("canonicalId").equals(input.sourceId())).toList();long next=revision+1;
        for(var member:members) {ensure(text(member,"id"));snapshot(member,next,"MERGED",version(member)+1,false);identity(text(member,"id"),input.targetId(),next);}
        snapshot(target,next,"ACTIVE",version(target)+1,false);String event=change(input.requestKey(),hash,"MERGE",input.targetId(),input.sourceId(),input.targetId(),next,Map.of("source",source,"target",target,"members",members),Map.of("target",currentAt(input.targetId(),next),"relatedIds",profiles(next,null).stream().filter(r->r.get("canonicalId").equals(input.targetId())).map(r->r.get("id")).toList()),input.reason(),input.evidenceUrl(),actor);
        for(var member:members) {alias(member,event,next,input.evidenceUrl());if(!member.get("id").equals(input.sourceId())) db.update("INSERT INTO institution_change_subject VALUES(?,?)",event,member.get("id"));}db.update("UPDATE catalog_release SET revision=? WHERE id=1",next);return detail(input.targetId(),next);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object history(String id,AuthService.Actor actor) {actor.admin();db.one("SELECT id FROM institution WHERE id=?",id);var events=db.rows("SELECT c.* FROM institution_change c JOIN institution_change_subject s ON s.change_id=c.id WHERE s.institution_id=? ORDER BY c.revision,c.id",id);for(var row:events) {row.put("before",json.readTree(text(row,"beforeJson")));row.put("after",json.readTree(text(row,"afterJson")));row.remove("beforeJson");row.remove("afterJson");row.remove("requestHash");}return Map.of("id",id,"events",events,"profiles",db.rows("SELECT * FROM institution_revision WHERE id=? ORDER BY revision",id),"identities",db.rows("SELECT * FROM institution_identity_revision WHERE institution_id=? ORDER BY revision",id),"aliases",aliases(latest()).stream().filter(a->a.get("institutionId").equals(id)).toList());}
}
