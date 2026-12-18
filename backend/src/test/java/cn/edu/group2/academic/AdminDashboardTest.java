package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:admindashboard;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false","app.crawl.precheck-enabled=false"})
class AdminDashboardTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired AdminDashboardService dashboard;@Autowired ClaimService claims;@Autowired FeedbackService feedback;@Autowired IndexRequestService indexes;@Autowired ImportService imports;@Autowired ObjectMapper json;
    @LocalServerPort int port;AuthService.Actor admin;final HttpClient http=HttpClient.newHttpClient();
    @BeforeEach void setup() {admin=new AuthService.Actor(db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString(),"admin","Admin","ADMIN");}
    AuthService.Actor user(String role) {String name="dash-"+Db.id().substring(0,10);return new AuthService.Actor(auth.createUser(name,"DashboardTest2026!",name,role),name,name,role);}
    JsonNode summary() {return json.valueToTree(dashboard.summary(admin));}
    boolean containsId(JsonNode rows,String id) {for(var row:rows) if(row.get("id").asText().equals(id)) return true;return false;}
    JsonNode kind(JsonNode summary,String kind) {for(var row:summary.get("claims")) if(row.get("kind").asText().equals(kind)) return row;throw new AssertionError("Missing claim kind "+kind);}
    Map<String,Object> action(Map<String,Object> claim,String action,AuthService.Actor actor) {return claims.action(claim.get("id").toString(),new ClaimService.Action(((Number)claim.get("version")).intValue(),action,"已核对管理员待办流程",null),actor);}
    HttpResponse<String> get(String path,String token) throws Exception {var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path));if(token!=null) b.header("Authorization","Bearer "+token);return http.send(b.GET().build(),HttpResponse.BodyHandlers.ofString());}
    @Test void summaryIncludesEveryClaimKindFeedbackAndExpiredLeasesWithoutPrivateMaterials() {
        var owner=user("USER");var before=summary();var kinds=new HashSet<String>();for(var row:before.get("claims")) kinds.add(row.get("kind").asText());assertEquals(new HashSet<>(AdminDashboardService.CLAIM_KINDS),kinds);
        var draft=claims.create(new ClaimService.Create("IDENTITY",owner.id(),"真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：私有申请材料哨兵，不得出现在待办摘要",""),owner);var pending=action(draft,"SUBMIT",owner);
        assertEquals(kind(before,"IDENTITY").get("pending").asLong()+1,kind(summary(),"IDENTITY").get("pending").asLong());var reviewing=action(pending,"TAKE",admin);db.update("UPDATE claim SET lease_until=0 WHERE id=?",reviewing.get("id"));
        assertTrue(summary().get("expiredClaimLeases").asLong()>0);assertFalse(summary().toString().contains("私有申请材料哨兵"));
        var row=json.valueToTree(feedback.create(new FeedbackService.Create("PORTAL","S1","OTHER","私有反馈哨兵","https://example.org/dashboard-feedback",null,null),owner,FeedbackService.clientKey(Db.id())));long waiting=before.get("feedbackPending").asLong();assertEquals(waiting+1,summary().get("feedbackPending").asLong());
        db.update("UPDATE public_feedback SET state='UNDER_REVIEW',lease_until=0 WHERE id=?",row.get("id").asText());assertTrue(summary().get("expiredFeedbackLeases").asLong()>0);assertFalse(summary().toString().contains("私有反馈哨兵"));
        assertEquals(db.count("SELECT COUNT(*) FROM match_review WHERE state='OPEN'"),summary().get("matchOpen").asLong());
        var expired=json.valueToTree(dashboard.claims("","EXPIRED",0,100,admin));
        assertEquals(summary().get("expiredClaimLeases").asLong(),expired.get("total").asLong());
        assertTrue(containsId(expired.get("items"),reviewing.get("id").toString()));
        var stale=json.valueToTree(feedback.queue(admin,0,100,"EXPIRED"));
        assertEquals(summary().get("expiredFeedbackLeases").asLong(),stale.get("total").asLong());
        assertTrue(containsId(stale.get("items"),row.get("id").asText()));
        assertEquals(summary().get("feedbackPending").asLong(),json.valueToTree(feedback.queue(admin,0,100,"ACTIVE")).get("total").asLong());
        assertFalse(containsId(json.valueToTree(feedback.queue(admin,0,100,"PENDING")).get("items"),row.get("id").asText()));
    }
    @Test void adminClaimQueueFiltersKindsAndStatesWithoutChangingWorkflowData() {
        var a=user("USER");var b=user("USER");var pending=action(claims.create(new ClaimService.Create("IDENTITY",a.id(),"真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：Pending identity",""),a),"SUBMIT",a);var draft=claims.create(new ClaimService.Create("IDENTITY",b.id(),"Draft identity",""),b);
        var page=json.valueToTree(dashboard.claims("IDENTITY","PENDING_REVIEW",0,100,admin));assertTrue(containsId(page.get("items"),pending.get("id").toString()));assertFalse(containsId(page.get("items"),draft.get("id").toString()));
        for(var row:page.get("items")) {assertEquals("IDENTITY",row.get("kind").asText());assertEquals("PENDING_REVIEW",row.get("state").asText());}
        assertEquals("DRAFT",db.one("SELECT state FROM claim WHERE id=?",draft.get("id")).get("state"));assertEquals(400,assertThrows(ApiException.class,()->dashboard.claims("UNKNOWN","",0,20,admin)).status);
    }
    @Test void approvedIndexTaskAttentionTracksStoppedRetryFailedAndPartialStates() {
        db.update("UPDATE crawl_source SET enabled=TRUE,schedule_enabled=FALSE WHERE id='crossref'");var owner=user("RESEARCHER");String doi="10.5555/dashboard-"+Db.id();
        var scope=new IndexRequestService.Scope("PAPER",doi,"","Dashboard paper","",2026,"","","https://example.org/dashboard-index","",10);
        var approved=action(action(action(indexes.create(new IndexRequestService.Details(scope,"私有补采依据"),owner),"SUBMIT",owner),"TAKE",admin),"APPROVE",admin);String id=approved.get("id").toString(),task=db.one("SELECT current_task_id FROM index_application WHERE claim_id=?",id).get("currentTaskId").toString();
        for(String state:List.of("FAILED","STOPPED","RETRYING","SUCCESS")) {
            db.update("UPDATE crawl_task SET state=?,completion_reason=?,runnable=FALSE WHERE id=?",state,state.equals("SUCCESS")?"LIMIT_REACHED":"",task);
            var page=json.valueToTree(dashboard.indexAttention(0,100,admin));JsonNode found=null;for(var row:page.get("items")) if(row.get("id").asText().equals(id)) found=row;assertNotNull(found);assertEquals(state.equals("SUCCESS")?"PARTIAL":state,found.get("attention").asText());
        }
        assertTrue(summary().get("indexAttention").asLong()>0);var queue=json.valueToTree(dashboard.claims("INDEX","APPROVED",0,100,admin));assertTrue(containsId(queue.get("items"),id));
    }
    @Test void auditPagingReachesBeyondLegacyLimitWithStableSequenceBoundary() {
        var fixture=new HashSet<String>();for(int i=0;i<205;i++) {String id=Db.id();fixture.add(id);db.update("INSERT INTO audit_event(id,actor_id,object_id,action,before_state,after_state,reason,created_at) VALUES(?,?,?,'DASHBOARD_FIXTURE',NULL,NULL,?,?)",id,admin.id(),Db.id(),"完整审计原依据"+i,100);}
        var first=json.valueToTree(dashboard.audit(0,50,null,admin));long upper=first.get("snapshot").asLong(),total=first.get("total").asLong();imports.audit(admin.id(),Db.id(),"AFTER_SNAPSHOT",null,null,"新审计不移动旧分页边界");var ids=new HashSet<String>();long previous=Long.MAX_VALUE;
        for(int page=0;(long)page*50<total;page++) for(var row:json.valueToTree(dashboard.audit(page,50,upper,admin)).get("items")) {assertTrue(row.get("sequenceNo").asLong()<previous);previous=row.get("sequenceNo").asLong();assertTrue(ids.add(row.get("id").asText()));}
        assertEquals(total,ids.size());assertTrue(ids.containsAll(fixture));assertEquals(200,json.valueToTree(dashboard.audit(null,20,null,admin)).size());
    }
    void importFixture(String id,long created) {db.update("INSERT INTO import_task(id,request_key,request_hash,source_name,state,received,inserted,duplicates,revision,created_by,created_at) VALUES(?,?,?,'DashboardFixture','SUCCESS',0,0,0,0,?,?)",id,"dashboard-"+id,"a".repeat(64),admin.id(),created);}
    @Test void importPagingReachesBeyondLegacyLimitAndExcludesLaterRecords() {
        var expected=new HashSet<String>();for(int i=0;i<121;i++) {String id=Db.id();expected.add(id);importFixture(id,100);}
        var first=json.valueToTree(dashboard.imports(0,50,null,admin));long upper=first.get("snapshot").asLong(),total=first.get("total").asLong();String later=Db.id();importFixture(later,upper+1);var ids=new HashSet<String>();
        for(int page=0;(long)page*50<total;page++) for(var row:json.valueToTree(dashboard.imports(page,50,upper,admin)).get("items")) assertTrue(ids.add(row.get("id").asText()));
        assertEquals(total,ids.size());assertTrue(ids.containsAll(expected));assertFalse(ids.contains(later));assertEquals(100,json.valueToTree(dashboard.imports(null,20,null,admin)).size());
    }
    @Test void directoryLimitsFieldsAndFiltersNamesAndRoles() throws Exception {
        var person = user("RESEARCHER");
        var token = auth.login("admin","DemoPass2026!").get("token").toString();
        var path = "/api/admin/dashboard/users?q=" + person.username().toUpperCase(Locale.ROOT);
        var result = json.readTree(get(path+"&role=RESEARCHER",token).body());
        assertEquals(1,result.get("total").asInt());
        var row = result.get("items").get(0);
        assertEquals(person.username(),row.get("username").asText());
        assertEquals(6,row.size());
        for (String key : List.of("displayName","createdAt","role","orcidVerified","linked")) assertTrue(row.has(key));
        assertEquals(0,json.readTree(get(path+"&role=USER",token).body()).get("total").asInt());
        assertTrue(json.readTree(get(path+"&page=1",token).body()).get("items").isEmpty());
        assertEquals(0,json.valueToTree(dashboard.users("%","",0,20,admin)).get("total").asInt());
        var days=summary().get("registrations");
        assertEquals(7,days.size());
        assertTrue(days.get(6).asLong()>0);
    }
    @Test @org.springframework.transaction.annotation.Transactional
    void catalogBreakdownExcludesMergedAndDeletedWorksAndKeepsRetractedWorks() {
        var rows=db.rows("""
            SELECT id FROM work w WHERE simulated=TRUE AND lifecycle_state='ACTIVE'
              AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=w.id) ORDER BY id LIMIT 4
            """);
        var before=json.valueToTree(dashboard.statistics(admin));
        db.update("INSERT INTO work_redirect_current(source_id,target_id) VALUES(?,?)",rows.get(0).get("id"),rows.get(1).get("id"));
        db.update("UPDATE work SET lifecycle_state='DELETED' WHERE id=?",rows.get(2).get("id"));
        db.update("UPDATE work SET lifecycle_state='RETRACTED' WHERE id=?",rows.get(3).get("id"));
        var after=json.valueToTree(dashboard.statistics(admin));
        assertEquals(before.get("demoCatalogTotal").asLong()-2,after.get("demoCatalogTotal").asLong());
        assertEquals(before.get("realCatalogTotal"),after.get("realCatalogTotal"));
        assertEquals(before.get("deletedCatalogTotal").asLong()+1,after.get("deletedCatalogTotal").asLong());
        long total=0;
        for(var type:after.get("byType")) {
            var count=db.count("""
                SELECT COUNT(*) FROM work w WHERE type=? AND lifecycle_state<>'DELETED'
                AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=w.id)
                """,type.get("type").asText());
            assertEquals(count,type.get("count").asLong());
            total+=count;
        }
        assertEquals(total,after.get("catalogTotal").asLong());
    }

    @Test void publicHttpRejectsNonAdminAndMalformedPaginationAndPreservesLegacyArrays() throws Exception {
        String token=auth.login("admin","DemoPass2026!").get("token").toString();var ordinary=user("USER");String other=auth.login(ordinary.username(),"DashboardTest2026!").get("token").toString();
        for(String path:List.of("/api/admin/quality/conflicts","/api/admin/dashboard","/api/admin/dashboard/users","/api/admin/dashboard/claims","/api/admin/dashboard/index-attention","/api/admin/imports?page=0","/api/admin/audit?page=0")) {assertEquals(401,get(path,null).statusCode());assertEquals(403,get(path,other).statusCode());}
        for(String path:List.of("/api/admin/feedback?state=INVALID","/api/admin/dashboard/users?role=INVALID","/api/admin/dashboard/users?size=101","/api/admin/dashboard/claims?kind=INVALID","/api/admin/dashboard/claims?state=INVALID","/api/admin/dashboard/index-attention?page=-1","/api/admin/imports?page=0&size=101","/api/admin/audit?page=-1","/api/admin/audit?page=0&snapshot=-1")) assertEquals(400,get(path,token).statusCode());
        var queue=json.readTree(get("/api/admin/quality/conflicts",token).body());
        assertEquals(queue.get("openConflicts"),queue.get("total"));
        assertTrue(queue.get("conflicts").isArray());
        assertFalse(queue.has("unclassified"));
        assertTrue(json.readTree(get("/api/admin/imports",token).body()).isArray());assertTrue(json.readTree(get("/api/admin/audit",token).body()).isArray());
        assertTrue(json.readTree(get("/api/admin/imports?page=0",token).body()).get("items").isArray());assertTrue(json.readTree(get("/api/admin/audit?page=0",token).body()).get("items").isArray());
    }
}
