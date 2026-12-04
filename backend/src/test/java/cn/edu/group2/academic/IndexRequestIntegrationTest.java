package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.net.*;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:indexrequests;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false","app.crawl.precheck-enabled=true"})
class IndexRequestIntegrationTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired ClaimService claims;@Autowired IndexRequestService indexes;
    @Autowired CrawlStore crawl;@Autowired CrawlRunner runner;@Autowired ObjectMapper json;
    @MockitoBean CrossrefTransport transport;
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();
    final Queue<CrossrefTransport.Response> replies=new ConcurrentLinkedQueue<>();
    final List<URI> requests=new CopyOnWriteArrayList<>();
    AuthService.Actor admin;
    @BeforeEach void setup() {
        db.update("UPDATE crawl_task SET state='STOPPED',runnable=FALSE,stop_requested=TRUE,lease_token=NULL,lease_until=NULL WHERE state IN ('RUNNING','PENDING','RETRYING')");
        db.update("UPDATE crawl_source SET enabled=TRUE,min_interval_ms=1,next_request_at=0,lease_token=NULL,lease_until=NULL,schedule_enabled=FALSE WHERE id='crossref'");
        db.update("DELETE FROM crawl_http_cache");
        var row=db.one("SELECT * FROM app_user WHERE username='admin'");admin=new AuthService.Actor(row.get("id").toString(),"admin","Admin","ADMIN");
        replies.clear();requests.clear();reset(transport);
        when(transport.get(any(URI.class),anyMap())).thenAnswer(invocation->{
            URI uri=invocation.getArgument(0);assertEquals("https",uri.getScheme());assertEquals("api.crossref.org",uri.getHost());
            if(uri.getPath().equals("/robots.txt")) return response(200,"text/plain","User-agent: *\nAllow: /\n");
            requests.add(uri);var next=replies.poll();return next==null?response(404,"application/json","{}"):next;
        });
    }
    CrossrefTransport.Response response(int code,String type,String body) {return new CrossrefTransport.Response(code,Map.of("Content-Type",List.of(type)),body);}
    String doi() {return "10.5555/index-"+Db.id();}
    AuthService.Actor researcher() {
        String username="index-"+Db.id().substring(0,10),id=auth.createUser(username,"IndexTestPassword2026!",username,"RESEARCHER");
        return new AuthService.Actor(id,username,username,"RESEARCHER");
    }
    String token(AuthService.Actor actor) {return authToken(actor.username(),"IndexTestPassword2026!");}
    String authToken(String username,String password) {
        try {var r=request("POST","/api/auth/login",Map.of("username",username,"password",password),null);assertEquals(200,r.statusCode(),r.body());return json.readTree(r.body()).get("token").asText();}
        catch(Exception ex) {throw new RuntimeException(ex);}
    }
    HttpResponse<String> request(String method,String path,Object body,String token) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(java.time.Duration.ofSeconds(15)).header("Content-Type","application/json");
        if(token!=null) builder.header("Authorization","Bearer "+token);
        return http.send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    IndexRequestService.Scope scope(String kind,String doi,int budget) {return new IndexRequestService.Scope(kind,doi,"","Scope paper "+Db.id().substring(0,6),"Fixture Journal",2010,kind.equals("ISSUE")?"13":"",kind.equals("ISSUE")?"2":"","https://example.org/never-fetch/"+Db.id(),"",budget);}
    Map<String,Object> draft(AuthService.Actor user,IndexRequestService.Scope scope) {return indexes.create(new IndexRequestService.Details(scope,"私有补采证据，不能公开或传给源站"),user);}
    Map<String,Object> action(Map<String,Object> claim,String action,AuthService.Actor actor) {return claims.action(claim.get("id").toString(),new ClaimService.Action(((Number)claim.get("version")).intValue(),action,"管理员核对范围及证据",null),actor);}
    Map<String,Object> approve(AuthService.Actor user,IndexRequestService.Scope scope) {return action(action(action(draft(user,scope),"SUBMIT",user),"TAKE",admin),"APPROVE",admin);}
    Map<String,Object> item(String doi,String title,String type,String container,int year) {
        return new LinkedHashMap<>(Map.of("DOI",doi,"type",type,"title",List.of(title),"container-title",List.of(container),"published",Map.of("date-parts",List.of(List.of(year))),
            "indexed",Map.of("date-time","2025-01-01T00:00:00Z"),"author",List.of(Map.of("given","Source","family","Author"))));
    }
    void single(Map<String,Object> item) {replies.add(response(200,"application/json",json.writeValueAsString(Map.of("status","ok","message-type","work","message",item))));}
    void page(List<Map<String,Object>> items,String cursor,int total) {replies.add(response(200,"application/json",json.writeValueAsString(Map.of("status","ok","message-type","work-list","message",Map.of("items",items,"next-cursor",cursor,"total-results",total)))));}
    void runPage() {db.update("UPDATE crawl_source SET next_request_at=0 WHERE id='crossref'");assertTrue(runner.executeOne());}
    @Test void doiPrecheckDoesNotPublishAndApprovalStartsOneTaskThenReportsPublicCompletion() throws Exception {
        var user=researcher();String token=token(user),adminToken=authToken("admin","DemoPass2026!");String doi=doi();var scope=scope("PAPER",doi,10);
        var record=item(doi,scope.paperTitle(),"journal-article","Fixture Journal",2010);single(record);
        var create=request("POST","/api/index-applications",new IndexRequestService.Details(scope,"第一版私有材料"),token);assertEquals(200,create.statusCode(),create.body());
        String id=json.readTree(create.body()).get("id").asText();
        var submit=request("POST","/api/claims/"+id+"/actions",new ClaimService.Action(0,"SUBMIT","",null),token);assertEquals(200,submit.statusCode(),submit.body());
        assertEquals(0,db.count("SELECT COUNT(*) FROM work WHERE doi=?",doi));
        var checked=indexes.detail(id);assertEquals("FOUND",json.valueToTree(checked.get("precheck")).get("code").asText());
        var current=db.one("SELECT * FROM claim WHERE id=?",id);current=action(current,"TAKE",admin);action(current,"APPROVE",admin);
        var waiting=indexes.detail(id);assertEquals("WAITING",waiting.get("processingState"));assertEquals(1,db.count("SELECT COUNT(*) FROM index_task_link WHERE claim_id=?",id));
        assertEquals(409,request("POST","/api/index-applications",new IndexRequestService.Details(scope,"重复在执行范围"),token).statusCode());
        single(record);runPage();var done=indexes.detail(id);assertEquals("COMPLETED",done.get("processingState"));assertEquals(1L,done.get("resultCount"));
        assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=?",user.id()));
        var publicResult=request("GET","/api/works?dataset=real&q="+URLEncoder.encode(doi,java.nio.charset.StandardCharsets.UTF_8),null,null);
        assertEquals(200,publicResult.statusCode());assertTrue(publicResult.body().contains(doi));assertFalse(publicResult.body().contains("私有材料"));
        assertEquals(403,request("GET","/api/index-applications/"+id,null,token(researcher())).statusCode());
        assertEquals(403,request("POST","/api/index-applications/"+id+"/actions",new IndexRequestService.Control(1,"RETRY","owner cannot control",null,null),token).statusCode());
        assertEquals(200,request("GET","/api/index-applications/"+id+"/results?page=0&size=1",null,adminToken).statusCode());
    }
    @Test void issueBackfillUsesPublicationScopeAndRejectsWrongIssueYearAndVenue() {
        var user=researcher();var scope=scope("ISSUE","",10);var claim=approve(user,scope);String good=doi(),wrongIssue=doi(),wrongYear=doi(),wrongVenue=doi();
        var a=item(good,"Matching issue article","journal-article",scope.containerTitle(),2010);a.put("volume","13");a.put("issue","2");
        var b=new LinkedHashMap<>(a);b.put("DOI",wrongIssue);b.put("issue","3");
        var c=new LinkedHashMap<>(a);c.put("DOI",wrongYear);c.put("published",Map.of("date-parts",List.of(List.of(2009))));
        var d=new LinkedHashMap<>(a);d.put("DOI",wrongVenue);d.put("container-title",List.of("Unrelated Journal"));
        page(List.of(a,b,c,d),"",4);runPage();String id=claim.get("id").toString();
        assertEquals("COMPLETED",indexes.detail(id).get("processingState"));assertEquals(1L,indexes.detail(id).get("resultCount"));
        assertEquals(0,db.count("SELECT COUNT(*) FROM work WHERE doi IN (?,?,?)",wrongIssue,wrongYear,wrongVenue));
        String query=URLDecoder.decode(requests.getLast().getRawQuery(),java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(query.contains("from-pub-date:2010"));assertFalse(query.contains("index-date"));assertTrue(query.contains("query.container-title=Fixture Journal"));
        assertEquals(0,db.count("SELECT COUNT(*) FROM crawl_checkpoint WHERE task_id=(SELECT current_task_id FROM index_application WHERE claim_id=?)",id));
    }
    @Test void conferenceScopeIsNotJournalScopeAndNoDoiPaperCandidatesRequireSelection() {
        var user=researcher();var conference=scope("CONFERENCE","",10);var claim=approve(user,conference);
        String good=doi(),wrong=doi();page(List.of(item(good,"Conference source","proceedings-article",conference.containerTitle(),2010),item(wrong,"Wrong genre","journal-article",conference.containerTitle(),2010)),"",2);runPage();
        assertEquals("COMPLETED",indexes.detail(claim.get("id").toString()).get("processingState"));assertEquals(0,db.count("SELECT COUNT(*) FROM work WHERE doi=?",wrong));
        var single=scope("PAPER","",10);var requested=approve(user,single);String one=doi(),two=doi();
        page(List.of(item(one,single.paperTitle(),"journal-article",single.containerTitle(),2010),item(two,single.paperTitle(),"journal-article",single.containerTitle(),2010)),"",2);runPage();
        String id=requested.get("id").toString();var details=indexes.detail(id);assertEquals("NEEDS_SELECTION",details.get("processingState"));
        String work=db.one("SELECT id FROM work WHERE doi=?",two).get("id").toString();
        indexes.control(id,new IndexRequestService.Control(((Number)details.get("processingVersion")).intValue(),"SELECT_RESULT","已核对公开作者和来源，确认目标为第二条",work,null),admin);
        assertEquals("COMPLETED",indexes.detail(id).get("processingState"));assertEquals(work,indexes.detail(id).get("selectedWorkId"));
    }
    @Test void boundedJournalIsPartialAndContinuationResumesCursorWithoutDoubleCounting() {
        var user=researcher();var scope=scope("JOURNAL","",1);var claim=approve(user,scope);String id=claim.get("id").toString();
        String one=doi(),two=doi();page(List.of(item(one,"First","journal-article",scope.containerTitle(),2010)),"cursor-after-one",2);runPage();
        var partial=indexes.detail(id);assertEquals("PARTIAL",partial.get("processingState"));
        indexes.control(id,new IndexRequestService.Control(((Number)partial.get("processingVersion")).intValue(),"RETRY","继续同一范围已提交断点",null,2),admin);
        page(List.of(item(two,"Second","journal-article",scope.containerTitle(),2010)),"",2);runPage();
        assertTrue(URLDecoder.decode(requests.getLast().getRawQuery(),java.nio.charset.StandardCharsets.UTF_8).contains("cursor=cursor-after-one"));
        var done=indexes.detail(id);assertEquals("COMPLETED",done.get("processingState"));assertEquals(2L,done.get("resultCount"));
        assertEquals(2,db.count("SELECT COUNT(*) FROM work WHERE doi IN (?,?)",one,two));assertEquals(2,db.count("SELECT COUNT(*) FROM index_task_link WHERE claim_id=?",id));
    }
    @Test void noDataNetworkFailureAndHumanNoDataHaveDifferentEvidence() {
        var user=researcher();String absent=doi();var claim=approve(user,scope("PAPER",absent,10));runPage();
        assertEquals("NO_DATA",indexes.detail(claim.get("id").toString()).get("processingState"));
        var unavailable=approve(user,scope("PAPER",doi(),10));replies.add(response(403,"application/json","{}"));runPage();
        assertEquals("FAILED",indexes.detail(unavailable.get("id").toString()).get("processingState"));
        var human=action(action(draft(user,scope("PAPER",doi(),10)),"SUBMIT",user),"TAKE",admin);action(human,"NO_DATA",admin);
        assertEquals("NO_DATA",indexes.detail(human.get("id").toString()).get("processingState"));assertEquals(0,db.count("SELECT COUNT(*) FROM index_task_link WHERE claim_id=?",human.get("id")));
    }
    @Test void stoppingRetryingAndResultPagesEnforceProcessingVersionsAndPermissions() throws Exception {
        var user=researcher();var claim=approve(user,scope("JOURNAL","",10));String id=claim.get("id").toString();
        int version=((Number)indexes.detail(id).get("processingVersion")).intValue();
        indexes.control(id,new IndexRequestService.Control(version,"STOP","停止本次范围",null,null),admin);
        assertEquals("STOPPED",indexes.detail(id).get("processingState"));
        assertEquals(409,assertThrows(ApiException.class,()->indexes.control(id,new IndexRequestService.Control(version,"RETRY","旧处理版本",null,null),admin)).status);
        indexes.control(id,new IndexRequestService.Control(version+1,"RETRY","来源条件已核对，重新执行",null,null),admin);
        assertEquals("WAITING",indexes.detail(id).get("processingState"));assertEquals(2,db.count("SELECT COUNT(*) FROM index_task_link WHERE claim_id=?",id));
        assertEquals(403,request("GET","/api/index-applications/"+id+"/results",null,token(researcher())).statusCode());
        assertEquals(400,request("GET","/api/index-applications/"+id+"/results?page=-1",null,token(user)).statusCode());
    }
    @Test void approvalAndTaskLinkRollbackTogetherAndConcurrentApprovalCreatesOnlyOneTask() throws Exception {
        var user=researcher();var taken=action(action(draft(user,scope("PAPER",doi(),10)),"SUBMIT",user),"TAKE",admin);String id=taken.get("id").toString();
        long before=db.count("SELECT COUNT(*) FROM crawl_task");
        db.update("ALTER TABLE index_task_link ADD CONSTRAINT index_link_rollback_fixture CHECK(claim_id<>'"+id+"')");
        try {assertThrows(DataIntegrityViolationException.class,()->action(taken,"APPROVE",admin));assertEquals(before,db.count("SELECT COUNT(*) FROM crawl_task"));assertEquals("UNDER_REVIEW",db.one("SELECT state FROM claim WHERE id=?",id).get("state"));}
        finally {db.update("ALTER TABLE index_task_link DROP CONSTRAINT index_link_rollback_fixture");}
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(()->{barrier.await();try {action(taken,"APPROVE",admin);return true;}catch(ApiException ex){assertEquals(409,ex.status);return false;}});
            var b=pool.submit(()->{barrier.await();try {action(taken,"APPROVE",admin);return true;}catch(ApiException ex){assertEquals(409,ex.status);return false;}});
            assertNotEquals(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
        }
        assertEquals(before+1,db.count("SELECT COUNT(*) FROM crawl_task"));assertEquals(1,db.count("SELECT COUNT(*) FROM index_task_link WHERE claim_id=?",id));
    }
    @Test void robotsAndRetryAfterAreRespectedByReadOnlyPrechecks() {
        var user=researcher();var draft=draft(user,scope("PAPER",doi(),10));String id=draft.get("id").toString();
        when(transport.get(any(URI.class),anyMap())).thenAnswer(invocation->{URI uri=invocation.getArgument(0);assertEquals("/robots.txt",uri.getPath());return response(200,"text/plain","User-agent: *\nDisallow: /works");});
        var denied=json.valueToTree(indexes.precheck(id,0,user,true));assertEquals("UNAVAILABLE",denied.get("code").asText());assertEquals("ROBOTS_DENIED",denied.get("reason").asText());
        assertEquals(0,db.count("SELECT COUNT(*) FROM crawl_page WHERE task_id IN (SELECT task_id FROM index_task_link WHERE claim_id=?)",id));
        db.update("DELETE FROM crawl_http_cache");db.update("UPDATE crawl_source SET next_request_at=0 WHERE id='crossref'");
        when(transport.get(any(URI.class),anyMap())).thenAnswer(invocation->{URI uri=invocation.getArgument(0);return uri.getPath().equals("/robots.txt")?response(200,"text/plain",""):new CrossrefTransport.Response(429,Map.of("Retry-After",List.of("120"),"Content-Type",List.of("application/json")),"{}");});
        long before=Db.now();var rate=json.valueToTree(indexes.precheck(id,0,user,true));
        assertEquals("UNAVAILABLE",rate.get("code").asText());assertEquals("RATE_LIMITED",rate.get("reason").asText());
        assertTrue(db.count("SELECT next_request_at FROM crawl_source WHERE id='crossref'")>=before+120_000);
        assertNull(db.one("SELECT lease_token FROM crawl_source WHERE id='crossref'").get("leaseToken"));
    }
    @Test void aPrecheckDoesNotHoldTheClaimLockAndCannotOverwriteEditedScope() throws Exception {
        var user=researcher();String token=token(user);var scope=scope("PAPER",doi(),10);String id=draft(user,scope).get("id").toString();
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        when(transport.get(any(URI.class),anyMap())).thenAnswer(invocation->{
            URI uri=invocation.getArgument(0);if(uri.getPath().equals("/robots.txt")) return response(200,"text/plain","");
            entered.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));return response(200,"application/json",json.writeValueAsString(Map.of("status","ok","message-type","work","message",item(scope.doi(),scope.paperTitle(),"journal-article",scope.containerTitle(),2010))));
        });
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var submitting=pool.submit(()->request("POST","/api/claims/"+id+"/actions",new ClaimService.Action(0,"SUBMIT","",null),token));assertTrue(entered.await(3,TimeUnit.SECONDS));
            var edited=new IndexRequestService.Scope(scope.kind(),scope.doi(),scope.issn(),"新标题不应被旧预检查覆盖",scope.containerTitle(),scope.year(),"","",scope.sourceUrl(),scope.publisher(),scope.maxRecords());
            var response=request("POST","/api/index-applications/"+id,new IndexRequestService.Edit(0,new IndexRequestService.Details(edited,"修改后的材料")),token);assertEquals(200,response.statusCode(),response.body());
            release.countDown();assertEquals(409,submitting.get(10,TimeUnit.SECONDS).statusCode());
        } finally {release.countDown();}
        assertEquals("DRAFT",db.one("SELECT state FROM claim WHERE id=?",id).get("state"));assertEquals("{}",db.one("SELECT probe_json FROM index_application WHERE claim_id=?",id).get("probeJson"));
    }
    @Test void inputValidationLocalDuplicateAndReadPermissionsAreEnforced() throws Exception {
        var user=researcher();String token=token(user);var original=scope("ISSUE","",10);
        @SuppressWarnings("unchecked") var raw=(Map<String,Object>)json.convertValue(original,Map.class);
        for(var invalid:List.<Map<String,Object>>of(Map.of("kind","unknown"),Map.of("doi","not-doi"),Map.of("issn","1234-5678"),Map.of("sourceUrl","file:///etc/passwd"),Map.of("sourceUrl","https://user:pass@example.org"),Map.of("year",999),Map.of("volume",""),Map.of("issue",""),Map.of("maxRecords",10001))) {
            var changed=new LinkedHashMap<>(raw);changed.putAll(invalid);
            var result=request("POST","/api/index-applications",Map.of("scope",changed,"evidence","核验材料"),token);assertEquals(400,result.statusCode(),result.body());
        }
        assertEquals(401,request("POST","/api/index-applications",new IndexRequestService.Details(original,"材料"),null).statusCode());
        String reader=auth.createUser("index-reader-"+Db.id().substring(0,8),"IndexTestPassword2026!","Reader","USER");
        String readerToken=authToken(db.one("SELECT username FROM app_user WHERE id=?",reader).get("username").toString(),"IndexTestPassword2026!");
        assertEquals(403,request("POST","/api/index-applications",new IndexRequestService.Details(original,"材料"),readerToken).statusCode());
        String doi=doi();var paper=scope("PAPER",doi,10);var claim=approve(user,paper);single(item(doi,"Existing","journal-article","Fixture Journal",2010));runPage();
        assertEquals(409,request("POST","/api/index-applications",new IndexRequestService.Details(paper,"同一论文"),token).statusCode());
        assertEquals(403,request("GET","/api/claims/"+claim.get("id"),null,readerToken).statusCode());
    }
    @Test void longDoiFitsSourceKeysAndCanBeFoundInThePublicCatalog() throws Exception {
        var user=researcher();String doi="10.5555/"+Db.id()+"x".repeat(210);var claim=approve(user,scope("PAPER",doi,10));
        single(item(doi,"Long DOI publication","journal-article","Fixture Journal",2010));runPage();
        assertEquals("COMPLETED",indexes.detail(claim.get("id").toString()).get("processingState"));
        assertEquals(1,db.count("SELECT COUNT(*) FROM source_head WHERE source_key=?",doi));
        var result=request("GET","/api/works?dataset=real&q="+URLEncoder.encode(doi,java.nio.charset.StandardCharsets.UTF_8),null,null);assertEquals(200,result.statusCode(),result.body());assertTrue(result.body().contains(doi));
    }
    @Test void metadataErrorsArePartialAndLinkedTasksCannotBypassRequestControls() {
        var user=researcher();var scope=scope("JOURNAL","",10);var claim=approve(user,scope);String id=claim.get("id").toString();
        String taskId=indexes.detail(id).get("currentTaskId").toString();
        assertEquals(400,assertThrows(ApiException.class,()->crawl.action(taskId,new CrawlStore.Action(1,"STOP"),admin)).status);
        var bad=item(doi(),"","journal-article",scope.containerTitle(),2010);
        page(List.of(bad,item(doi(),"Usable","journal-article",scope.containerTitle(),2010)),"",2);runPage();
        assertEquals("PARTIAL",indexes.detail(id).get("processingState"));assertEquals(1L,indexes.detail(id).get("invalidCount"));
    }
    @Test void slowPrecheckIsUnavailableAndReleasesTheSourceInsteadOfRejectingIdentity() throws Exception {
        var user=researcher();String id=draft(user,scope("PAPER",doi(),10)).get("id").toString();
        when(transport.get(any(URI.class),anyMap())).thenAnswer(invocation->{URI uri=invocation.getArgument(0);if(uri.getPath().equals("/robots.txt")) return response(200,"text/plain","");new CountDownLatch(1).await();return response(500,"application/json","{}");});
        long start=System.nanoTime();var result=json.valueToTree(indexes.precheck(id,0,user,true));
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<12_000);assertEquals("UNAVAILABLE",result.get("code").asText());assertEquals("TIMEOUT",result.get("reason").asText());
        assertEquals("DRAFT",db.one("SELECT state FROM claim WHERE id=?",id).get("state"));
        long deadline=Db.now()+2000;
        while(db.one("SELECT lease_token FROM crawl_source WHERE id='crossref'").get("leaseToken")!=null&&Db.now()<deadline) Thread.sleep(20);
        assertNull(db.one("SELECT lease_token FROM crawl_source WHERE id='crossref'").get("leaseToken"));
    }
}
