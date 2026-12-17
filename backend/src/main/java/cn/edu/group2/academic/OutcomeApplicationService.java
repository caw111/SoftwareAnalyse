package cn.edu.group2.academic;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class OutcomeApplicationService {
    static final String SOURCE="人工审核非论文补录";
    private final Db db;
    private final ImportService imports;
    private final ClaimHistory history;
    private final ObjectMapper json;
    private final Validator validator;
    private final InstitutionDirectoryService institutions;
    OutcomeApplicationService(Db db,ImportService imports,ClaimHistory history,ObjectMapper json,Validator validator,InstitutionDirectoryService institutions) {
        this.db=db;this.imports=imports;this.history=history;this.json=json;this.validator=validator;this.institutions=institutions;
    }
    public record Details(@NotNull @Valid ImportService.WorkInput work,@NotBlank @Size(max=8000) String evidence) {}
    public record Edit(@NotNull @Min(0) Integer version,@NotNull @Valid Details details) {}
    @Transactional
    public Map<String,Object> create(Details input,AuthService.Actor actor) {
        researcher(actor);var work=validated(input.work());checkDuplicate(work);
        String key=actor.id()+":SUPPLEMENT:"+AuthService.hash(ImportService.normalize(work,SOURCE).key());
        if(db.count("SELECT COUNT(*) FROM claim WHERE active_key=?",key)>0) throw ApiException.conflict("已有同一成果的补录申请，请在我的申请中继续处理");
        String id=Db.id();long now=Db.now();
        db.update("INSERT INTO claim(id,user_id,kind,target_id,target_label,evidence,contribution_role,state,version,material_version,active_key,reason,created_at,updated_at) VALUES(?,?,'SUPPLEMENT',?,?,?,'','DRAFT',0,1,?,'',?,?)",
            id,actor.id(),id,work.title(),input.evidence().strip(),key,now,now);
        db.update("INSERT INTO outcome_application(claim_id,work_json) VALUES(?,?)",id,json.writeValueAsString(work));
        history.created(id,actor.id());imports.audit(actor.id(),id,"CREATE",null,"DRAFT","创建私有非论文补录申请");
        return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    @Transactional
    public Map<String,Object> edit(String id,Edit input,AuthService.Actor actor) {
        actor.researcher();var claim=db.one("SELECT * FROM claim WHERE id=? FOR UPDATE",id);
        if(!claim.get("userId").equals(actor.id())) throw ApiException.forbidden();
        if(!claim.get("kind").equals("SUPPLEMENT")) throw ApiException.bad("请选择非论文补录申请");
        if(!Set.of("DRAFT","NEED_MORE_INFO").contains(claim.get("state"))||((Number)claim.get("version")).intValue()!=input.version()) throw ApiException.conflict("申请状态或版本已变化，请刷新后操作");
        researcher(actor);var work=validated(input.details().work());checkDuplicate(work);
        String key=actor.id()+":SUPPLEMENT:"+AuthService.hash(ImportService.normalize(work,SOURCE).key());
        if(db.count("SELECT COUNT(*) FROM claim WHERE active_key=? AND id<>?",key,id)>0) throw ApiException.conflict("已有同一成果的补录申请");
        db.update("UPDATE outcome_application SET work_json=? WHERE claim_id=?",json.writeValueAsString(work),id);
        db.update("UPDATE claim SET target_label=?,evidence=?,active_key=?,version=version+1,material_version=material_version+1,updated_at=? WHERE id=?",work.title(),input.details().evidence().strip(),key,Db.now(),id);
        history.changed(id,actor.id());imports.audit(actor.id(),id,"SUPPLEMENT_MATERIAL_UPDATED",claim.get("state").toString(),claim.get("state").toString(),"更新非论文补录资料");
        return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    void validate(String id,String user) {
        db.one("SELECT a.claim_id FROM outcome_application a JOIN claim c ON c.id=a.claim_id WHERE a.claim_id=? AND c.user_id=?",id,user);
        checkDuplicate(validated(read(id)));
    }
    Map<String,Object> detail(String id) {
        var data=db.one("SELECT * FROM outcome_application WHERE claim_id=?",id);
        var work=json.readValue(data.remove("workJson").toString(),ImportService.WorkInput.class);
        data.put("work",json.valueToTree(work));data.put("possibleDuplicates",weakCandidates(work));return data;
    }
    void approve(String id,AuthService.Actor reviewer,String resolution) {
        db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        var work=validated(read(id));checkDuplicate(work);
        if(!weakCandidates(work).isEmpty()&&!"DISTINCT".equals(resolution)) throw ApiException.conflict("存在同类同年同体系同名成果，请核对候选；重复成果应驳回，确认独立后可显式发布");
        var task=imports.ingest(new ImportService.Batch("supplement-"+id,SOURCE,List.of(work)),reviewer);
        if(((Number)task.get("inserted")).intValue()!=1) throw ApiException.conflict("成果已变化，补录未新增，请刷新目录后核对");
        String published=db.one("SELECT work_id FROM source_head WHERE source_name=? AND source_key=?",SOURCE,work.sourceKey()).get("workId").toString();
        db.update("UPDATE outcome_application SET approved_work_id=?,published_revision=? WHERE claim_id=?",published,task.get("revision"),id);
    }
    private ImportService.WorkInput read(String id) {return json.readValue(db.one("SELECT work_json FROM outcome_application WHERE claim_id=?",id).get("workJson").toString(),ImportService.WorkInput.class);}
    private void researcher(AuthService.Actor actor) {
        actor.researcher();
        if(!db.one("SELECT role FROM app_user WHERE id=? FOR UPDATE",actor.id()).get("role").equals("RESEARCHER")) throw ApiException.forbidden();
    }
    private void checkDuplicate(ImportService.WorkInput work) {
        var normalized=ImportService.normalize(work,SOURCE);
        var exists=db.rows("SELECT id FROM work WHERE canonical_key=? UNION SELECT work_id AS id FROM source_head WHERE source_name=? AND source_key=?",normalized.key(),SOURCE,work.sourceKey());
        if(!exists.isEmpty()) throw ApiException.conflict("成果已收录："+exists.getFirst().get("id")+"，请核对现有记录并走认领或纠错流程");
        if(work.type().equals("PATENT")||"approval_number".equals(work.identifierType())||"award_project_number".equals(work.identifierType())) {
            for(var row:db.rows("SELECT id,identifier,identifier_type,authority,year FROM work WHERE type=? AND simulated=?",work.type(),work.simulated())) {
                if(Objects.equals(row.get("identifierType"),work.identifierType())
                    && InstitutionService.key(Objects.toString(row.get("identifier"),"")).equals(InstitutionService.key(work.identifier()))
                    && InstitutionService.key(Objects.toString(row.get("authority"),"")).equals(InstitutionService.key(work.authority()))
                    && (!work.type().equals("AWARD")||Objects.equals(row.get("year"),normalized.year())))
                    throw ApiException.conflict("规范化标识对应成果已收录："+row.get("id")+"，请核对现有记录");
            }
        }
    }
    private List<Map<String,Object>> weakCandidates(ImportService.WorkInput work) {
        if(work.type().equals("PATENT")||"approval_number".equals(work.identifierType())||"award_project_number".equals(work.identifierType())) return List.of();
        var normalized=ImportService.normalize(work,SOURCE);
        return db.rows("SELECT id,title,authority,identifier FROM work WHERE type=? AND year=? AND simulated=? ORDER BY id",work.type(),normalized.year(),work.simulated()).stream()
            .filter(row->InstitutionService.key(row.get("title").toString()).equals(InstitutionService.key(work.title()))&&InstitutionService.key(Objects.toString(row.get("authority"),"")).equals(InstitutionService.key(work.authority()))).toList();
    }
    private ImportService.WorkInput validated(ImportService.WorkInput work) {
        if(!validator.validate(work).isEmpty()) throw ApiException.bad("补录成果字段长度或格式不合法");
        if(!Set.of("PATENT","PROJECT","AWARD").contains(work.type())) throw ApiException.bad("论文请使用补采申请；补录仅支持专利、项目和获奖");
        ImportService.normalize(work,SOURCE);
        if(work.citationCount()!=null || !ImportService.blank(work.citationSource()) || !ImportService.blank(work.oaStatus())&&!work.oaStatus().equals("UNKNOWN")) throw ApiException.bad("非论文不能填写论文引用或开放获取字段");
        if(work.rawPayload()!=null || work.sourceUpdatedAt()!=null) throw ApiException.bad("补录不能指定内部原文载荷或同步时间");
        if(json.writeValueAsString(work.details()).length()>16000) throw ApiException.bad("类型专属资料过长");
        Set<String> allowed=switch(work.type()) {
            case "PATENT" -> Set.of("grantEvidence","applicationDate","publicationNumber","grantPublicationNumber","applicants","patentees","ipc","legalStatus","legalStatusCheckedAt");
            case "PROJECT" -> Set.of("projectCategory","startDate","endDate","hostInstitutionName","currentOutcomes","futurePlan");
            default -> Set.of("awardName","level","category","awardingBody","awardeeInstitutions","nominators");
        };
        if(!allowed.containsAll(work.details().keySet())) throw ApiException.bad("包含当前成果类型不适用的专属字段");
        Set<String> listFields=Set.of("applicants","patentees","ipc","awardeeInstitutions","nominators");
        for(var entry:work.details().entrySet()) {
            Object value=entry.getValue();
            if(listFields.contains(entry.getKey())) {
                if(!(value instanceof List<?> list)||list.size()>40||list.stream().anyMatch(item->!(item instanceof String text)||text.isBlank()||text.length()>300)) throw ApiException.bad("机构/分类列表须为最多40个非空文本");
            } else if(!(value instanceof String text)||text.length()>2000) throw ApiException.bad("类型字段须为最多2000字的文本");
        }
        var url=java.net.URI.create(work.sourceUrl());
        if(url.getPort()<-1||url.getPort()>65535) throw ApiException.bad("来源网址端口无效");
        if(ImportService.blank(work.authority())) throw ApiException.bad("请填写主管/资助/授奖机构或奖励体系");
        if(!work.type().equals("PATENT") && (ImportService.blank(work.date())||work.date().length()!=4)) throw ApiException.bad("项目和奖励须填写真实资助/奖励年度YYYY");
        if(work.type().equals("PROJECT") && !Set.of("approval_number","scientific_department_number","source_number").contains(Objects.toString(work.identifierType(),""))) throw ApiException.bad("请明确项目编号为批准号、科学部编号或来源编号");
        if(work.type().equals("AWARD") && !Set.of("award_project_number","source_number").contains(Objects.toString(work.identifierType(),""))) throw ApiException.bad("请明确奖励项目编号或来源编号");
        if(ImportService.blank(work.identifier())) throw ApiException.bad("请填写实际编号或可追溯的来源行编号，不得将来源编号冒充批准号");
        if(work.type().equals("PATENT") && (work.contributors().isEmpty()||strings(work,"applicants").isEmpty())) throw ApiException.bad("专利需列明发明人与申请人，二者分别保存");
        if(work.type().equals("PROJECT") && (work.contributors().isEmpty()||work.institutionIds().isEmpty())) throw ApiException.bad("项目需列明负责人和依托机构");
        if(work.type().equals("AWARD") && work.contributors().isEmpty() && (strings(work,"awardeeInstitutions").isEmpty()||work.institutionIds().isEmpty())) throw ApiException.bad("单位获奖需正式公布的完成单位；不能用提名者代替");
        for(var person:work.contributors()) {
            if(!ImportService.blank(person.scholarId()) && db.count("SELECT COUNT(*) FROM scholar WHERE id=? AND simulated=?",person.scholarId(),work.simulated())!=1) throw ApiException.bad("人员ID不存在或与数据类型不符");
            if(!ImportService.blank(person.institutionId())) institutions.requireSelectable(person.institutionId());
            for(var match:person.affiliationMatches()) institutions.requireSelectable(match.institutionId());
            if(!ImportService.blank(person.orcid())) ProfileService.normalizeOrcid(person.orcid());
        }
        for(var institution:work.institutionIds()) institutions.requireSelectable(institution);
        for(String date:List.of("applicationDate","startDate","endDate","legalStatusCheckedAt")) if(work.details().get(date) instanceof String value && !value.isBlank()) {
            try { java.time.LocalDate.parse(value); } catch(java.time.DateTimeException ex) {throw ApiException.bad("申请及计划起止日期须为真实YYYY-MM-DD");}
        }
        String start=Objects.toString(work.details().get("startDate"),""),end=Objects.toString(work.details().get("endDate"),"");
        if(!start.isBlank()&&!end.isBlank()&&start.compareTo(end)>0) throw ApiException.bad("项目计划起始日不能晚于结束日");
        String status=Objects.toString(work.details().get("legalStatus"),"");
        if(!status.isBlank()&&!Set.of("UNKNOWN","未核验当前法律状态").contains(status)) {
            try {java.time.LocalDate.parse(Objects.toString(work.details().get("legalStatusCheckedAt"),""));}
            catch(java.time.DateTimeException ex) {throw ApiException.bad("已核验专利权利状态须提供YYYY-MM-DD核验日期，不得仅由授权推断");}
        }
        return work;
    }
    private List<?> strings(ImportService.WorkInput work,String field) {
        Object value=work.details().get(field);
        if(value==null) return List.of();
        if(!(value instanceof List<?> list)) throw ApiException.bad(field+"须为文本列表");
        return list;
    }
}
