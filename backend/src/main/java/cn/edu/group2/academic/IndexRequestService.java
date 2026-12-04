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
public class IndexRequestService {
    private final Db db;
    private final CrawlStore crawl;
    private final CrossrefProbe probe;
    private final ClaimHistory history;
    private final ImportService audit;
    private final ObjectMapper json;
    private final Validator validator;
    public record Scope(@NotBlank @Size(max=20) String kind,@NotNull @Size(max=300) String doi,@NotNull @Size(max=9) String issn,
        @NotNull @Size(max=1000) String paperTitle,@NotNull @Size(max=300) String containerTitle,@Min(1000) @Max(2200) Integer year,
        @NotNull @Size(max=40) String volume,@NotNull @Size(max=40) String issue,@NotBlank @Size(max=2048) String sourceUrl,
        @NotNull @Size(max=300) String publisher,@Min(1) @Max(10000) Integer maxRecords) {}
    public record Details(@NotNull @Valid Scope scope,@NotBlank @Size(max=8000) String evidence) {}
    public record Edit(@NotNull @Min(0) Integer version,@NotNull @Valid Details details) {}
    public record Control(@NotNull @Min(0) Integer version,@NotBlank String action,@NotBlank @Size(max=2000) String reason,
        @Size(max=36) String workId,@Min(1) @Max(10000) Integer maxRecords) {}
    IndexRequestService(Db db,CrawlStore crawl,CrossrefProbe probe,ClaimHistory history,ImportService audit,ObjectMapper json,Validator validator) {
        this.db=db;this.crawl=crawl;this.probe=probe;this.history=history;this.audit=audit;this.json=json;this.validator=validator;
    }
    @Transactional
    public Map<String,Object> create(Details input,AuthService.Actor actor) {
        researcher(actor);var scope=normalize(input.scope());checkLocalDoi(scope);
        String key=requestKey(scope),active=actor.id()+":INDEX:"+key;
        if(db.count("SELECT COUNT(*) FROM claim WHERE active_key=?",active)>0) throw ApiException.conflict("已有同一补采范围的申请，请在我的申请中继续处理");
        checkActive(scope,actor.id(),"");
        String id=Db.id();long now=Db.now();
        db.update("INSERT INTO claim(id,user_id,kind,target_id,target_label,evidence,contribution_role,state,version,material_version,active_key,reason,created_at,updated_at) VALUES(?,?,'INDEX',?,?,?,'','DRAFT',0,1,?,'',?,?)",
            id,actor.id(),id,label(scope),input.evidence().strip(),active,now,now);
        db.update("INSERT INTO index_application(claim_id,scope_json,request_key) VALUES(?,?,?)",id,json.writeValueAsString(scope),key);
        history.created(id,actor.id());audit.audit(actor.id(),id,"CREATE",null,"DRAFT","创建私有论文补采申请");return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    @Transactional
    public Map<String,Object> edit(String id,Edit input,AuthService.Actor actor) {
        actor.researcher();var claim=db.one("SELECT * FROM claim WHERE id=? FOR UPDATE",id);owner(claim,actor);
        if(!claim.get("kind").equals("INDEX")) throw ApiException.bad("请选择补采申请");
        if(!Set.of("DRAFT","NEED_MORE_INFO").contains(claim.get("state"))||((Number)claim.get("version")).intValue()!=input.version()) throw ApiException.conflict("申请状态或版本已变化，请刷新后操作");
        researcher(actor);var scope=normalize(input.details().scope());checkLocalDoi(scope);
        checkActive(scope,actor.id(),id);
        String key=requestKey(scope),active=actor.id()+":INDEX:"+key;
        if(db.count("SELECT COUNT(*) FROM claim WHERE active_key=? AND id<>?",active,id)>0) throw ApiException.conflict("已有同一范围的活动申请");
        db.update("UPDATE index_application SET scope_json=?,request_key=?,probe_json='{}',probe_scope_hash=NULL,probed_at=NULL WHERE claim_id=?",json.writeValueAsString(scope),key,id);
        db.update("UPDATE claim SET target_label=?,evidence=?,active_key=?,version=version+1,material_version=material_version+1,updated_at=? WHERE id=?",label(scope),input.details().evidence().strip(),active,Db.now(),id);
        history.changed(id,actor.id());audit.audit(actor.id(),id,"INDEX_MATERIAL_UPDATED",claim.get("state").toString(),claim.get("state").toString(),"更新补采范围与依据");return db.one("SELECT * FROM claim WHERE id=?",id);
    }
    // Called by the HTTP boundary before ClaimService starts its review transaction. No HTTP under row locks.
    public void prepareSubmission(String id,int version,AuthService.Actor actor) {
        var claim=db.one("SELECT * FROM claim WHERE id=?",id);
        if(claim.get("kind").equals("INDEX")) precheck(id,version,actor,false);
    }
    public Object precheck(String id,int version,AuthService.Actor actor,boolean force) {
        actor.researcher();var claim=db.one("SELECT * FROM claim WHERE id=?",id);owner(claim,actor);
        if(!claim.get("kind").equals("INDEX")) throw ApiException.bad("请选择补采申请");
        if(((Number)claim.get("version")).intValue()!=version||!Set.of("DRAFT","NEED_MORE_INFO").contains(claim.get("state"))) throw ApiException.conflict("申请已变化或已提交，不能更新预检查");
        var data=db.one("SELECT * FROM index_application WHERE claim_id=?",id);String raw=data.get("scopeJson").toString();
        var scope=normalize(json.readValue(raw,Scope.class));checkLocalDoi(scope);
        String hash=AuthService.hash(raw);
        if(!force&&hash.equals(data.get("probeScopeHash"))&&data.get("probedAt") instanceof Number time&&time.longValue()>Db.now()-300_000) return json.readTree(data.get("probeJson").toString());
        var result=new LinkedHashMap<>(probe.check(previewTask(scope)));
        result.put("localCandidates",localCandidates(scope));
        int updated=db.update("""
            UPDATE index_application SET probe_json=?,probe_scope_hash=?,probed_at=? WHERE claim_id=? AND scope_json=?
              AND EXISTS(SELECT 1 FROM claim c WHERE c.id=? AND c.user_id=? AND c.version=? AND c.state IN ('DRAFT','NEED_MORE_INFO'))
            """,json.writeValueAsString(result),hash,Db.now(),id,raw,id,actor.id(),version);
        if(updated!=1) throw ApiException.conflict("申请在预检查期间已变化，结果未覆盖当前资料");
        return result;
    }
    void validate(String id,String user) {
        db.one("SELECT a.claim_id FROM index_application a JOIN claim c ON c.id=a.claim_id WHERE a.claim_id=? AND c.user_id=?",id,user);
        var scope=normalize(read(id));checkLocalDoi(scope);checkActive(scope,user,id);
    }
    void approve(String id,AuthService.Actor reviewer) {startTask(id,read(id),null,reviewer,null);}
    @SuppressWarnings("unchecked")
    private void startTask(String id,Scope scope,String parent,AuthService.Actor reviewer,Integer records) {
        String doi=scope.kind().equals("PAPER")?scope.doi():"",issn=doi.isEmpty()?scope.issn():"";
        Integer year=doi.isEmpty()?scope.year():null;int budget=records==null?scope.maxRecords():records;
        var task=(Map<String,Object>)crawl.create(new CrawlStore.Create("crossref",issn,"",doi,null,null,Math.min(100,budget),100,parent,"BOUNDED",budget,year,year,null,direct(scope)),reviewer);
        int sequence=(int)db.count("SELECT COUNT(*) FROM index_task_link WHERE claim_id=?",id)+1;
        db.update("INSERT INTO index_task_link(claim_id,sequence_no,task_id,created_at) VALUES(?,?,?,?)",id,sequence,task.get("id"),Db.now());
        db.update("UPDATE index_application SET current_task_id=?,selected_work_id=NULL,selection_reason=NULL,processing_version=processing_version+1 WHERE claim_id=?",task.get("id"),id);
        crawl.indexAction(task.get("id").toString(),new CrawlStore.Action(((Number)task.get("version")).intValue(),"START"),reviewer,id);
    }
    @Transactional
    public Object control(String id,Control input,AuthService.Actor actor) {
        actor.admin();var data=db.one("SELECT * FROM index_application WHERE claim_id=? FOR UPDATE",id);
        var claim=db.one("SELECT * FROM claim WHERE id=?",id);
        if(!claim.get("state").equals("APPROVED")) throw ApiException.conflict("补采申请尚未批准");
        if(((Number)data.get("processingVersion")).intValue()!=input.version()) throw ApiException.conflict("补采处理版本已变化，请刷新");
        var scope=read(id);String taskId=Objects.toString(data.get("currentTaskId"),"");
        var task=db.one("SELECT * FROM crawl_task WHERE id=? FOR UPDATE",taskId);
        switch(input.action()) {
            case "STOP" -> {
                crawl.indexAction(taskId,new CrawlStore.Action(((Number)task.get("version")).intValue(),"STOP"),actor,id);
                db.update("UPDATE index_application SET processing_version=processing_version+1 WHERE claim_id=?",id);
            }
            case "RETRY" -> {
                if(data.get("selectedWorkId")!=null) throw ApiException.conflict("目标成果已经人工确认，不再重复采集");
                if(!Set.of("SUCCESS","FAILED","STOPPED").contains(task.get("state"))) throw ApiException.conflict("已有活动采集任务，请等待或先停止");
                if(task.get("state").equals("SUCCESS")&&task.get("completionReason").equals("SOURCE_EXHAUSTED")) throw ApiException.conflict("来源范围已扫描完，请核对候选或处理冲突");
                if(db.count("SELECT COUNT(*) FROM index_task_link WHERE claim_id=?",id)>=4) throw ApiException.conflict("已达到三次人工接续预算，请复核范围后重新申请");
                startTask(id,scope,taskId,actor,input.maxRecords());
            }
            case "SELECT_RESULT" -> {
                if(!scope.kind().equals("PAPER")||!scope.doi().isEmpty()||!Set.of("SUCCESS","FAILED","STOPPED").contains(task.get("state"))) throw ApiException.conflict("仅无DOI单篇且任务已结束时可人工确认候选");
                if(input.workId()==null||db.count("SELECT COUNT(*) FROM index_task_link l JOIN crawl_page p ON p.task_id=l.task_id JOIN source_observation o ON o.task_id=p.import_task_id JOIN source_record s ON s.id=o.source_id LEFT JOIN work_redirect_current r ON r.source_id=s.work_id WHERE l.claim_id=? AND COALESCE(r.target_id,s.work_id)=?",id,input.workId())==0) throw ApiException.bad("请选择本申请实际得到的公开候选成果");
                db.update("UPDATE index_application SET selected_work_id=?,selection_reason=?,processing_version=processing_version+1 WHERE claim_id=?",input.workId(),input.reason(),id);
            }
            default -> throw ApiException.bad("未知补采处理动作");
        }
        audit.audit(actor.id(),id,"INDEX_"+input.action(),null,null,input.reason());return detail(id);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> detail(String id) {
        var claim=db.one("SELECT state,version,user_id,reason FROM claim WHERE id=?",id);var data=db.one("SELECT * FROM index_application WHERE claim_id=?",id);
        data.put("claimState",claim.get("state"));data.put("claimVersion",claim.get("version"));data.put("applicantId",claim.get("userId"));data.put("reviewReason",claim.get("reason"));
        var scope=json.readValue(data.remove("scopeJson").toString(),Scope.class);data.put("scope",json.valueToTree(scope));
        data.put("precheck",json.readTree(data.remove("probeJson").toString()));
        var tasks=db.rows("SELECT l.sequence_no,t.id,t.state,t.version,t.received,t.inserted,t.updated,t.excluded,t.invalid_excluded,t.conflicts,t.completion_reason,t.error_code,t.error_message,t.publication_revision,t.created_at,t.completed_at,t.runnable FROM index_task_link l JOIN crawl_task t ON t.id=l.task_id WHERE l.claim_id=? ORDER BY l.sequence_no",id);
        long resultCount=resultCount(id);data.put("tasks",tasks);data.put("results",results(id,0,50));data.put("hasMoreResults",resultCount>50);
        Map<String,Object> current=tasks.isEmpty()?Map.of():tasks.getLast();
        long invalid=tasks.stream().mapToLong(task->CrawlStore.num(task,"invalidExcluded")).sum(),conflicts=tasks.stream().mapToLong(task->CrawlStore.num(task,"conflicts")).sum();
        String status=processingState(claim.get("state").toString(),scope,current,resultCount,data.get("selectedWorkId")!=null,invalid,conflicts);
        data.put("processingState",governedStatus(id,status));data.put("resultCount",resultCount);data.put("invalidCount",invalid);data.put("conflictCount",conflicts);
        return data;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    void decorate(List<Map<String,Object>> items) {
        for(var claim:items) if(claim.get("kind").equals("INDEX")) {
            String id=claim.get("id").toString();var data=db.one("SELECT * FROM index_application WHERE claim_id=?",id);
            var tasks=db.rows("SELECT t.state,t.completion_reason,t.error_code,t.invalid_excluded,t.conflicts FROM index_task_link l JOIN crawl_task t ON t.id=l.task_id WHERE l.claim_id=? ORDER BY l.sequence_no",id);
            String status=processingState(claim.get("state").toString(),read(id),tasks.isEmpty()?Map.of():tasks.getLast(),resultCount(id),data.get("selectedWorkId")!=null,
                tasks.stream().mapToLong(t->CrawlStore.num(t,"invalidExcluded")).sum(),tasks.stream().mapToLong(t->CrawlStore.num(t,"conflicts")).sum());
            claim.put("processingState",governedStatus(id,status));claim.put("processingVersion",data.get("processingVersion"));
        }
    }
    private static String processingState(String claim,Scope scope,Map<String,Object> task,long results,boolean selected,long invalid,long conflicts) {
        if(!claim.equals("APPROVED")) return switch(claim) {case "DRAFT"->"DRAFT";case "NEED_MORE_INFO"->"NEED_MORE_INFO";case "REJECTED","WITHDRAWN","NO_DATA"->claim;default->"REVIEW_PENDING";};
        if(task.isEmpty()) return "TASK_MISSING";
        if(selected&&scope.kind().equals("PAPER")) return "COMPLETED";
        return switch(CrawlStore.str(task,"state")) {
            case "PENDING"->"WAITING";case "RUNNING"->"RUNNING";case "RETRYING"->"RETRYING";case "FAILED"->CrawlStore.str(task,"errorCode").equals("DOI_NOT_FOUND")?"NO_DATA":"FAILED";case "STOPPED"->"STOPPED";
            case "SUCCESS" -> task.get("completionReason").equals("LIMIT_REACHED")?"PARTIAL":conflicts>0?"REVIEW_REQUIRED":invalid>0?"PARTIAL":results==0?"NO_DATA":scope.kind().equals("PAPER")&&scope.doi().isEmpty()&&results>1?"NEEDS_SELECTION":"COMPLETED";
            default->"TASK_MISSING";
        };
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object resultPage(String id,int page,int size) {
        if(page<0||size<1||size>100) throw ApiException.bad("结果页码须从0开始，每页1–100条");
        return Map.of("items",results(id,(long)page*size,size),"total",resultCount(id),"page",page,"size",size);
    }
    private String governedStatus(String id,String status) {
        if(!Set.of("COMPLETED","NO_DATA","PARTIAL","NEEDS_SELECTION").contains(status)) return status;
        if(resultCount(id)==0&&db.count("SELECT COUNT(*) FROM index_task_link l JOIN crawl_page p ON p.task_id=l.task_id JOIN source_observation o ON o.task_id=p.import_task_id JOIN source_record s ON s.id=o.source_id LEFT JOIN work_redirect_current r ON r.source_id=s.work_id JOIN work w ON w.id=COALESCE(r.target_id,s.work_id) WHERE l.claim_id=? AND w.lifecycle_state='DELETED'",id)>0) return "RESULT_UNAVAILABLE";
        return status;
    }
    private long resultCount(String id) {return db.count("SELECT COUNT(DISTINCT w.id) FROM index_task_link l JOIN crawl_page p ON p.task_id=l.task_id JOIN source_observation o ON o.task_id=p.import_task_id JOIN source_record s ON s.id=o.source_id LEFT JOIN work_redirect_current r ON r.source_id=s.work_id JOIN work w ON w.id=COALESCE(r.target_id,s.work_id) WHERE l.claim_id=? AND w.lifecycle_state<>'DELETED'",id);}
    private List<Map<String,Object>> results(String id,long offset,int size) {
        return db.rows("SELECT DISTINCT w.id,w.type,w.title,w.doi,w.year,w.simulated,w.lifecycle_state FROM index_task_link l JOIN crawl_page p ON p.task_id=l.task_id JOIN source_observation o ON o.task_id=p.import_task_id JOIN source_record s ON s.id=o.source_id LEFT JOIN work_redirect_current r ON r.source_id=s.work_id JOIN work w ON w.id=COALESCE(r.target_id,s.work_id) WHERE l.claim_id=? AND w.lifecycle_state<>'DELETED' ORDER BY w.id LIMIT ? OFFSET ?",id,size,offset);
    }
    private List<Map<String,Object>> localCandidates(Scope scope) {
        if(!scope.doi().isEmpty()&&scope.kind().equals("PAPER")) return db.rows("SELECT id,title,doi,year FROM work WHERE type='PAPER' AND simulated=FALSE AND doi=?",scope.doi());
        if(scope.kind().equals("PAPER")) return db.rows("SELECT id,title,doi,year FROM work WHERE type='PAPER' AND simulated=FALSE AND LOWER(title)=LOWER(?) ORDER BY id LIMIT 20",scope.paperTitle());
        return List.of();
    }
    private void checkLocalDoi(Scope scope) {
        if(scope.kind().equals("PAPER")&&!scope.doi().isEmpty()) {
            var found=localCandidates(scope);if(!found.isEmpty()) throw ApiException.conflict("论文已收录："+found.getFirst().get("id")+"，可直接查看或申请确认本人贡献");
        }
    }
    private void checkActive(Scope scope,String user,String excluded) {
        if(db.count("SELECT COUNT(*) FROM index_application a JOIN claim c ON c.id=a.claim_id JOIN crawl_task t ON t.id=a.current_task_id WHERE c.user_id=? AND a.request_key=? AND c.id<>? AND c.state='APPROVED' AND t.state IN ('PENDING','RUNNING','RETRYING')",user,requestKey(scope),excluded)>0) throw ApiException.conflict("该范围已有待执行或正在采集的申请，请查看原申请进度");
    }
    private Map<String,Object> previewTask(Scope scope) {
        var task=new LinkedHashMap<String,Object>();String doi=scope.kind().equals("PAPER")?scope.doi():"";
        task.put("doi",doi);task.put("issn",doi.isEmpty()?scope.issn():"");task.put("queryText","");task.put("nextCursor","*");
        task.put("pageSize",5);task.put("maxRecords",5);task.put("received",0);task.put("directScopeJson",json.writeValueAsString(direct(scope)));
        task.put("fromPublicationYear",doi.isEmpty()?scope.year():null);task.put("toPublicationYear",doi.isEmpty()?scope.year():null);return task;
    }
    private static CrossrefScope direct(Scope scope) {return new CrossrefScope(scope.kind(),scope.containerTitle(),scope.paperTitle(),scope.volume(),scope.issue(),scope.publisher());}
    private Scope read(String id) {return json.readValue(db.one("SELECT scope_json FROM index_application WHERE claim_id=?",id).get("scopeJson").toString(),Scope.class);}
    private static void owner(Map<String,Object> claim,AuthService.Actor actor) {if(!claim.get("userId").equals(actor.id())) throw ApiException.forbidden();}
    private void researcher(AuthService.Actor actor) {actor.researcher();if(!db.one("SELECT role FROM app_user WHERE id=? FOR UPDATE",actor.id()).get("role").equals("RESEARCHER")) throw ApiException.forbidden();}
    static String requestKey(Scope scope) {
        if(scope.kind().equals("PAPER")&&!scope.doi().isBlank()) return AuthService.hash("PAPER\n"+scope.doi());
        return AuthService.hash(String.join("\n",scope.kind(),scope.issn(),CrossrefScope.key(scope.paperTitle()),CrossrefScope.key(scope.containerTitle()),Objects.toString(scope.year(),""),CrossrefScope.key(scope.volume()),CrossrefScope.key(scope.issue()),CrossrefScope.key(scope.publisher())));
    }
    private static String label(Scope scope) {String kind=switch(scope.kind()) {case "PAPER"->"单篇论文";case "ISSUE"->"期次";case "JOURNAL"->"期刊";default->"会议";};return kind+" · "+(scope.kind().equals("PAPER")?scope.paperTitle():scope.containerTitle().isBlank()?scope.issn():scope.containerTitle())+(scope.year()==null?"":" · "+scope.year());}
    private Scope normalize(Scope input) {
        if(!validator.validate(input).isEmpty()) throw ApiException.bad("补采范围字段长度或取值不合法");
        String doi=Objects.toString(ImportService.normalizeDoi(input.doi()),""),issn=input.issn().strip().toUpperCase(Locale.ROOT);
        if(!issn.isEmpty()) {
            if(!issn.matches("[0-9]{4}-[0-9]{3}[0-9X]")) throw ApiException.bad("ISSN须为NNNN-NNNN格式");
            String digits=issn.replace("-","");int sum=0;for(int i=0;i<8;i++) sum+=(digits.charAt(i)=='X'?10:digits.charAt(i)-'0')*(8-i);
            if(sum%11!=0) throw ApiException.bad("ISSN校验位错误");
        }
        try {var url=URI.create(input.sourceUrl().strip());if(!Set.of("http","https").contains(Objects.toString(url.getScheme(),"").toLowerCase(Locale.ROOT))||url.getHost()==null||url.getRawUserInfo()!=null||url.getPort()<-1||url.getPort()>65535) throw new IllegalArgumentException();}
        catch(IllegalArgumentException ex) {throw ApiException.bad("来源须为有效HTTP/HTTPS地址且不能含登录凭据");}
        var result=new Scope(input.kind(),doi,issn,input.paperTitle().strip(),input.containerTitle().strip(),input.year(),input.volume().strip(),input.issue().strip(),input.sourceUrl().strip(),input.publisher().strip(),input.maxRecords()==null?1000:input.maxRecords());
        if(result.kind().equals("PAPER")&&result.paperTitle().isBlank()) throw ApiException.bad("单篇申请须填写论文标题");
        direct(result).validate(issn,result.kind().equals("PAPER")?doi:"",result.year(),result.year());return result;
    }
}
