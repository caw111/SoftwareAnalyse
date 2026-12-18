package cn.edu.group2.academic;

import java.util.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;

@Service
public class MatchReviewService {
    private final Db db;private final GovernanceService governance;private final ImportService audit;private final ObjectMapper json;private final InstitutionDirectoryService institutions;
    MatchReviewService(Db db,GovernanceService governance,ImportService audit,ObjectMapper json,InstitutionDirectoryService institutions) {this.db=db;this.governance=governance;this.audit=audit;this.json=json;this.institutions=institutions;}
    public record Create(@NotBlank String kind,@NotBlank @Size(max=36) String workId,@Min(0) int position,
        @NotBlank @Size(max=80) String targetId,@NotNull @Min(0) Long baseRevision,@NotBlank @Size(max=2000) String aliasText,
        @NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl) {}
    public record Decision(@NotNull @Min(0) Integer version,@NotBlank String action,@NotBlank @Size(max=2000) String reason) {}
    public record Refresh(@NotNull @Min(0) Integer version,@NotNull @Min(0) Long baseRevision,@NotBlank @Size(max=2000) String reason) {}
    private static void kind(String kind) {if(!Set.of("PERSON","INSTITUTION").contains(kind)) throw ApiException.bad("请选择人物或机构署名复核");}
    private static void paging(int page,int size) {if(page<0||size<1||size>100||(long)page*size>=10000) throw ApiException.bad("分页须在1至100条、10000条窗口以内");}
    private static String text(Map<String,Object> row,String field) {return GovernanceService.text(row,field);}
    private static String aliasHash(String value) {return AuthService.hash(InstitutionService.key(value));}
    private Map<String,Object> page(List<Map<String,Object>> items,long total,int page,int size) {return Map.of("items",items,"total",total,"page",page,"size",size);}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=30)
    public Object sources(String kind,String workId,int page,int size,boolean quick,AuthService.Actor actor) {
        actor.admin();kind(kind);paging(page,size);
        String filter=" FROM contributor c JOIN work w ON w.id=c.work_id WHERE w.lifecycle_state<>'DELETED' AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=w.id)";
        filter+=kind.equals("PERSON")?" AND c.scholar_id IS NULL":" AND c.raw_affiliations_json<>'[]'";
        var args=new ArrayList<Object>();if(!workId.isBlank()) {filter+=" AND w.id=?";args.add(workId);}
        // The web queue only needs a next-page flag. Follow the contributor primary key
        // so a page never requires sorting the entire catalog by the work's creation time.
        // The default retains the exact count and ordering expected by the desktop client.
        String order=quick?"c.work_id,c.position":"w.created_at DESC,w.id,c.position";
        var paged=new ArrayList<>(args);
        paged.add(quick?size+1:size);
        paged.add((long)page*size);
        var rows=db.rows("SELECT c.*,w.title,w.type,w.simulated,w.revision AS base_revision"+filter+" ORDER BY "+order+" LIMIT ? OFFSET ?",paged.toArray());
        var items=rows.subList(0,Math.min(size,rows.size()));
        for(var row:items) enrichSource(row);
        if(!quick) return page(items,db.count("SELECT COUNT(*)"+filter,args.toArray()),page,size);
        boolean more=rows.size()>size;
        boolean atLimit=(long)(page+1)*size>=10000;
        return Map.of("items",items,"page",page,"size",size,"hasMore",more&&!atLimit,"windowEnd",more&&atLimit);
    }
    private void enrichSource(Map<String,Object> row) {
        var raw=rawAffiliations(row);row.put("rawAffiliations",raw);
        var mapped=db.rows("SELECT a.source_text,a.institution_id,i.name AS institution_name FROM contributor_affiliation a JOIN institution i ON i.id=a.institution_id WHERE a.work_id=? AND a.position=? ORDER BY a.source_text",row.get("workId"),row.get("position"));row.put("affiliationMatches",mapped);
        row.put("unmatchedAffiliations",raw.stream().filter(name->mapped.stream().noneMatch(m->InstitutionService.key(text(m,"sourceText")).equals(InstitutionService.key(name)))).toList());
    }
    @SuppressWarnings("unchecked")
    private List<String> rawAffiliations(Map<String,Object> row) {return ((List<Object>)json.readValue(text(row,"rawAffiliationsJson"),List.class)).stream().map(v->v instanceof Map<?,?> m?Objects.toString(m.get("name"),""):Objects.toString(v,"")).filter(v->!v.isBlank()).toList();}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object candidates(String kind,String alias,String query,String dataset,int page,int size,AuthService.Actor actor) {
        actor.admin();kind(kind);paging(page,size);if(alias.length()>2000||query.length()>2000||!Set.of("real","demo").contains(dataset)) throw ApiException.bad("候选检索条件无效");
        String needle=(query.isBlank()?alias:query).strip();var args=new ArrayList<Object>();
        String table=kind.equals("PERSON")?"scholar":"institution";
        String filter=" FROM "+table+" t WHERE (LOWER(t.name) LIKE ? ESCAPE '!' OR t.id=? OR EXISTS(SELECT 1 FROM entity_alias a WHERE a.kind=? AND a.target_id=t.id AND a.alias_hash=?))";
        args.add("%"+needle.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");args.add(needle);args.add(kind);args.add(aliasHash(needle));
        if(kind.equals("PERSON")) {filter+=" AND t.simulated=?";args.add(dataset.equals("demo"));}
        else filter+=" AND NOT EXISTS(SELECT 1 FROM institution_state ist WHERE ist.institution_id=t.id AND ist.state<>'ACTIVE')";
        long total=db.count("SELECT COUNT(*)"+filter,args.toArray());var paged=new ArrayList<>(args);paged.add(size);paged.add((long)page*size);
        var items=db.rows("SELECT t.id"+filter+" ORDER BY t.name,t.id LIMIT ? OFFSET ?",paged.toArray()).stream().map(row->target(kind,text(row,"id"),false)).toList();
        for(var item:items) item.put("confirmedAliases",db.rows("SELECT alias_text,evidence_url,reason FROM entity_alias WHERE kind=? AND target_id=? ORDER BY created_at,id",kind,item.get("id")));
        return page(items,total,page,size);
    }
    private Map<String,Object> target(String kind,String id,boolean lock) {
        if(kind.equals("PERSON")) {
            db.one("SELECT id FROM scholar WHERE id=?"+(lock?" FOR UPDATE":""),id);
            if(lock) db.rows("SELECT scholar_id FROM scholar_profile WHERE scholar_id=? FOR UPDATE",id);
            var value=db.one("SELECT s.*,i.name AS institution_name,p.orcid,p.source_url FROM scholar s LEFT JOIN institution i ON i.id=s.institution_id LEFT JOIN scholar_profile p ON p.scholar_id=s.id WHERE s.id=?",id);
            var orcids=new TreeSet<String>();if(!text(value,"orcid").isBlank()) orcids.add(ProfileService.normalizeOrcid(text(value,"orcid")));
            for(var row:db.rows("SELECT DISTINCT orcid FROM contributor WHERE scholar_id=? AND orcid IS NOT NULL AND orcid<>''",id)) orcids.add(ProfileService.normalizeOrcid(text(row,"orcid")));
            value.put("sourceOrcids",orcids);return value;
        }
        db.one("SELECT id FROM institution WHERE id=?"+(lock?" FOR UPDATE":""),id);
        if(lock) db.rows("SELECT institution_id FROM institution_profile WHERE institution_id=? FOR UPDATE",id);
        if(lock) institutions.requireSelectable(id);
        return institutions.current(id);
    }
    private String targetHash(Map<String,Object> target) {return AuthService.hash(json.writeValueAsString(new TreeMap<>(target)));}
    private Map<String,Object> source(String workId,int position,long revision) {
        var work=db.one("SELECT id,title,type,simulated,revision,lifecycle_state FROM work WHERE id=? FOR UPDATE",workId);
        if(text(work,"lifecycleState").equals("DELETED")||db.count("SELECT COUNT(*) FROM work_redirect_current WHERE source_id=?",workId)>0) throw ApiException.conflict("已删除或归并的成果不能建立或采纳署名复核");
        if(((Number)work.get("revision")).longValue()!=revision) throw ApiException.conflict("来源成果已修订，请核对最新署名后刷新提案");
        var row=db.one("SELECT * FROM contributor WHERE work_id=? AND position=?",workId,position);enrichSource(row);row.put("work",work);return row;
    }
    private void validateMatch(String kind,Map<String,Object> source,Map<String,Object> target,String alias) {
        if(kind.equals("PERSON")) {
            if(!text(source,"scholarId").isBlank()) throw ApiException.conflict("该署名已有人物ID；纠正现有关系须使用完整元数据修订");
            if(!InstitutionService.key(text(source,"name")).equals(InstitutionService.key(alias))) throw ApiException.bad("别名必须来自该条贡献的原始姓名");
            @SuppressWarnings("unchecked") var work=(Map<String,Object>)source.get("work");if(!Objects.equals(work.get("simulated"),target.get("simulated"))) throw ApiException.bad("人物与成果的真实/模拟范围不一致");
            @SuppressWarnings("unchecked") var orcids=(Set<String>)target.get("sourceOrcids");
            String orcid=text(source,"orcid");if(!orcid.isBlank()&&!orcids.isEmpty()&&(!orcids.contains(ProfileService.normalizeOrcid(orcid))||orcids.size()>1)) throw ApiException.conflict("来源ORCID与目标人物的强标识冲突，请先核查标识");
        } else {
            if(rawAffiliations(source).stream().noneMatch(name->InstitutionService.key(name).equals(InstitutionService.key(alias)))) throw ApiException.bad("机构别名必须逐条选择该贡献的来源机构原文");
            @SuppressWarnings("unchecked") var matches=(List<Map<String,Object>>)source.get("affiliationMatches");
            if(matches.stream().anyMatch(m->InstitutionService.key(text(m,"sourceText")).equals(InstitutionService.key(alias)))) throw ApiException.conflict("此条来源机构已复核；更改已确认映射须使用完整修订");
        }
    }
    private String basis(Map<String,Object> source,Map<String,Object> target) {return json.writeValueAsString(Map.of("source",source,"target",target));}
    @Transactional
    public Object create(Create input,AuthService.Actor actor) {
        actor.admin();kind(input.kind());GovernanceService.validUrl(input.evidenceUrl());db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        var source=source(input.workId(),input.position(),input.baseRevision());var target=target(input.kind(),input.targetId(),true);validateMatch(input.kind(),source,target,input.aliasText());
        String active=AuthService.hash(input.kind()+":"+input.workId()+":"+input.position()+":"+aliasHash(input.aliasText())+":"+input.targetId());
        if(db.count("SELECT COUNT(*) FROM match_review WHERE active_key=?",active)>0) throw ApiException.conflict("相同来源和目标已有待复核提案，请处理原提案");
        String id=Db.id(),basis=basis(source,target);long now=Db.now();
        db.update("INSERT INTO match_review(id,kind,work_id,contributor_position,target_id,base_revision,target_hash,alias_text,reason,evidence_url,basis_json,state,version,active_key,created_by,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,'OPEN',0,?,?,?,?)",id,input.kind(),input.workId(),input.position(),input.targetId(),input.baseRevision(),targetHash(target),input.aliasText(),input.reason(),input.evidenceUrl(),basis,active,actor.id(),now,now);
        event(id,0,actor,"CREATE","OPEN",input.reason(),basis);audit.audit(actor.id(),id,"MATCH_CREATED",null,"OPEN",input.reason());return detail(id,actor);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object reviews(String kind,String state,int page,int size,AuthService.Actor actor) {
        actor.admin();paging(page,size);var args=new ArrayList<Object>();String filter=" FROM match_review r JOIN work w ON w.id=r.work_id WHERE 1=1";
        if(!kind.isBlank()) {kind(kind);filter+=" AND r.kind=?";args.add(kind);}
        if(!state.isBlank()) {if(!Set.of("OPEN","ADOPTED","KEPT","REJECTED").contains(state)) throw ApiException.bad("无效复核状态");filter+=" AND r.state=?";args.add(state);}
        long total=db.count("SELECT COUNT(*)"+filter,args.toArray());var paged=new ArrayList<>(args);paged.add(size);paged.add((long)page*size);
        return page(db.rows("SELECT r.id,r.kind,r.work_id,r.contributor_position,r.target_id,r.alias_text,r.state,r.version,r.created_at,r.updated_at,w.title"+filter+" ORDER BY r.created_at DESC,r.id DESC LIMIT ? OFFSET ?",paged.toArray()),total,page,size);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object detail(String id,AuthService.Actor actor) {
        actor.admin();var value=db.one("SELECT * FROM match_review WHERE id=?",id);value.put("basis",json.readTree(value.remove("basisJson").toString()));
        value.put("events",db.rows("SELECT * FROM match_review_event WHERE review_id=? ORDER BY version",id).stream().map(event->{event.put("basis",json.readTree(event.remove("basisJson").toString()));return event;}).toList());
        value.put("currentRevision",db.count("SELECT revision FROM work WHERE id=?",value.get("workId")));value.put("currentWork",governance.document(text(value,"workId")));value.put("currentTarget",target(text(value,"kind"),text(value,"targetId"),false));return value;
    }
    private void open(Map<String,Object> review,int version) {if(!text(review,"state").equals("OPEN")||((Number)review.get("version")).intValue()!=version) throw ApiException.conflict("复核状态或版本已变化，请刷新后重试");}
    @Transactional
    public Object refresh(String id,Refresh input,AuthService.Actor actor) {
        actor.admin();db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");var review=db.one("SELECT * FROM match_review WHERE id=? FOR UPDATE",id);open(review,input.version());
        var source=source(text(review,"workId"),((Number)review.get("contributorPosition")).intValue(),input.baseRevision());var target=target(text(review,"kind"),text(review,"targetId"),true);validateMatch(text(review,"kind"),source,target,text(review,"aliasText"));
        String basis=basis(source,target);int version=input.version()+1;
        db.update("UPDATE match_review SET base_revision=?,target_hash=?,basis_json=?,version=?,updated_at=? WHERE id=?",input.baseRevision(),targetHash(target),basis,version,Db.now(),id);
        event(id,version,actor,"REFRESH","OPEN",input.reason(),basis);audit.audit(actor.id(),id,"MATCH_REFRESHED","OPEN","OPEN",input.reason());return detail(id,actor);
    }
    @Transactional
    public Object decide(String id,Decision input,AuthService.Actor actor) {
        actor.admin();if(!Set.of("ADOPT","KEEP","REJECT").contains(input.action())) throw ApiException.bad("请选择采纳、保留未匹配或驳回");
        db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");var review=db.one("SELECT * FROM match_review WHERE id=? FOR UPDATE",id);
        if(!text(review,"state").equals("OPEN")&&((Number)review.get("version")).intValue()==input.version()+1&&db.count("SELECT COUNT(*) FROM match_review_event WHERE review_id=? AND version=? AND actor_id=? AND action=? AND reason=?",id,input.version()+1,actor.id(),input.action(),input.reason())==1) return detail(id,actor);
        open(review,input.version());long revision=((Number)review.get("baseRevision")).longValue();String kind=text(review,"kind"),workId=text(review,"workId");
        String state=switch(input.action()) {case "ADOPT"->"ADOPTED";case "KEEP"->"KEPT";default->"REJECTED";};
        if(input.action().equals("ADOPT")) {
            var source=source(workId,((Number)review.get("contributorPosition")).intValue(),revision);var target=target(kind,text(review,"targetId"),true);
            if(!targetHash(target).equals(text(review,"targetHash"))) throw ApiException.conflict("目标资料已变化，请重新比较并显式刷新提案");validateMatch(kind,source,target,text(review,"aliasText"));
            var proposal=proposal(workId,source,review);revision=governance.apply(workId,revision,proposal,input.reason(),text(review,"evidenceUrl"),true,actor);
            if(db.count("SELECT COUNT(*) FROM entity_alias WHERE kind=? AND target_id=? AND alias_hash=?",kind,review.get("targetId"),aliasHash(text(review,"aliasText")))==0)
                db.update("INSERT INTO entity_alias(id,kind,target_id,alias_text,alias_hash,review_id,confirmed_by,reason,evidence_url,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",Db.id(),kind,review.get("targetId"),review.get("aliasText"),aliasHash(text(review,"aliasText")),id,actor.id(),input.reason(),review.get("evidenceUrl"),Db.now());
        }
        db.update("UPDATE match_review SET state=?,version=version+1,published_revision=?,active_key=NULL,resolved_by=?,updated_at=? WHERE id=?",state,input.action().equals("ADOPT")?revision:null,actor.id(),Db.now(),id);
        event(id,input.version()+1,actor,input.action(),state,input.reason(),text(review,"basisJson"));audit.audit(actor.id(),id,"MATCH_"+input.action(),"OPEN",state,input.reason());return detail(id,actor);
    }
    private ImportService.WorkInput proposal(String id,Map<String,Object> source,Map<String,Object> review) {
        var work=governance.document(id);var people=new ArrayList<>(work.contributors());var positions=db.rows("SELECT position FROM contributor WHERE work_id=? ORDER BY position",id);
        int index=-1;for(int i=0;i<positions.size();i++) if(Objects.equals(positions.get(i).get("position"),source.get("position"))) {index=i;break;}
        if(index<0) throw ApiException.conflict("来源贡献位置已变化");var p=people.get(index);String target=text(review,"targetId");boolean person=text(review,"kind").equals("PERSON");
        var mappings=new ArrayList<>(p.affiliationMatches()==null?List.<ImportService.AffiliationMatch>of():p.affiliationMatches());if(!person) {
            String original=p.rawAffiliations().stream().filter(raw->InstitutionService.key(raw).equals(InstitutionService.key(text(review,"aliasText")))).findFirst().orElseThrow(()->ApiException.conflict("来源机构原文已变化"));
            mappings.add(new ImportService.AffiliationMatch(original,target));
        }
        people.set(index,new ImportService.Contributor(person?target:p.scholarId(),p.name(),p.role(),!person&&ImportService.blank(p.institutionId())?target:p.institutionId(),p.orcid(),p.rawAffiliations(),mappings));
        var institutions=new LinkedHashSet<>(work.institutionIds());if(!person) institutions.add(target);
        return new ImportService.WorkInput(work.type(),work.title(),work.date(),work.doi(),work.identifier(),work.identifierType(),work.authority(),work.abstractText(),work.venue(),work.citationCount(),work.citationSource(),work.oaStatus(),work.simulated(),work.sourceKey(),work.sourceUrl(),people,new ArrayList<>(institutions),work.fields(),work.details());
    }
    private void event(String id,int version,AuthService.Actor actor,String action,String state,String reason,String basis) {db.update("INSERT INTO match_review_event(id,review_id,version,actor_id,action,state,reason,basis_json,created_at) VALUES(?,?,?,?,?,?,?,?,?)",Db.id(),id,version,actor.id(),action,state,reason,basis,Db.now());}
}
