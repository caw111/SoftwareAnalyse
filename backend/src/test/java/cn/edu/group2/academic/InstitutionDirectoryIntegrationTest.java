package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:institutiondirectory;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false","app.crawl.precheck-enabled=false"})
class InstitutionDirectoryIntegrationTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired ImportService imports;@Autowired ObjectMapper json;
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();AuthService.Actor admin;String adminToken;
    static final String PASSWORD="InstitutionDirectory2026!";
    @BeforeEach void setup() {
        admin=new AuthService.Actor(db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString(),"admin","Admin","ADMIN");
        adminToken=auth.login("admin","DemoPass2026!").get("token").toString();
    }
    String scope() {return "dir"+Db.id().replace("-","");}
    String url(String value) {return URLEncoder.encode(value,StandardCharsets.UTF_8);}
    long release() {return db.count("SELECT revision FROM catalog_release WHERE id=1");}
    HttpResponse<String> request(String method,String path,Object body,String token) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(30)).header("Content-Type","application/json");
        if(token!=null)builder.header("Authorization","Bearer "+token);
        return http.send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    JsonNode ok(String method,String path,Object body,String token) throws Exception {var response=request(method,path,body,token);assertEquals(200,response.statusCode(),response.body());return json.readTree(response.body());}
    JsonNode get(String path) throws Exception {return ok("GET",path,null,null);}
    JsonNode post(String path,Object body) throws Exception {return ok("POST",path,body,adminToken);}
    String institution(String name) throws Exception {String id="DIR-I-"+Db.id();post("/api/admin/institutions",Map.of("id",id,"name",name));return id;}
    JsonNode profile(String id) throws Exception {return get("/api/institutions/"+id);}
    JsonNode profile(String id,long revision) throws Exception {return get("/api/institutions/"+id+"?revision="+revision);}
    JsonNode history(String id) throws Exception {return ok("GET","/api/admin/institutions/"+id+"/history",null,adminToken);}
    Map<String,Object> details(String name,String english,String website,String ror) {return Map.of("name",name,"englishName",english,"country","中国","website",website,"emailDomain",URI.create(website).getHost(),"rorId",ror,"reason","登记机构公开资料核验");}
    Map<String,Object> editBody(String id,Map<String,Object> details,boolean reviewed) throws Exception {return Map.of("requestKey",Db.id(),"version",profile(id).get("version").asInt(),"details",details,"reason","PRIVATE_INSTITUTION_REVIEW_SENTINEL","evidenceUrl","https://example.org/institution-evidence","duplicatesReviewed",reviewed);}
    JsonNode edit(String id,Map<String,Object> details,boolean reviewed) throws Exception {return post("/api/admin/institutions/"+id+"/edit",editBody(id,details,reviewed));}
    Map<String,Object> stateBody(String id,boolean enabled) throws Exception {return Map.of("requestKey",Db.id(),"version",profile(id).get("version").asInt(),"enabled",enabled,"reason","按正式来源维护选择状态，不改变已授予权限","evidenceUrl","https://example.org/institution-state");}
    JsonNode enabled(String id,boolean enabled) throws Exception {return post("/api/admin/institutions/"+id+"/state",stateBody(id,enabled));}
    Map<String,Object> mergeBody(String source,String target) throws Exception {return Map.of("requestKey",Db.id(),"sourceId",source,"targetId",target,"sourceVersion",profile(source).get("version").asInt(),"targetVersion",profile(target).get("version").asInt(),"reason","核对原标识与证据后确认仅为同一机构的重复登记，不代表真实机构重组","evidenceUrl","https://example.org/duplicate-institution-evidence","duplicateConfirmed",true);}
    JsonNode merge(String source,String target) throws Exception {return post("/api/admin/institution-merges",mergeBody(source,target));}
    String scholar(String name,String institution) {String id="DIR-S-"+Db.id();db.update("INSERT INTO scholar(id,name,institution_id,bio,simulated) VALUES(?,?,?,'有来源人物元数据，不代表账号认证',TRUE)",id,name,institution);return id;}
    AuthService.Actor user(String role) {String name="dir-user-"+Db.id().substring(0,10);return new AuthService.Actor(auth.createUser(name,PASSWORD,name,role),name,name,role);}
    String token(AuthService.Actor actor) {return auth.login(actor.username(),PASSWORD).get("token").toString();}
    record Published(String id,ImportService.WorkInput input,String source) {}
    Published paper(String title,List<ImportService.Contributor> people,List<String> institutions,List<String> fields) {
        String key=Db.id(),source="InstitutionDirectoryFixture-"+Db.id();
        var input=new ImportService.WorkInput("PAPER",title,"2026","10.5555/institution-dir-"+key,null,null,null,"来源署名原文与机构身份分别保存","Directory test journal",0,"Directory synthetic citations","UNKNOWN",true,key,"https://example.org/directory-work/"+key,people,institutions,fields,Map.of());
        imports.ingest(new ImportService.Batch(Db.id(),source,List.of(input)),admin);return new Published(db.one("SELECT id FROM work WHERE doi=?",input.doi()).get("id").toString(),input,source);
    }
    ImportService.Contributor person(String scholar,String name,String institution) {return new ImportService.Contributor(scholar,name,"AUTHOR",institution);}
    JsonNode work(String id,Long revision) throws Exception {return get("/api/works/"+id+(revision==null?"":"?revision="+revision));}
    JsonNode stats(Published work,Long revision) throws Exception {return get("/api/statistics?dataset=demo&q="+url(work.input().doi())+(revision==null?"":"&revision="+revision));}
    Map<String,Object> portal(String name,String institution) {return Map.of("name",name,"institutionId",institution,"bio","有来源门户申请资料","sourceUrl","https://example.org/directory-portal","orcid","","simulated",true,"evidence","申请人提供机构及来源核验依据");}
    JsonNode action(JsonNode claim,String action,String token,String resolution) throws Exception {return ok("POST","/api/claims/"+claim.get("id").asText()+"/actions",Map.of("version",claim.get("version").asInt(),"action",action,"reason","机构、人物及来源已经逐项核对","evidence","补充明确来源及机构资料","resolution",resolution),token);}
    ImportService.WorkInput project(String institution,ImportService.Contributor contributor) {String key=Db.id();return new ImportService.WorkInput("PROJECT","机构补录项目 "+key,"2026",null,"DIR-P-"+key,"approval_number","合成资助机构","","",null,null,"UNKNOWN",true,key,"https://example.org/directory-project/"+key,List.of(contributor),List.of(institution),List.of(),Map.of());}
    Set<String> ids(JsonNode rows) {var result=new HashSet<String>();for(var row:rows)result.add(row.get("id").asText());return result;}
    Set<String> strings(JsonNode rows) {var result=new HashSet<String>();for(var row:rows)result.add(row.asText());return result;}
    String ror() {String alphabet="0123456789abcdefghjkmnpqrstvwxyz";var random=new Random();var value=new StringBuilder("0");for(int i=0;i<6;i++)value.append(alphabet.charAt(random.nextInt(32)));long number=0;for(char c:value.toString().toCharArray())number=number*32+alphabet.indexOf(c);return value+String.format(Locale.ROOT,"%02d",98-(number*100)%97);}

    @Test void publicInstitutionPagingReachesPastHundredAndEscapesNamesAndRorUrls() throws Exception {
        String scope=scope();var expected=new HashSet<String>();for(int i=0;i<105;i++)expected.add(institution(String.format(Locale.ROOT,"机构%03d %s",i,scope)));
        var found=new HashSet<String>();long version=release();for(int page=0;page<6;page++) {var response=get("/api/institutions?q="+scope+"&page="+page+"&size=20&revision="+version);assertEquals(105,response.get("total").asInt());assertEquals(version,response.get("revision").asLong());for(var row:response.get("items"))assertTrue(found.add(row.get("id").asText()));}
        assertEquals(expected,found);
        String special="特殊, %_ ' "+scope,id=institution(special),ror=ror();edit(id,details(special,"Independent English "+scope,"https://special-"+scope+".example.org",ror),false);
        assertEquals(Set.of(id),ids(get("/api/institutions?q="+url(special)+"&size=100").get("items")));
        for(String query:List.of(id,ror,"https://ror.org/"+ror,"Independent English "+scope))assertTrue(ids(get("/api/institutions?q="+url(query)).get("items")).contains(id),query);
        assertEquals(400,request("GET","/api/institutions?page=-1",null,null).statusCode());assertEquals(400,request("GET","/api/institutions?size=101",null,null).statusCode());
    }

    @Test void editingNamesPreservesOldCatalogLabelsAndOldAliasesWithoutExposingReviewReasons() throws Exception {
        String scope=scope(),oldName="原机构 "+scope,id=institution(oldName),scholar=scholar("学者"+scope,id);
        var work=paper("Versioned institution "+scope,List.of(person(scholar,"来源人名",id)),List.of(id),List.of());long old=release();
        String renamed="更正机构 "+scope;var body=editBody(id,details(renamed,"Former English "+scope,"https://rename-"+scope+".example.org",""),false);post("/api/admin/institutions/"+id+"/edit",body);long current=release();
        assertTrue(current>old);assertEquals(oldName,profile(id,old).get("name").asText());assertEquals(renamed,profile(id).get("name").asText());
        assertEquals(oldName,work(work.id(),old).at("/contributors/0/institutionName").asText());assertEquals(oldName,work(work.id(),old).at("/institutions/0/name").asText());
        assertEquals(renamed,work(work.id(),null).at("/institutions/0/name").asText());assertEquals(oldName,stats(work,old).at("/institutions/0/name").asText());assertEquals(renamed,stats(work,null).at("/institutions/0/name").asText());
        var publicAlias=get("/api/institutions?q="+url(oldName));assertTrue(ids(publicAlias.get("items")).contains(id));assertFalse(publicAlias.toString().contains("PRIVATE_INSTITUTION_REVIEW_SENTINEL"));
        long repeated=release();int events=history(id).get("events").size();post("/api/admin/institutions/"+id+"/edit",body);assertEquals(repeated,release());assertEquals(events,history(id).get("events").size());
        var changed=new HashMap<>(body);changed.put("reason","相同幂等键不可改写请求内容");assertEquals(409,request("POST","/api/admin/institutions/"+id+"/edit",changed,adminToken).statusCode());
    }

    @Test void sameNamesAndSharedDomainsRequireExplicitReviewAndRemainIndependentWhileRorConflictsBlock() throws Exception {
        String scope=scope(),a=institution("院系甲"+scope),b=institution("院系乙"+scope),website="https://shared-"+scope+".example.org",name="同名学院"+scope;
        edit(a,details(name,"Shared School "+scope,website,""),false);var second=editBody(b,details(name,"Shared School "+scope,website,""),false);
        assertEquals(409,request("POST","/api/admin/institutions/"+b+"/edit",second,adminToken).statusCode());assertEquals("院系乙"+scope,profile(b).get("name").asText());
        assertTrue(profile(b).get("duplicateCandidates").isArray());var reviewed=new HashMap<>(second);reviewed.put("duplicatesReviewed",true);post("/api/admin/institutions/"+b+"/edit",reviewed);
        assertEquals(Set.of(a,b),ids(get("/api/institutions?q="+url(name)+"&size=100").get("items")));assertEquals(a,profile(a).get("canonicalId").asText());assertEquals(b,profile(b).get("canonicalId").asText());
        String rorA=ror(),rorB=ror();edit(a,details(name,"Shared School "+scope,website,rorA),true);edit(b,details(name,"Shared School "+scope,website,rorB),true);
        assertEquals(409,request("POST","/api/admin/institutions/"+b+"/edit",editBody(b,details(name,"Shared School "+scope,website,rorA),true),adminToken).statusCode());
        assertEquals(409,request("POST","/api/admin/institution-merges",mergeBody(a,b),adminToken).statusCode());
    }

    @Test void duplicateMergeDeduplicatesNewStatisticsAndKeepsOriginalIdsRawMappingsSourcesAndAuthorization() throws Exception {
        String scope=scope(),source=institution("重复源"+scope),target=institution("规范机构"+scope),scholar=scholar("独立人物"+scope,source);var owner=user("RESEARCHER");
        var contribution=new ImportService.Contributor(scholar,"来源姓名","AUTHOR",source,"",List.of("原机构甲"+scope,"原机构乙"+scope),List.of(new ImportService.AffiliationMatch("原机构甲"+scope,source),new ImportService.AffiliationMatch("原机构乙"+scope,target)));
        var work=paper("Merge institutions "+scope,List.of(contribution),List.of(source,target),List.of());
        db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",owner.id(),scholar);db.update("INSERT INTO outcome_binding(user_id,work_id,scholar_id,contribution_role,personal_note) VALUES(?,?,?,'AUTHOR',?)",owner.id(),work.id(),scholar,"本人私人说明"+scope);
        var portals=db.rows("SELECT * FROM portal_binding WHERE user_id=?",owner.id());var outcomes=db.rows("SELECT * FROM outcome_binding WHERE user_id=?",owner.id());
        var raw=db.rows("SELECT * FROM contributor WHERE work_id=?",work.id());var mappings=db.rows("SELECT * FROM contributor_affiliation WHERE work_id=? ORDER BY source_hash",work.id());var sourceRecords=db.rows("SELECT id,work_id,checksum,raw_json FROM source_record WHERE work_id=?",work.id());long old=release();
        assertEquals(Set.of(source,target),ids(stats(work,old).get("institutions")));var request=mergeBody(source,target);post("/api/admin/institution-merges",request);long merged=release();
        var redirect=profile(source);assertEquals(target,redirect.get("id").asText());assertEquals(source,redirect.get("requestedId").asText());assertTrue(redirect.get("merged").asBoolean());assertEquals(source,redirect.at("/rawProfile/id").asText());assertTrue(strings(redirect.get("relatedIds")).containsAll(Set.of(source,target)));
        assertEquals(source,profile(source,old).get("id").asText());assertEquals(Set.of(source,target),ids(stats(work,old).get("institutions")));assertEquals(Set.of(target),ids(stats(work,null).get("institutions")));assertEquals(1,stats(work,null).at("/institutions/0/count").asInt());assertEquals(1,stats(work,null).at("/metrics/total").asInt());
        for(String institution:List.of(source,target))assertEquals(1,get("/api/works?dataset=demo&q="+url(work.input().doi())+"&institution="+institution).get("total").asInt());
        assertEquals(raw,db.rows("SELECT * FROM contributor WHERE work_id=?",work.id()));assertEquals(mappings,db.rows("SELECT * FROM contributor_affiliation WHERE work_id=? ORDER BY source_hash",work.id()));assertEquals(sourceRecords,db.rows("SELECT id,work_id,checksum,raw_json FROM source_record WHERE work_id=?",work.id()));
        assertEquals(portals,db.rows("SELECT * FROM portal_binding WHERE user_id=?",owner.id()));assertEquals(outcomes,db.rows("SELECT * FROM outcome_binding WHERE user_id=?",owner.id()));assertEquals(source,db.one("SELECT institution_id FROM scholar WHERE id=?",scholar).get("institutionId"));
        assertFalse(redirect.toString().contains("本人私人说明"));assertFalse(work(work.id(),null).toString().contains("本人私人说明"));int events=history(source).get("events").size();post("/api/admin/institution-merges",request);assertEquals(merged,release());assertEquals(events,history(source).get("events").size());
    }

    @Test void chainedMergesRespectEveryReleaseAndRejectCyclesDisabledTargetsAndUnconfirmedActions() throws Exception {
        String scope=scope(),a=institution("A"+scope),b=institution("B"+scope),c=institution("C"+scope);long before=release();
        var unconfirmed=new HashMap<>(mergeBody(a,b));unconfirmed.put("duplicateConfirmed",false);assertEquals(400,request("POST","/api/admin/institution-merges",unconfirmed,adminToken).statusCode());
        merge(a,b);long ab=release();merge(b,c);assertEquals(a,profile(a,before).get("id").asText());assertEquals(b,profile(a,ab).get("id").asText());assertEquals(c,profile(a).get("id").asText());assertEquals(c,profile(b).get("id").asText());
        assertTrue(ids(get("/api/institutions?q="+url("A"+scope)).get("items")).contains(c));assertEquals(409,request("POST","/api/admin/institution-merges",mergeBody(c,a),adminToken).statusCode());
        String disabled=institution("disabled"+scope),fresh=institution("fresh"+scope);enabled(disabled,false);assertEquals(409,request("POST","/api/admin/institution-merges",mergeBody(fresh,disabled),adminToken).statusCode());
    }

    @Test void disabledInstitutionsRetainOldRecordsAndGrantsButCannotBeUsedForNewSelections() throws Exception {
        String scope=scope(),id=institution("停用机构"+scope),scholar=scholar("原成员"+scope,id);var owner=user("RESEARCHER");var work=paper("Existing disabled institution "+scope,List.of(person(scholar,"来源人名",id)),List.of(id),List.of());
        db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",owner.id(),scholar);db.update("INSERT INTO outcome_binding(user_id,work_id,scholar_id,contribution_role,personal_note) VALUES(?,?,?,'AUTHOR','停用仍保留私人说明')",owner.id(),work.id(),scholar);
        var grants=db.rows("SELECT * FROM outcome_binding WHERE user_id=?",owner.id());long old=release();var body=stateBody(id,false);post("/api/admin/institutions/"+id+"/state",body);long disabled=release();
        assertEquals("DISABLED",profile(id).get("state").asText());assertEquals("ACTIVE",profile(id,old).get("state").asText());assertEquals(Set.of(id),ids(get("/api/institutions?q="+scope+"&state=disabled").get("items")));assertTrue(get("/api/institutions?q="+scope+"&state=active").get("items").isEmpty());
        assertEquals(id,work(work.id(),null).at("/contributors/0/institutionId").asText());assertEquals(grants,db.rows("SELECT * FROM outcome_binding WHERE user_id=?",owner.id()));assertEquals(1,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",owner.id()));
        var newScholar=Map.of("id","DIR-S-"+Db.id(),"name","新选择机构的合成人物","institutionId",id,"bio","新关系须拒绝","simulated",true);assertEquals(409,request("POST","/api/admin/scholars",newScholar,adminToken).statusCode());
        var applicant=user("RESEARCHER");var portal=Map.of("name","新建门户"+scope,"institutionId",id,"bio","","sourceUrl","https://example.org/new-portal","orcid","","simulated",true,"evidence","新机构关系不得选停用项");assertEquals(409,request("POST","/api/portal-applications",portal,token(applicant)).statusCode());
        String key=Db.id();var novel=new ImportService.WorkInput("PAPER","New disabled reference "+scope,"2026","10.5555/disabled-"+key,null,null,null,"","",null,null,"UNKNOWN",true,key,"https://example.org/disabled-new",List.of(),List.of(id),List.of(),Map.of());assertEquals(409,request("POST","/api/admin/imports",new ImportService.Batch(Db.id(),"DisabledNewFixture",List.of(novel)),adminToken).statusCode());
        var original=work.input();var retained=new ImportService.WorkInput(original.type(),original.title()+" 更正题名",original.date(),original.doi(),original.identifier(),original.identifierType(),original.authority(),original.abstractText(),original.venue(),original.citationCount(),original.citationSource(),original.oaStatus(),original.simulated(),original.sourceKey(),original.sourceUrl(),original.contributors(),original.institutionIds(),original.fields(),original.details());
        post("/api/admin/imports",new ImportService.Batch(Db.id(),work.source(),List.of(retained)));assertEquals(retained.title(),work(work.id(),null).get("title").asText());assertEquals(id,work(work.id(),null).at("/contributors/0/institutionId").asText());
        long afterRetained=release();post("/api/admin/institutions/"+id+"/state",body);assertEquals(afterRetained,release());enabled(id,true);assertEquals("ACTIVE",profile(id).get("state").asText());assertEquals("DISABLED",profile(id,disabled).get("state").asText());
    }

    @Test void portalLinkUsesCanonicalInstitutionAndKeepsTheExistingScholarsOriginalInstitution() throws Exception {
        String scope=scope(),source=institution("门户原机构"+scope),target=institution("门户规范机构"+scope),name="待认领人物"+scope,scholar=scholar(name,source);merge(source,target);
        var applicant=user("RESEARCHER");String token=token(applicant);var claim=ok("POST","/api/portal-applications",portal(name,target),token);
        var detail=ok("GET","/api/claims/"+claim.get("id").asText(),null,token);assertTrue(ids(detail.at("/portal/candidates")).contains(scholar));
        claim=action(action(claim,"SUBMIT",token,""),"TAKE",adminToken,"");action(claim,"APPROVE",adminToken,"LINK:"+scholar);
        assertEquals(scholar,db.one("SELECT scholar_id FROM portal_binding WHERE user_id=?",applicant.id()).get("scholarId"));assertEquals(source,db.one("SELECT institution_id FROM scholar WHERE id=?",scholar).get("institutionId"));
        assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=?",applicant.id()));
    }

    @Test void pendingPortalCannotPublishDisabledOrMergedInstitutionUntilApplicantExplicitlyReselects() throws Exception {
        String scope=scope(),source=institution("草稿原机构"+scope),target=institution("草稿规范机构"+scope),name="待建门户"+scope;var applicant=user("RESEARCHER");String token=token(applicant);
        var claim=ok("POST","/api/portal-applications",portal(name,source),token);claim=action(action(claim,"SUBMIT",token,""),"TAKE",adminToken,"");enabled(source,false);
        var approve=Map.of("version",claim.get("version").asInt(),"action","APPROVE","reason","停用后不得新增门户机构关系","resolution","CREATE");String path="/api/claims/"+claim.get("id").asText()+"/actions";assertEquals(409,request("POST",path,approve,adminToken).statusCode());
        assertEquals("DISABLED",ok("GET","/api/claims/"+claim.get("id").asText(),null,token).at("/portal/institutionState").asText());enabled(source,true);merge(source,target);assertEquals(409,request("POST",path,approve,adminToken).statusCode());
        assertEquals(source,db.one("SELECT institution_id FROM portal_application WHERE claim_id=?",claim.get("id").asText()).get("institutionId"));assertEquals(0,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",applicant.id()));
        claim=action(claim,"NEED_MORE_INFO",adminToken,"");claim=ok("POST","/api/portal-applications/"+claim.get("id").asText(),Map.of("version",claim.get("version").asInt(),"details",portal(name,target)),token);
        claim=action(action(claim,"SUBMIT",token,""),"TAKE",adminToken,"");action(claim,"APPROVE",adminToken,"CREATE");assertEquals(target,db.one("SELECT s.institution_id FROM scholar s JOIN portal_binding p ON p.scholar_id=s.id WHERE p.user_id=?",applicant.id()).get("institutionId"));
    }

    @Test void newOutcomeDraftsValidateEveryInstitutionReferenceAndRecheckStatusBeforeApproval() throws Exception {
        String scope=scope(),active=institution("补录可用机构"+scope),blocked=institution("补录停用机构"+scope),target=institution("补录规范机构"+scope);enabled(blocked,false);var applicant=user("RESEARCHER");String token=token(applicant),raw="补录来源机构原文"+scope;
        var references=List.of(project(blocked,new ImportService.Contributor(null,"来源负责人","PI",active)),project(active,new ImportService.Contributor(null,"来源负责人","PI",blocked)),project(active,new ImportService.Contributor(null,"来源负责人","PI",active,"",List.of(raw),List.of(new ImportService.AffiliationMatch(raw,blocked)))));
        for(var input:references)assertEquals(409,request("POST","/api/outcome-applications",Map.of("work",input,"evidence","有来源新增项目资料"),token).statusCode());
        enabled(blocked,true);var input=project(active,new ImportService.Contributor(null,"来源负责人","PI",active,"",List.of(raw),List.of(new ImportService.AffiliationMatch(raw,blocked))));var claim=ok("POST","/api/outcome-applications",Map.of("work",input,"evidence","有来源新增项目资料"),token);claim=action(action(claim,"SUBMIT",token,""),"TAKE",adminToken,"");enabled(blocked,false);
        var approve=Map.of("version",claim.get("version").asInt(),"action","APPROVE","reason","补录发布前再次核对所有来源机构","resolution","DISTINCT");String path="/api/claims/"+claim.get("id").asText()+"/actions";assertEquals(409,request("POST",path,approve,adminToken).statusCode());enabled(blocked,true);merge(blocked,target);assertEquals(409,request("POST",path,approve,adminToken).statusCode());
        var detail=ok("GET","/api/claims/"+claim.get("id").asText(),null,token);assertEquals(blocked,detail.at("/supplement/work/contributors/0/affiliationMatches/0/institutionId").asText());assertEquals(0,db.count("SELECT COUNT(*) FROM work WHERE identifier=?",input.identifier()));assertEquals("UNDER_REVIEW",detail.get("state").asText());
    }

    @Test void twoAdministratorsCannotOverwriteTheSameInstitutionVersion() throws Exception {
        String scope=scope(),id=institution("竞争机构"+scope);var second=user("ADMIN");String secondToken=token(second);long before=release();var a=editBody(id,details("管理员甲"+scope,"","https://a-"+scope+".example.org",""),true);var b=editBody(id,details("管理员乙"+scope,"","https://b-"+scope+".example.org",""),true);var start=new CountDownLatch(1);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var one=pool.submit(()->{start.await();return request("POST","/api/admin/institutions/"+id+"/edit",a,adminToken).statusCode();});var two=pool.submit(()->{start.await();return request("POST","/api/admin/institutions/"+id+"/edit",b,secondToken).statusCode();});start.countDown();
            var statuses=List.of(one.get(30,TimeUnit.SECONDS),two.get(30,TimeUnit.SECONDS));assertEquals(1,statuses.stream().filter(s->s==200).count());assertEquals(1,statuses.stream().filter(s->s==409).count());
        }
        assertEquals(before+1,release());assertTrue(Set.of("管理员甲"+scope,"管理员乙"+scope).contains(profile(id).get("name").asText()));
    }

    @Test void failedGovernanceEvidenceWriteRollsBackProfileAliasesHistoryAndPointerAndCanRetry() throws Exception {
        String scope=scope(),id=institution("事务原名"+scope);var before=profile(id);var beforeHistory=history(id);long release=release();var body=editBody(id,details("事务更正"+scope,"English alias "+scope,"https://rollback-"+scope+".example.org",""),true);
        String constraint="institution_failure_"+Db.id().replace("-","");db.update("ALTER TABLE institution_change ADD CONSTRAINT "+constraint+" CHECK(institution_id<>'"+id+"' OR revision<="+release+")");
        try {assertEquals(409,request("POST","/api/admin/institutions/"+id+"/edit",body,adminToken).statusCode());}finally {db.update("ALTER TABLE institution_change DROP CONSTRAINT "+constraint);}
        assertEquals(release,release());assertEquals(before.get("name"),profile(id).get("name"));assertEquals(before.get("version"),profile(id).get("version"));var failed=history(id);for(String section:List.of("events","profiles","identities","aliases"))assertEquals(beforeHistory.get(section).size(),failed.get(section).size(),section);
        post("/api/admin/institutions/"+id+"/edit",body);assertEquals(release+1,release());assertEquals("事务更正"+scope,profile(id).get("name").asText());post("/api/admin/institutions/"+id+"/edit",body);assertEquals(release+1,release());
    }

    @Test void scholarCurrentInstitutionAndRegisteredFieldsStaySeparateFromHistoricalAffiliationsAndOutcomeFields() throws Exception {
        String scope=scope(),current=institution("当前机构"+scope),historical=institution("历史机构"+scope),name="人物"+scope,scholar=scholar(name,current),registered="登记研究领域"+scope,outcome="署名成果领域"+scope;
        paper("Historical field "+scope,List.of(person(scholar,name,historical)),List.of(historical),List.of(outcome));
        var body=Map.of("requestKey",Db.id(),"baseRevision",release(),"fields",List.of(registered),"sourceName","公开研究领域来源","sourceUrl","https://example.org/scholar-fields","reason","PRIVATE_SCHOLAR_FIELD_REASON_SENTINEL");post("/api/admin/scholars/"+scholar+"/fields",body);long old=release();
        String base="/api/scholars?dataset=demo&q="+url(name)+"&page=0&size=20";
        assertEquals(Set.of(scholar),ids(get(base+"&institution="+current).get("items")));assertTrue(get(base+"&institution="+historical).get("items").isEmpty());
        assertEquals(Set.of(scholar),ids(get(base+"&field="+url(registered)).get("items")));assertTrue(get(base+"&field="+url(outcome)).get("items").isEmpty());assertEquals(Set.of(scholar),ids(get(base+"&field="+url(outcome)+"&fieldScope=outcomes").get("items")));
        var publicFields=get("/api/scholars/"+scholar+"/fields");assertEquals(Set.of(registered),strings(publicFields.get("fields")));assertEquals("公开研究领域来源",publicFields.get("sourceName").asText());assertFalse(publicFields.toString().contains("PRIVATE_SCHOLAR_FIELD_REASON_SENTINEL"));
        String replacement="新登记研究领域"+scope;post("/api/admin/scholars/"+scholar+"/fields",Map.of("requestKey",Db.id(),"baseRevision",release(),"fields",List.of(replacement),"sourceName","新公开来源","sourceUrl","https://example.org/scholar-fields-new","reason","明确更新有来源标签"));
        assertEquals(Set.of(registered),strings(get("/api/scholars/"+scholar+"/fields?revision="+old).get("fields")));assertEquals(Set.of(replacement),strings(get("/api/scholars/"+scholar+"/fields").get("fields")));assertEquals(Set.of(scholar),ids(get(base+"&field="+url(registered)+"&revision="+old).get("items")));assertTrue(get(base+"&field="+url(registered)).get("items").isEmpty());
        assertEquals(400,request("GET",base+"&fieldScope=inferred-biography",null,null).statusCode());assertTrue(get("/api/scholars?dataset=demo&q="+url(name)).isArray());
    }

    @Test void confirmedPersonAliasesFindEveryIndependentTargetWithoutPublishingPrivateReviewReasons() throws Exception {
        String scope=scope(),institution=institution("别名机构"+scope),alias="共同来源别名"+scope;var scholars=new HashSet<String>();
        for(int i=0;i<2;i++) {
            String scholar=scholar("规范人物"+i+scope,institution);scholars.add(scholar);var work=paper("Alias person "+i+scope,List.of(person(null,alias,null)),List.of(),List.of());
            var review=post("/api/admin/matches",Map.of("kind","PERSON","workId",work.id(),"position",1,"targetId",scholar,"baseRevision",db.count("SELECT revision FROM work WHERE id=?",work.id()),"aliasText",alias,"reason","PRIVATE_ALIAS_CREATION_SENTINEL","evidenceUrl","https://example.org/alias-evidence"));
            post("/api/admin/matches/"+review.get("id").asText(),Map.of("version",review.get("version").asInt(),"action","ADOPT","reason","PRIVATE_ALIAS_DECISION_SENTINEL"));
        }
        var publicSearch=get("/api/scholars?dataset=demo&q="+url(alias)+"&page=0&size=20");assertEquals(scholars,ids(publicSearch.get("items")));assertFalse(publicSearch.toString().contains("PRIVATE_ALIAS_"));
        for(String scholar:scholars)assertEquals(0,db.count("SELECT COUNT(*) FROM portal_binding WHERE scholar_id=?",scholar));
    }

    @Test void pendingSourceMatchesCannotSilentlyAdoptAnEditedDisabledOrMergedInstitutionTarget() throws Exception {
        String scope=scope(),source=institution("复核源机构"+scope),target=institution("复核规范机构"+scope),raw="来源机构原文"+scope;
        var contribution=new ImportService.Contributor(null,"未识别来源人","AUTHOR",null,"",List.of(raw));var work=paper("Pending institution match "+scope,List.of(contribution),List.of(),List.of());
        var review=post("/api/admin/matches",Map.of("kind","INSTITUTION","workId",work.id(),"position",1,"targetId",source,"baseRevision",db.count("SELECT revision FROM work WHERE id=?",work.id()),"aliasText",raw,"reason","只建立明确目标资料快照","evidenceUrl","https://example.org/pending-institution"));String id=review.get("id").asText();
        edit(source,details("更正复核源机构"+scope,"","https://pending-"+scope+".example.org",""),false);
        assertEquals(409,request("POST","/api/admin/matches/"+id,Map.of("version",0,"action","ADOPT","reason","目标已经改版应重新核对"),adminToken).statusCode());
        review=post("/api/admin/matches/"+id+"/refresh",Map.of("version",0,"baseRevision",db.count("SELECT revision FROM work WHERE id=?",work.id()),"reason","明确核对更正后的目标"));enabled(source,false);
        assertEquals(409,request("POST","/api/admin/matches/"+id,Map.of("version",review.get("version").asInt(),"action","ADOPT","reason","停用目标不得直接采纳"),adminToken).statusCode());enabled(source,true);merge(source,target);
        assertEquals(409,request("POST","/api/admin/matches/"+id,Map.of("version",review.get("version").asInt(),"action","ADOPT","reason","归并目标不得静默换成规范机构"),adminToken).statusCode());
        assertEquals(source,ok("GET","/api/admin/matches/"+id,null,adminToken).get("targetId").asText());assertEquals(0,db.count("SELECT COUNT(*) FROM contributor_affiliation WHERE work_id=?",work.id()));assertEquals(List.of(raw),json.readValue(work(work.id(),null).at("/contributors/0/rawAffiliationsJson").asText(),List.class));
    }

    @Test void publicReadAndAdministrativeMutationPermissionsAndInputBoundariesAreEnforced() throws Exception {
        String scope=scope(),id=institution("权限机构"+scope);var user=user("RESEARCHER");String userToken=token(user);var body=editBody(id,details("更新权限机构"+scope,"","https://permissions-"+scope+".example.org",""),false);
        for(String path:List.of("/api/institutions?q="+scope,"/api/institutions/"+id))assertEquals(200,request("GET",path,null,null).statusCode());
        String history="/api/admin/institutions/"+id+"/history";assertEquals(401,request("GET",history,null,null).statusCode());assertEquals(403,request("GET",history,null,userToken).statusCode());
        for(String path:List.of("/api/admin/institutions/"+id+"/edit","/api/admin/institutions/"+id+"/state","/api/admin/institution-merges")) {
            Object input=path.endsWith("/edit")?body:path.endsWith("/state")?stateBody(id,false):mergeBody(id,institution("权限目标"+scope));assertEquals(401,request("POST",path,input,null).statusCode());assertEquals(403,request("POST",path,input,userToken).statusCode());
        }
        var invalid=new HashMap<>(body);invalid.put("evidenceUrl","file:///private-local-file");assertEquals(400,request("POST","/api/admin/institutions/"+id+"/edit",invalid,adminToken).statusCode());
        assertEquals(400,request("GET","/api/institutions?state=unknown",null,null).statusCode());assertEquals(410,request("GET","/api/institutions?revision="+(release()+100),null,null).statusCode());
        String scholar=scholar("字段权限"+scope,id);var fields=Map.of("requestKey",Db.id(),"baseRevision",release(),"fields",List.of("研究字段"+scope),"sourceName","字段来源","sourceUrl","https://example.org/fields","reason","明确字段依据");String path="/api/admin/scholars/"+scholar+"/fields";
        assertEquals(401,request("POST",path,fields,null).statusCode());assertEquals(403,request("POST",path,fields,userToken).statusCode());
        var invalidFields=new HashMap<String,Object>(fields);invalidFields.put("fields",List.of("x".repeat(101)));assertEquals(400,request("POST",path,invalidFields,adminToken).statusCode());
    }
    @Test void scholarCreationCannotShiftAnAlreadyPinnedDirectoryPage() throws Exception {
        String scope=scope(),institution=institution("分页机构"+scope),name="固定人物"+scope;
        var expected=new HashSet<String>();
        for(int i=0;i<2;i++) {String id="PIN-"+Db.id();post("/api/admin/scholars",Map.of("id",id,"name",name,"institutionId",institution,"bio","合成独立人物","simulated",true));expected.add(id);}
        long pinned=release();String base="/api/scholars?dataset=demo&q="+url(name)+"&page=0&size=20";
        assertEquals(expected,ids(get(base+"&revision="+pinned).get("items")));
        String fresh="PIN-"+Db.id();post("/api/admin/scholars",Map.of("id",fresh,"name",name,"institutionId",institution,"bio","稍后新登记的合成人物","simulated",true));
        assertEquals(expected,ids(get(base+"&revision="+pinned).get("items")));assertEquals(2,get(base+"&revision="+pinned).get("total").asInt());assertEquals(3,get(base).get("total").asInt());
        assertEquals(404,request("GET","/api/scholars/"+fresh+"/fields?revision="+pinned,null,null).statusCode());
        var applicant=user("RESEARCHER");String token=token(applicant);var claim=ok("POST","/api/portal-applications",portal(name,institution),token);claim=action(action(claim,"SUBMIT",token,""),"TAKE",adminToken,"");long beforePortal=release();action(claim,"APPROVE",adminToken,"CREATE");
        assertEquals(3,get(base+"&revision="+beforePortal).get("total").asInt());assertEquals(4,get(base).get("total").asInt());
    }

    @Test void changingOneKnownSameNamedPersonToAnotherCannotReuseADisabledAffiliation() throws Exception {
        String scope=scope(),institution=institution("同名权限机构"+scope),name="同名独立人物"+scope,a=scholar(name,institution),b=scholar(name,institution),raw="保留的来源机构原文"+scope;
        var originals=List.of(person(a,name,institution),new ImportService.Contributor(a,name,"AUTHOR",null,"",List.of(raw),List.of(new ImportService.AffiliationMatch(raw,institution))));
        var works=new ArrayList<Published>();for(var original:originals)works.add(paper("停用关系保留 "+Db.id(),List.of(original),List.of(institution),List.of()));enabled(institution,false);long before=release();
        for(var published:works) {
            var w=published.input();var old=w.contributors().getFirst();var replacement=new ImportService.Contributor(b,old.name(),old.role(),old.institutionId(),old.orcid(),old.rawAffiliations(),old.affiliationMatches());
            var changed=new ImportService.WorkInput(w.type(),w.title(),w.date(),w.doi(),w.identifier(),w.identifierType(),w.authority(),w.abstractText(),w.venue(),w.citationCount(),w.citationSource(),w.oaStatus(),w.simulated(),w.sourceKey(),w.sourceUrl(),List.of(replacement),w.institutionIds(),w.fields(),w.details());
            assertEquals(409,request("POST","/api/admin/imports",new ImportService.Batch(Db.id(),published.source(),List.of(changed)),adminToken).statusCode());
            assertEquals(a,db.one("SELECT scholar_id FROM contributor WHERE work_id=?",published.id()).get("scholarId"));assertEquals(before,release());
        }
    }

    @Test void conflictingStrongRorCannotBeMergedThroughAnEmptyCanonicalTargetOrAnEditedHistoricalAlias() throws Exception {
        String scope=scope(),a=institution("ROR甲"+scope),b=institution("ROR空目标"+scope),c=institution("ROR乙"+scope),x=ror(),y=ror();while(y.equals(x)) y=ror();
        edit(a,details("ROR甲"+scope,"","https://ror-a-"+scope+".example.org",x),true);edit(c,details("ROR乙"+scope,"","https://ror-c-"+scope+".example.org",y),true);merge(a,b);long before=release();
        assertEquals(409,request("GET","/api/admin/institution-merges/preview?source="+c+"&target="+b,null,adminToken).statusCode());assertEquals(409,request("POST","/api/admin/institution-merges",mergeBody(c,b),adminToken).statusCode());assertEquals(before,release());assertEquals(c,profile(c).get("canonicalId").asText());
        edit(c,details("ROR乙"+scope,"","https://ror-c-"+scope+".example.org",""),true);assertTrue(profile(c).get("aliases").toString().contains(y));before=release();
        assertEquals(409,request("GET","/api/admin/institution-merges/preview?source="+c+"&target="+b,null,adminToken).statusCode());assertEquals(409,request("POST","/api/admin/institution-merges",mergeBody(c,b),adminToken).statusCode());assertEquals(before,release());
    }

}
