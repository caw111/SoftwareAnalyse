package cn.edu.group2.academic;

import java.net.URI;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;

@Service
public class GovernanceService {
    private final Db db;private final ImportService imports;private final ObjectMapper json;private final Validator validator;private final CatalogRevisionStore snapshots;private final SearchIndexService index;
    private final CatalogReleaseService releases;
    GovernanceService(Db db,ImportService imports,ObjectMapper json,Validator validator,CatalogRevisionStore snapshots,SearchIndexService index,CatalogReleaseService releases) {this.db=db;this.imports=imports;this.json=json;this.validator=validator;this.snapshots=snapshots;this.index=index;this.releases=releases;}
    public record Revision(@NotNull @Min(0) Long baseRevision,@NotNull @Valid ImportService.WorkInput work,
        @NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl,boolean locked) {}
    public record Decision(@NotNull @Min(0) Integer version,@NotNull @Min(0) Long baseRevision,@NotBlank String action,
        @NotBlank @Size(max=2000) String reason,boolean locked) {}
    public record Lock(@NotNull @Min(0) Long baseRevision,boolean locked,@NotBlank @Size(max=2000) String reason) {}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object template(String id) {
        if(db.count("SELECT COUNT(*) FROM work_redirect_current WHERE source_id=?",id)>0) throw ApiException.conflict("成果已归并，请进入规范成果修订");
        var current=db.one("SELECT revision,metadata_locked FROM work WHERE id=?",id);return Map.of("baseRevision",current.get("revision"),"locked",current.get("metadataLocked"),"work",document(id));
    }
    @SuppressWarnings("unchecked")
    ImportService.WorkInput document(String id) {
        var work=db.one("SELECT * FROM work WHERE id=?",id);
        var matches=new HashMap<Integer,List<ImportService.AffiliationMatch>>();
        for(var row:db.rows("SELECT position,source_text,institution_id FROM contributor_affiliation WHERE work_id=? ORDER BY position,source_hash",id)) matches.computeIfAbsent(((Number)row.get("position")).intValue(),position->new ArrayList<>()).add(new ImportService.AffiliationMatch(text(row,"sourceText"),text(row,"institutionId")));
        var people=db.rows("SELECT * FROM contributor WHERE work_id=? ORDER BY position",id).stream().map(person->new ImportService.Contributor(
            text(person,"scholarId"),text(person,"name"),text(person,"role"),text(person,"institutionId"),text(person,"orcid"),json.readValue(text(person,"rawAffiliationsJson"),List.class),matches.getOrDefault(((Number)person.get("position")).intValue(),List.of()))).toList();
        return new ImportService.WorkInput(text(work,"type"),text(work,"title"),text(work,"dateValue"),text(work,"doi"),text(work,"identifier"),text(work,"identifierType"),text(work,"authority"),
            text(work,"abstractText"),text(work,"venue"),work.get("citationCount")==null?null:((Number)work.get("citationCount")).intValue(),text(work,"citationSource"),text(work,"oaStatus"),Boolean.TRUE.equals(work.get("simulated")),
            text(work,"primarySourceKey"),sourceUrl(id),people,db.rows("SELECT institution_id FROM work_institution WHERE work_id=? ORDER BY institution_id",id).stream().map(row->text(row,"institutionId")).toList(),
            db.rows("SELECT field_name FROM work_field WHERE work_id=? ORDER BY field_name",id).stream().map(row->text(row,"fieldName")).toList(),json.readValue(text(work,"detailsJson"),Map.class));
    }
    private String sourceUrl(String id) {
        var source=db.rows("SELECT source_url FROM source_record WHERE work_id=? AND accepted=TRUE ORDER BY fetched_at DESC,id DESC LIMIT 1",id);
        return source.isEmpty()?"https://example.org/metadata/"+id:text(source.getFirst(),"sourceUrl");
    }
    static String text(Map<String,Object> row,String field) {return Objects.toString(row.get(field),"");}
    void validate(ImportService.WorkInput work) {
        if(work==null||!validator.validate(work).isEmpty()) throw ApiException.bad("修订字段长度或格式无效");
        ImportService.normalize(work,"人工审核修订");
        if(json.writeValueAsString(work.details()).length()>16000) throw ApiException.bad("类型资料过长");
        for(var person:work.contributors()) {
            if(!ImportService.blank(person.scholarId())&&db.count("SELECT COUNT(*) FROM scholar WHERE id=? AND simulated=?",person.scholarId(),work.simulated())!=1) throw ApiException.bad("人物ID不存在或数据集不符");
            if(!ImportService.blank(person.institutionId())&&db.count("SELECT COUNT(*) FROM institution WHERE id=?",person.institutionId())!=1) throw ApiException.bad("贡献机构不存在");
            if(!ImportService.blank(person.orcid())) ProfileService.normalizeOrcid(person.orcid());
            for(var match:person.affiliationMatches()) if(db.count("SELECT COUNT(*) FROM institution WHERE id=?",match.institutionId())!=1) throw ApiException.bad("机构原文映射的规范机构不存在");
        }
        for(String institution:work.institutionIds()) if(db.count("SELECT COUNT(*) FROM institution WHERE id=?",institution)!=1) throw ApiException.bad("成果机构不存在");
    }
    static void validUrl(String value) {
        try {var uri=URI.create(value);if(!Set.of("http","https").contains(Objects.toString(uri.getScheme(),"").toLowerCase(Locale.ROOT))||uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getPort()<-1||uri.getPort()>65535) throw new IllegalArgumentException();}
        catch(IllegalArgumentException ex) {throw ApiException.bad("证据来源须为有效HTTP/HTTPS地址，不能包含登录凭据");}
    }
    @Transactional
    public Object revise(String id,Revision input,AuthService.Actor actor) {
        actor.admin();return apply(id,input.baseRevision(),input.work(),input.reason(),input.evidenceUrl(),input.locked(),actor);
    }
    long apply(String id,long expected,ImportService.WorkInput proposal,String reason,String evidence,boolean locked,AuthService.Actor actor) {
        actor.admin();validUrl(evidence);validate(proposal);
        long release=db.count("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        var current=db.one("SELECT * FROM work WHERE id=? FOR UPDATE",id);
        if(db.count("SELECT COUNT(*) FROM work_redirect_current WHERE source_id=?",id)>0) throw ApiException.conflict("成果已归并，请核对规范成果");
        if(current.get("lifecycleState").equals("DELETED")) throw ApiException.conflict("请先有依据地恢复成果，再修订公共元数据");
        if(((Number)current.get("revision")).longValue()!=expected) throw ApiException.conflict("成果已修订，请刷新比较后重新处理");
        if(!current.get("simulated").equals(proposal.simulated())) throw ApiException.bad("修订不能改变真实/模拟数据集");
        String source=text(current,"primarySourceName"),key=text(current,"primarySourceKey");
        var work=new ImportService.WorkInput(proposal.type(),proposal.title(),proposal.date(),proposal.doi(),proposal.identifier(),proposal.identifierType(),proposal.authority(),proposal.abstractText(),proposal.venue(),proposal.citationCount(),proposal.citationSource(),proposal.oaStatus(),proposal.simulated(),key,proposal.sourceUrl(),proposal.contributors(),proposal.institutionIds(),proposal.fields(),proposal.details(),null,current.get("sourceUpdatedAt") instanceof Number time?time.longValue():null);
        var normalized=ImportService.normalize(work,source);
        if(db.count("SELECT COUNT(*) FROM work WHERE canonical_key=? AND id<>?",normalized.key(),id)>0) throw ApiException.conflict("新标识对应另一条成果，请先人工核对或使用归并治理");
        String role=switch(work.type()) {case "PAPER"->"AUTHOR";case "PATENT"->"INVENTOR";case "PROJECT"->"PI";default->"AWARDEE";};
        if(db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=? AND contribution_role<>?",id,role)>0) throw ApiException.conflict("类型修改与已确认贡献角色冲突，请先有依据地纠正关系");
        var before=document(id);String change=Db.id();long next=release+1,now=Db.now();
        imports.writeCurrent(work,normalized,id,current,imports.materialHash(work,normalized),source,next,now,false);
        db.update("UPDATE work SET metadata_locked=? WHERE id=?",locked,id);
        String raw=json.writeValueAsString(work),checksum=AuthService.hash(raw),sourceId=Db.id();
        db.update("INSERT INTO source_record(id,work_id,source_name,source_key,source_url,checksum,raw_json,fetched_at,revision,accepted,normalized_json) VALUES(?,?,'管理员审核修订',?,?,?,?,?,?,TRUE,?)",
            sourceId,id,change,evidence,checksum,raw,now,next,raw);
        db.update("INSERT INTO governance_change(id,work_id,base_revision,published_revision,before_json,after_json,actor_id,reason,evidence_url,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
            change,id,expected,next,json.writeValueAsString(before),raw,actor.id(),reason,evidence,now);
        snapshots.publish(id,next);index.index(id,next);releases.publish(next);
        imports.audit(actor.id(),id,"METADATA_REVISED",Long.toString(expected),Long.toString(next),reason);return next;
    }
    @Transactional
    public Object lock(String id,Lock input,AuthService.Actor actor) {
        actor.admin();db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");var current=db.one("SELECT revision FROM work WHERE id=? FOR UPDATE",id);
        if(db.count("SELECT COUNT(*) FROM work_redirect_current WHERE source_id=?",id)>0) throw ApiException.conflict("请按规范成果设置锁定");
        if(((Number)current.get("revision")).longValue()!=input.baseRevision()) throw ApiException.conflict("成果已变化，请刷新后设置锁定");
        db.update("UPDATE work SET metadata_locked=? WHERE id=?",input.locked(),id);imports.audit(actor.id(),id,input.locked()?"METADATA_LOCKED":"METADATA_UNLOCKED",null,null,input.reason());return Map.of("id",id,"locked",input.locked());
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object conflict(String id,AuthService.Actor actor) {
        actor.admin();var conflict=db.one("SELECT * FROM metadata_conflict WHERE id=?",id);String workId=text(conflict,"workId");
        conflict.put("current",document(workId));conflict.put("currentRevision",db.count("SELECT revision FROM work WHERE id=?",workId));
        conflict.put("locked",Boolean.TRUE.equals(db.one("SELECT metadata_locked FROM work WHERE id=?",workId).get("metadataLocked")));
        conflict.put("candidate",candidate(conflict));conflict.put("source",db.one("SELECT source_name,source_key,source_url,checksum,source_updated_at,fetched_at FROM source_record WHERE id=?",conflict.get("sourceId")));
        return conflict;
    }
    private ImportService.WorkInput candidate(Map<String,Object> conflict) {
        if(conflict.get("candidateJson")!=null) return json.readValue(text(conflict,"candidateJson"),ImportService.WorkInput.class);
        var proposed=db.rows("SELECT normalized_json FROM source_processing WHERE source_id=? ORDER BY created_at DESC,id DESC LIMIT 1",conflict.get("sourceId"));
        if(proposed.isEmpty()) proposed=db.rows("SELECT normalized_json FROM source_record WHERE id=?",conflict.get("sourceId"));
        if(proposed.isEmpty()||proposed.getFirst().get("normalizedJson")==null) throw ApiException.conflict("旧来源缺少规范化提案，请基于原文建立明确修订");
        return json.readValue(text(proposed.getFirst(),"normalizedJson"),ImportService.WorkInput.class);
    }
    @Transactional
    public Object decide(String id,Decision input,AuthService.Actor actor) {
        actor.admin();db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        var conflict=db.one("SELECT * FROM metadata_conflict WHERE id=? FOR UPDATE",id);String workId=text(conflict,"workId");
        long current=db.count("SELECT revision FROM work WHERE id=? FOR UPDATE",workId);
        if(!conflict.get("state").equals("OPEN")||((Number)conflict.get("version")).intValue()!=input.version()||current!=input.baseRevision()) throw ApiException.conflict("冲突或成果版本已变化，请刷新比较后重试");
        String state;long revision=current;
        switch(input.action()) {
            case "ADOPT" -> {
                var proposal=candidate(conflict);
                if(!Objects.equals(conflict.get("observedWorkRevision"),current)) throw ApiException.conflict("提案基于旧成果，请建立新的纠错修订而非直接采纳");
                if(text(conflict,"reason").equals("SOURCE_IDENTITY_CONFLICT")) throw ApiException.conflict("强标识冲突须走归并或明确修订，不能直接采纳");
                String evidence=text(db.one("SELECT source_url FROM source_record WHERE id=?",conflict.get("sourceId")),"sourceUrl");
                revision=apply(workId,current,proposal,input.reason(),evidence,input.locked(),actor);state="ADOPTED";
                db.update("UPDATE source_record SET accepted=TRUE,revision=? WHERE id=? AND accepted=FALSE",revision,conflict.get("sourceId"));
            }
            case "KEEP" -> {state="KEPT";db.update("UPDATE work SET metadata_locked=? WHERE id=?",input.locked(),workId);}
            case "REJECT" -> {state="REJECTED";db.update("UPDATE work SET metadata_locked=? WHERE id=?",input.locked(),workId);}
            default -> throw ApiException.bad("请明确选择采纳、保留当前或驳回");
        }
        db.update("UPDATE metadata_conflict SET state=?,version=version+1,resolved_by=?,resolution_reason=?,resolved_at=?,resolved_revision=? WHERE id=?",state,actor.id(),input.reason(),Db.now(),revision,id);
        imports.audit(actor.id(),workId,"CONFLICT_"+input.action(),"OPEN",state,input.reason());return Map.of("id",id,"state",state,"revision",revision);
    }
    public Object changes(String id,AuthService.Actor actor) {actor.admin();return db.rows("SELECT * FROM governance_change WHERE work_id=? ORDER BY published_revision DESC",id);}
}
