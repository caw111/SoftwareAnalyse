package cn.edu.group2.academic;

import java.util.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;

@Service
public class WorkMergeService {
    private final Db db;private final WorkIdentity identities;private final GovernanceService governance;private final ImportService imports;
    private final CatalogRevisionStore snapshots;private final SearchIndexService index;private final ObjectMapper json;
    private final CatalogReleaseService releases;
    WorkMergeService(Db db,WorkIdentity identities,GovernanceService governance,ImportService imports,CatalogRevisionStore snapshots,SearchIndexService index,ObjectMapper json,CatalogReleaseService releases) {this.db=db;this.identities=identities;this.governance=governance;this.imports=imports;this.snapshots=snapshots;this.index=index;this.json=json;this.releases=releases;}
    public record Merge(@NotBlank @Size(max=100) String requestKey,@NotBlank @Size(max=36) String sourceId,@NotBlank @Size(max=36) String targetId,
        @NotNull @Min(0) Long sourceRevision,@NotNull @Min(0) Long targetRevision,@NotBlank @Size(max=2000) String reason,@NotBlank @Size(max=2048) String evidenceUrl) {}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object preview(String source,String target,AuthService.Actor actor) {
        actor.admin();var a=db.one("SELECT * FROM work WHERE id=?",source);var b=db.one("SELECT * FROM work WHERE id=?",target);validate(a,b);
        return Map.of("sourceId",source,"targetId",target,"sourceRevision",a.get("revision"),"targetRevision",b.get("revision"),"source",governance.document(source),"target",governance.document(target),
            "sourceBindings",db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",source),"targetBindings",db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",target),
            "notes","目标保留规范题录主值并锁定；贡献/机构/领域按独立标识迁移，来源原文不改写。两边私人说明先保存本人快照；同人双确认保留目标附加信息且可读两份归档。归并不可在此界面直接撤回，请逐项核对。");
    }
    private void validate(Map<String,Object> a,Map<String,Object> b) {
        if(a.get("id").equals(b.get("id"))) throw ApiException.bad("源和目标不能相同");
        identities.requireCanonical(a.get("id").toString());identities.requireCanonical(b.get("id").toString());
        if(!a.get("type").equals(b.get("type"))||!a.get("simulated").equals(b.get("simulated"))) throw ApiException.bad("仅能归并同类型、同真实/模拟范围的重复成果");
        if(a.get("lifecycleState").equals("DELETED")||b.get("lifecycleState").equals("DELETED")) throw ApiException.conflict("请先核对并恢复已删除成果，再决定归并");
        if(ImportService.blank(Objects.toString(b.get("primarySourceName"),""))||ImportService.blank(Objects.toString(b.get("primarySourceKey"),""))) throw ApiException.conflict("规范目标缺少来源身份，请先核对来源资料");
    }
    @Transactional
    public Object merge(Merge input,AuthService.Actor actor) {
        actor.admin();GovernanceService.validUrl(input.evidenceUrl());
        long release=db.count("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");String hash=AuthService.hash(json.writeValueAsString(List.of(input,actor.id())));
        var prior=db.rows("SELECT * FROM work_merge WHERE request_key=?",input.requestKey());if(!prior.isEmpty()) {if(!prior.getFirst().get("requestHash").equals(hash)) throw ApiException.conflict("归并请求编号已用于不同内容");return prior.getFirst();}
        var locked=new HashMap<String,Map<String,Object>>();for(String id:new TreeSet<>(List.of(input.sourceId(),input.targetId()))) locked.put(id,db.one("SELECT * FROM work WHERE id=? FOR UPDATE",id));
        var source=locked.get(input.sourceId());var target=locked.get(input.targetId());validate(source,target);
        if(((Number)source.get("revision")).longValue()!=input.sourceRevision()||((Number)target.get("revision")).longValue()!=input.targetRevision()) throw ApiException.conflict("源或目标已修订，请重新比较");
        String src=input.sourceId(),dst=input.targetId(),id=Db.id();long next=release+1,now=Db.now();
        var sourceWork=governance.document(src);var targetWork=governance.document(dst);
        // Work row locks fence new confirmations and annotation edits; binding locks preserve concurrent private revocations.
        var bindings=db.rows("SELECT * FROM outcome_binding WHERE work_id IN (?,?) ORDER BY user_id,work_id FOR UPDATE",src,dst);
        var before=new LinkedHashMap<String,Object>();before.put("source",sourceWork);before.put("target",targetWork);before.put("sourceState",source.get("lifecycleState"));before.put("targetState",target.get("lifecycleState"));
        before.put("bindings",bindings.stream().map(b->Map.of("userId",b.get("userId"),"workId",b.get("workId"),"scholarId",b.get("scholarId"),"bindingId",b.get("bindingId"),"role",b.get("contributionRole"))).toList());
        db.update("INSERT INTO work_merge VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",id,src,dst,next,input.requestKey(),hash,input.sourceRevision(),input.targetRevision(),actor.id(),input.reason().strip(),input.evidenceUrl(),json.writeValueAsString(before),"{}",now);
        for(var binding:bindings) db.update("INSERT INTO merge_outcome_archive VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",Db.id(),id,binding.get("userId"),binding.get("workId"),binding.get("bindingId"),binding.get("scholarId"),binding.get("workId").equals(src)?sourceWork.title():targetWork.title(),binding.get("contributionRole"),binding.get("personalTags"),binding.get("personalNote"),binding.get("displayOrder"),binding.get("annotationVersion"),now);
        for(var binding:bindings) if(binding.get("workId").equals(src)) {
            if(db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=? AND work_id=?",binding.get("userId"),dst)>0) db.update("DELETE FROM outcome_binding WHERE user_id=? AND work_id=?",binding.get("userId"),src);
            else db.update("UPDATE outcome_binding SET work_id=?,annotation_version=annotation_version+1 WHERE user_id=? AND work_id=?",dst,binding.get("userId"),src);
        }
        var people=new ArrayList<>(targetWork.contributors());
        for(var person:sourceWork.contributors()) {
            boolean merged=false;
            if(!ImportService.blank(person.scholarId())) for(int at=0;at<people.size();at++) {
                var existing=people.get(at);
                if(!Objects.equals(existing.scholarId(),person.scholarId())||!existing.role().equals(person.role())||!Objects.equals(existing.institutionId(),person.institutionId())) continue;
                var combinedPerson=combineContributor(existing,person);
                if(combinedPerson!=null) {people.set(at,combinedPerson);merged=true;break;}
            }
            if(!merged) people.add(person);
        }
        if(people.size()>200) throw ApiException.bad("归并后超过200名贡献者，请先有依据地核对贡献关系");
        var institutions=new TreeSet<>(targetWork.institutionIds());institutions.addAll(sourceWork.institutionIds());var fields=new TreeSet<>(targetWork.fields());fields.addAll(sourceWork.fields());
        if(institutions.size()>200||fields.size()>200) throw ApiException.bad("归并后机构或领域超过200项，请先有依据地核对关系");
        var combined=new ImportService.WorkInput(targetWork.type(),targetWork.title(),targetWork.date(),targetWork.doi(),targetWork.identifier(),targetWork.identifierType(),targetWork.authority(),targetWork.abstractText(),targetWork.venue(),targetWork.citationCount(),targetWork.citationSource(),targetWork.oaStatus(),targetWork.simulated(),targetWork.sourceKey(),targetWork.sourceUrl(),people,List.copyOf(institutions),List.copyOf(fields),targetWork.details(),null,target.get("sourceUpdatedAt") instanceof Number n?n.longValue():null);
        var normalized=ImportService.normalize(combined,target.get("primarySourceName").toString());
        imports.writeCurrent(combined,normalized,dst,target,imports.materialHash(combined,normalized),target.get("primarySourceName").toString(),next,now,false,List.of(src,dst));
        db.update("UPDATE work SET metadata_locked=TRUE,lifecycle_state=? WHERE id=?",source.get("lifecycleState").equals("RETRACTED")?"RETRACTED":target.get("lifecycleState"),dst);
        db.update("UPDATE work SET revision=? WHERE id=?",next,src);
        db.update("INSERT INTO work_source_link SELECT s.id,?,? FROM source_record s WHERE s.work_id=? AND NOT EXISTS(SELECT 1 FROM work_source_link x WHERE x.source_id=s.id AND x.work_id=?)",dst,next,src,dst);
        db.update("INSERT INTO work_source_link SELECT l.source_id,?,? FROM work_source_link l WHERE l.work_id=? AND NOT EXISTS(SELECT 1 FROM work_source_link x WHERE x.source_id=l.source_id AND x.work_id=?)",dst,next,src,dst);
        db.update("UPDATE source_head SET work_id=? WHERE work_id=?",dst,src);
        db.update("UPDATE work_redirect_current SET target_id=? WHERE target_id=?",dst,src);db.update("INSERT INTO work_redirect_current VALUES(?,?)",src,dst);
        db.update("UPDATE work_key_alias SET work_id=? WHERE work_id=?",dst,src);
        for(var row:List.of(source,target)) if(db.count("SELECT COUNT(*) FROM work_key_alias WHERE canonical_key=?",row.get("canonicalKey"))==0) db.update("INSERT INTO work_key_alias VALUES(?,?,?)",row.get("canonicalKey"),dst,next);
        for(var row:List.of(source,target)) for(String field:List.of("doi","identifier","id")) {
            String value=Objects.toString(row.get(field),"").strip().toLowerCase(Locale.ROOT);if(!value.isBlank()&&db.count("SELECT COUNT(*) FROM work_identifier_alias WHERE identifier_value=? AND work_id=?",value,dst)==0) db.update("INSERT INTO work_identifier_alias VALUES(?,?,?)",value,dst,next);
        }
        db.update("INSERT INTO work_identifier_alias SELECT a.identifier_value,?,? FROM work_identifier_alias a WHERE a.work_id=? AND NOT EXISTS(SELECT 1 FROM work_identifier_alias x WHERE x.identifier_value=a.identifier_value AND x.work_id=?)",dst,next,src,dst);
        snapshots.publish(src,next);snapshots.publish(dst,next);index.index(src,next);index.index(dst,next);
        db.update("UPDATE work_merge SET after_json=? WHERE id=?",json.writeValueAsString(Map.of("target",governance.document(dst),"sourceId",src,"targetId",dst,"revision",next)),id);
        imports.audit(actor.id(),src,"WORK_MERGED","SEPARATE","MERGED",input.reason().strip());releases.publish(next);
        return db.one("SELECT * FROM work_merge WHERE id=?",id);
    }
    private static ImportService.Contributor combineContributor(ImportService.Contributor target,ImportService.Contributor source) {
        // Conflicting source assertions remain separate contributions rather than discarding one side's evidence.
        if(!Objects.equals(target.name(),source.name())||!Objects.equals(target.orcid(),source.orcid())) return null;
        var raw=new LinkedHashSet<String>();if(target.rawAffiliations()!=null) raw.addAll(target.rawAffiliations());if(source.rawAffiliations()!=null) raw.addAll(source.rawAffiliations());
        if(raw.size()>20) return null;
        var matches=new LinkedHashMap<String,ImportService.AffiliationMatch>();
        for(var match:target.affiliationMatches()) matches.put(InstitutionService.key(match.sourceText()),match);
        for(var match:source.affiliationMatches()) {
            String key=InstitutionService.key(match.sourceText());var prior=matches.get(key);
            if(prior!=null&&!prior.institutionId().equals(match.institutionId())) return null;
            matches.putIfAbsent(key,match);
        }
        if(matches.size()>20) return null;
        return new ImportService.Contributor(target.scholarId(),target.name(),target.role(),target.institutionId(),target.orcid(),List.copyOf(raw),List.copyOf(matches.values()));
    }
    public Object archive(AuthService.Actor actor) {
        if(!Set.of("USER","RESEARCHER").contains(actor.role())) throw ApiException.forbidden();
        return db.rows("SELECT a.id AS archive_id,a.former_work_id AS id,a.title,a.personal_tags,a.personal_note,a.display_order,a.archived_at,m.target_id,m.reason,m.evidence_url FROM merge_outcome_archive a JOIN work_merge m ON m.id=a.merge_id WHERE a.user_id=? ORDER BY a.archived_at DESC,a.id",actor.id());
    }
    public Object history(String id,AuthService.Actor actor) {actor.admin();return db.rows("SELECT * FROM work_merge WHERE source_id=? OR target_id=? ORDER BY revision",id,id);}
}
