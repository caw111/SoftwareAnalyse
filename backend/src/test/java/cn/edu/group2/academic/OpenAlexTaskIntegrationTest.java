package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:openalex-tasks;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}","spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false","app.crawl.precheck-enabled=false",
    "app.crawl.openalex-api-key=fixture-openalex-token"})
class OpenAlexTaskIntegrationTest {
    @Autowired Db db;@Autowired CrawlStore store;@Autowired CrawlRunner runner;@Autowired OpenAlexClient client;
    @Autowired ImportService imports;@Autowired ObjectMapper json;@Autowired AuthService auth;@Autowired CatalogService catalog;
    @MockitoBean OpenAlexTransport transport;
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();
    final Queue<OpenAlexTransport.Response> replies=new ArrayDeque<>();
    final List<URI> requests=new ArrayList<>();final List<String> tasks=new ArrayList<>();
    AuthService.Actor admin;Map<String,Object> originalSource;String scope;int serial;String robots;
    @BeforeEach void setup() {
        scope="oa"+UUID.randomUUID().toString().replace("-","");serial=0;tasks.clear();replies.clear();requests.clear();robots="User-agent: *\nAllow: /\n";
        originalSource=db.one("SELECT * FROM crawl_source WHERE id='openalex'");
        db.update("UPDATE crawl_source SET enabled=TRUE,min_interval_ms=1,next_request_at=0,lease_token=NULL,lease_until=NULL WHERE id='openalex'");
        db.update("DELETE FROM crawl_http_cache WHERE request_url=?","https://api.openalex.org/robots.txt");
        String username="oa-"+scope.substring(2,18);String id=auth.createUser(username,"OpenAlexFixture2026!","合成OpenAlex管理员","ADMIN");
        admin=new AuthService.Actor(id,username,"合成OpenAlex管理员","ADMIN");reset(transport);
        when(transport.get(any(URI.class),anyMap())).thenAnswer(call->{
            URI uri=call.getArgument(0);Map<String,String> headers=call.getArgument(1);assertTrue(OpenAlexHttpTransport.allows(uri));
            if(uri.getPath().equals("/robots.txt")) {assertFalse(headers.containsKey("Authorization"));return OpenAlexClientTest.response(200,"text/plain",robots);}
            assertEquals("Bearer "+OpenAlexClientTest.TOKEN,headers.get("Authorization"));assertFalse(uri.toString().contains(OpenAlexClientTest.TOKEN));requests.add(uri);
            var response=replies.poll();assertNotNull(response,"Unexpected OpenAlex business request");return response;
        });
    }
    @AfterEach void cleanup() {
        for(String id:tasks) {var row=store.detail(id);if(!Set.of("SUCCESS","STOPPED").contains(row.get("state"))) store.action(id,new CrawlStore.Action(((Number)row.get("version")).intValue(),"STOP"),admin);}
        db.update("UPDATE crawl_source SET enabled=?,min_interval_ms=?,next_request_at=?,lease_token=?,lease_until=? WHERE id='openalex'",
            originalSource.get("enabled"),originalSource.get("minIntervalMs"),originalSource.get("nextRequestAt"),originalSource.get("leaseToken"),originalSource.get("leaseUntil"));
        db.update("DELETE FROM crawl_http_cache WHERE request_url=?","https://api.openalex.org/robots.txt");http.close();
    }
    Map<String,Object> paper(String label) {
        String number=Long.toUnsignedString(UUID.randomUUID().getMostSignificantBits())+String.format("%06d",++serial);
        return OpenAlexClientTest.item(number,"10.5555/"+scope+"-"+serial,scope+" "+label);
    }
    CrawlStore.Create input(int records) {return new CrawlStore.Create("openalex","",scope,"",null,null,2,2,null,"BOUNDED",records,2020,2025,null);}
    @SuppressWarnings("unchecked") Map<String,Object> create(int records) {var task=(Map<String,Object>)store.create(input(records),admin);tasks.add(task.get("id").toString());return task;}
    @SuppressWarnings("unchecked") Map<String,Object> start(int records) {var task=create(records);return (Map<String,Object>)store.action(task.get("id").toString(),new CrawlStore.Action(((Number)task.get("version")).intValue(),"START"),admin);}
    Map<String,Object> state(Map<String,Object> task) {return store.detail(task.get("id").toString());}
    void run(Map<String,Object> task) {
        db.update("UPDATE crawl_task SET created_at=0 WHERE id=?",task.get("id"));db.update("UPDATE crawl_source SET next_request_at=0 WHERE id='openalex'");
        assertTrue(runner.executeOne());assertNotEquals("RUNNING",state(task).get("state"));
    }
    String body(int page,long total,List<?> items) {return json.writeValueAsString(Map.of("meta",Map.of("page",page,"per_page",2,"count",total),"results",items));}
    void page(int page,long total,List<?> items) {replies.add(OpenAlexClientTest.response(200,"application/json",body(page,total,items)));}
    HttpResponse<String> request(String method,String path,Object input,String token) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/"+path)).timeout(Duration.ofSeconds(20));if(token!=null) builder.header("Authorization","Bearer "+token);
        if(input==null) builder.method(method,HttpRequest.BodyPublishers.noBody());else builder.header("Content-Type","application/json").method(method,HttpRequest.BodyPublishers.ofString(json.writeValueAsString(input)));
        return http.send(builder.build(),HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
    Map<String,Object> source(String id) { return db.one("SELECT * FROM crawl_source WHERE id=?",id); }
    int configVersion(String id) { return (int)CrawlStore.num(source(id),"configVersion"); }

    @SuppressWarnings("unchecked") Map<String,Object> backfill(String parent) {
        var input=new CrawlStore.Create("openalex","",scope,"","2025-03-01","2025-03-31",2,1,parent,"BACKFILL",2,null,null);
        var task=(Map<String,Object>)store.create(input,admin);
        String id=task.get("id").toString();tasks.add(id);
        return (Map<String,Object>)store.action(id,new CrawlStore.Action((int)CrawlStore.num(task,"version"),"START"),admin);
    }
    void cursorPage(String cursor,int total,List<?> items) {
        var meta=new LinkedHashMap<String,Object>();meta.put("per_page",2);meta.put("count",total);meta.put("next_cursor",cursor);
        replies.add(OpenAlexClientTest.response(200,"application/json",json.writeValueAsString(Map.of("meta",meta,"results",items))));
    }
    @Test void fieldBackfillUsesListPricingAndStoresOnlyInScopePapersAcrossNativeTasks() throws Exception {
        var params=new LinkedHashMap<String,Object>(Map.of("sourceId","openalex","mode","BACKFILL","openAlexFieldId",17,
            "fromDate","2025-03-01","untilDate","2025-03-31","pageSize",2,"maxPages",1));
        String token=auth.login(admin.username(),"OpenAlexFixture2026!").get("token").toString();
        var one=paper("CS journal");one.put("primary_topic",Map.of("field",Map.of("id","https://openalex.org/fields/17")));
        var two=paper("CS conference");two.put("primary_topic",one.get("primary_topic"));two.put("type","conference-paper");
        var outside=paper("Other field");outside.put("primary_topic",Map.of("field",Map.of("id","https://openalex.org/fields/27")));
        int page=0;
        for(var items:List.of(List.of(one,two),List.of(outside))) {
            var response=request("POST","api/admin/crawl/tasks",params,token);
            assertEquals(200,response.statusCode(),response.body());
            var created=json.readTree(response.body());String id=created.path("id").asText();tasks.add(id);
            assertEquals(17,created.path("openAlexFieldId").asInt());
            var task=store.detail(id);
            store.action(id,new CrawlStore.Action((int)CrawlStore.num(task,"version"),"START"),admin);
            cursorPage(++page==1?"opaque/+==":null,3,items);run(task);
            String query=requests.getLast().getQuery();
            assertFalse(query.contains("search="));assertTrue(query.contains("primary_topic.field.id:17"));
            assertTrue(query.contains("type:article|conference-paper"));assertTrue(query.contains("primary_topic"));
            if(page==1) {
                assertEquals("LIMIT_REACHED",state(task).get("errorCode"));
                assertEquals(2,CrawlStore.num(state(task),"inserted"));
                params.put("parentTaskId",id);
                var wrong=new LinkedHashMap<>(params);wrong.remove("openAlexFieldId");wrong.put("query","computer science");
                assertEquals(400,request("POST","api/admin/crawl/tasks",wrong,token).statusCode());
            } else {
                assertTrue(query.contains("cursor=opaque/+=="));assertEquals("SUCCESS",state(task).get("state"));
                assertEquals(1,CrawlStore.num(state(task),"excluded"));
            }
        }
    }
    @Test void backfillPreservesPublicationWindowAndResumesOpaqueCursorBeyondTheNumberedPageLimit() {
        var first=backfill(null);String cursor="opaque/+==";
        cursorPage(cursor,10001,List.of(paper("first"),paper("second")));run(first);
        assertEquals("FAILED",state(first).get("state"));assertEquals("LIMIT_REACHED",state(first).get("errorCode"));
        // Simulate 9,998 rows in earlier segments, avoiding a 10,000-record fixture import.
        db.update("UPDATE crawl_task SET backfill_offset=9998 WHERE id=?",first.get("id"));
        var second=backfill(first.get("id").toString());
        assertEquals(cursor,second.get("nextCursor"));assertEquals(0,CrawlStore.num(second,"received"));
        cursorPage(null,10001,List.of(paper("last")));run(second);
        assertEquals("SUCCESS",state(second).get("state"));assertEquals("SOURCE_EXHAUSTED",state(second).get("completionReason"));
        String query=requests.getLast().getQuery();assertTrue(query.contains("&cursor="+cursor));assertFalse(query.contains("&page="));
        assertTrue(query.contains("type:article|conference-paper,from_publication_date:2025-03-01,to_publication_date:2025-03-31"));
    }
    @Test void priorityAndRemainingSubfieldsUseSeparateCursorsAndRejectOutOfPartitionRecords() throws Exception {
        String token=auth.login(admin.username(),"OpenAlexFixture2026!").get("token").toString();
        var params=new LinkedHashMap<String,Object>(Map.of("sourceId","openalex","mode","BACKFILL","openAlexFieldId",17,
            "fromDate","2025-03-01","untilDate","2025-03-31","pageSize",2,"maxPages",1));
        String priorityParent=null;
        for(String partition:List.of("AI_SOFTWARE","OTHER_CS")) {
            params.put("openAlexPartition",partition);
            if(priorityParent!=null) {
                params.put("parentTaskId",priorityParent);
                assertEquals(400,request("POST","api/admin/crawl/tasks",params,token).statusCode());
                params.remove("parentTaskId");
            }
            var response=request("POST","api/admin/crawl/tasks",params,token);
            assertEquals(200,response.statusCode(),response.body());
            var saved=json.readTree(response.body());assertEquals(partition,saved.path("openAlexPartition").asText());
            String id=saved.path("id").asText();tasks.add(id);
            var task=store.detail(id);
            store.action(id,new CrawlStore.Action((int)CrawlStore.num(task,"version"),"START"),admin);
            var authorPaper=paper("software");var networks=paper("networks");var field=Map.of("id","https://openalex.org/fields/17");
            authorPaper.put("primary_topic",Map.of("field",field,"subfield",Map.of("id","https://openalex.org/subfields/1712")));
            networks.put("primary_topic",Map.of("field",field,"subfield",Map.of("id","https://openalex.org/subfields/1705")));
            cursorPage("next-partition",4,List.of(authorPaper,networks));run(task);
            assertEquals(1,CrawlStore.num(state(task),"inserted"));assertEquals(1,CrawlStore.num(state(task),"excluded"));
            boolean priority=partition.equals("AI_SOFTWARE");
            assertEquals(1L,db.count("SELECT COUNT(*) FROM work WHERE doi=?",(priority?authorPaper:networks).get("doi")));
            String ids=priority?"1702|1712":"1703|1704|1705|1706|1707|1708|1709|1710|1711";
            assertTrue(requests.getLast().getQuery().contains("primary_topic.subfield.id:"+ids+","));
            if(priority) priorityParent=id;
        }
    }
    @Test void backfillRestartsExpiredCursorOnlyWhenAnotherTaskIsCreated() {
        var first=backfill(null);cursorPage("outdated",4,List.of(paper("one"),paper("two")));run(first);
        var second=backfill(first.get("id").toString());
        replies.add(OpenAlexClientTest.response(400,"application/json","{\"error\":\"Invalid cursor\"}"));run(second);
        assertEquals("FAILED",state(second).get("state"));assertEquals("CURSOR_EXPIRED",state(second).get("errorCode"));
        var third=backfill(second.get("id").toString());assertEquals("*",third.get("nextCursor"));
        cursorPage(null,4,List.of());run(third);assertEquals("BACKFILL_COUNT_MISMATCH",state(third).get("errorCode"));
    }
    @Test void backfillRejectsATimedOutPageEvenWhenItsCountAgrees() {
        var task=backfill(null);
        replies.add(OpenAlexClientTest.response(200,"application/json",
            "{\"meta\":{\"per_page\":2,\"count\":0,\"next_cursor\":null,\"timed_out\":true},\"results\":[]}"));
        run(task);
        assertEquals("SOURCE_QUERY_TIMED_OUT",state(task).get("errorCode"));
        assertEquals(0,CrawlStore.num(state(task),"committedPages"));
        assertEquals("*",state(task).get("nextCursor"));
    }
    @Test void backfillValidatesDatesAndQuarantinesRowsBeyondTheRequestedDay() {
        for(String last:List.of("2025-02-28","2025-04-01","2999-03-31")) {
            var input=new CrawlStore.Create("openalex","",scope,"","2025-03-01",last,2,1,null,"BACKFILL",2,null,null);
            assertThrows(ApiException.class,()->store.create(input,admin));
        }
        var task=backfill(null);var outside=paper("next month");
        outside.put("publication_date","2025-04-01");
        cursorPage(null,2,List.of(paper("in scope"),outside));run(task);
        assertEquals("SOURCE_EXHAUSTED",state(task).get("completionReason"));
        assertEquals(1,CrawlStore.num(state(task),"inserted"));assertEquals(1,CrawlStore.num(state(task),"invalidExcluded"));
    }
    @Test @Transactional void independentDuePlansFetchTheNewestOpenAlexPapersWhileDraftsWait() {
        create(2); // An unstarted manual task must not block this source's schedule.
        store.settings("crossref",new CrawlStore.Settings(configVersion("crossref"),true,1000,true,1440,"0098-5589",2,1,1),admin);
        store.settings("openalex",new CrawlStore.Settings(configVersion("openalex"),true,1000,true,60,"",2,1,1," "+scope+" "),admin);
        db.update("UPDATE crawl_source SET next_schedule_at=0 WHERE id IN ('crossref','openalex')");
        store.scheduleDue();
        var crossref=db.one("SELECT * FROM crawl_task WHERE created_by=? AND source_id='crossref' AND runnable=TRUE",admin.id());
        assertEquals("INCREMENTAL",crossref.get("mode"));assertEquals("0098-5589",crossref.get("issn"));
        var first=db.one("SELECT * FROM crawl_task WHERE created_by=? AND source_id='openalex' AND runnable=TRUE",admin.id());
        assertEquals("BOUNDED",first.get("mode"));assertEquals(scope,first.get("queryText"));assertEquals(2L,CrawlStore.num(first,"maxRecords"));
        db.update("UPDATE crawl_source SET next_schedule_at=0 WHERE id='openalex'");store.scheduleDue();
        assertEquals(1L,db.count("SELECT COUNT(*) FROM crawl_task WHERE created_by=? AND source_id='openalex' AND runnable=TRUE",admin.id()));
        var latest=paper("scheduled");page(1,1,List.of(latest));run(first);
        assertEquals("SUCCESS",state(first).get("state"));assertEquals(1L,CrawlStore.num(state(first),"inserted"));
        assertTrue(requests.getFirst().getQuery().contains("sort=publication_date:desc,display_name:asc"));

        db.update("UPDATE crawl_source SET next_schedule_at=0 WHERE id='openalex'");store.scheduleDue();
        var second=db.one("SELECT * FROM crawl_task WHERE source_id='openalex' AND created_by=? AND runnable=TRUE AND state='PENDING'",admin.id());
        page(1,1,List.of(latest));run(second);
        assertEquals(1L,CrawlStore.num(state(second),"unchanged"));assertEquals(0,db.count("SELECT COUNT(*) FROM crawl_checkpoint WHERE source_id='openalex'"));
    }
    @Test @Transactional void dueDailyUpdateRunsBetweenBackfillPages() {
        var older=backfill(null);
        store.settings("openalex",new CrawlStore.Settings(configVersion("openalex"),true,1000,true,1440,"",2,1,1,scope),admin);
        db.update("UPDATE crawl_source SET next_schedule_at=0,next_request_at=0 WHERE id='openalex'");
        store.scheduleDue();
        var daily=db.one("SELECT * FROM crawl_task WHERE created_by=? AND source_id='openalex' AND mode='BOUNDED' AND runnable=TRUE",admin.id());
        var lease=store.claimNext();assertNotNull(lease);assertEquals(daily.get("id"),lease.id());
        assertEquals("PENDING",state(older).get("state"));
    }

    @Test @Transactional void legacySourceUpdatesPreserveOpenAlexScheduleAndExplicitDisableStopsIt() {
        var enable=new CrawlStore.Settings(configVersion("openalex"),true,1000,true,120,"",2,3,1,scope);
        assertThrows(ApiException.class,()->new CrawlStore(db,imports,json,"").settings("openalex",enable,admin));
        store.settings("openalex",enable,admin);
        var original=source("openalex");
        store.settings("openalex",new CrawlStore.Settings(configVersion("openalex"),true,2400,false,1440,"",50,20,1),admin);
        var edited=source("openalex");
        assertEquals(2400L,CrawlStore.num(edited,"minIntervalMs"));
        for(String key:List.of("scheduleEnabled","scheduleQuery","scheduleEveryMinutes","schedulePageSize","scheduleMaxPages","nextScheduleAt","scheduleUserId"))
            assertEquals(original.get(key),edited.get(key),key);
        store.settings("openalex",new CrawlStore.Settings(configVersion("openalex"),false,2400,false,1440,"",50,20,1),admin);
        assertFalse(CrawlStore.flag(source("openalex"),"scheduleEnabled"));
    }
    @Test void httpRequiresAdminAndPendingTasksDoNotExposeKey() throws Exception {
        String user="oa-user-"+scope.substring(2,18);auth.createUser(user,"OpenAlexFixture2026!","合成普通用户","USER");
        String userToken=auth.login(user,"OpenAlexFixture2026!").get("token").toString();String adminToken=auth.login(admin.username(),"OpenAlexFixture2026!").get("token").toString();
        assertEquals(401,request("GET","api/admin/crawl/sources",null,null).statusCode());assertEquals(403,request("POST","api/admin/crawl/tasks",input(4),userToken).statusCode());
        assertEquals(400,request("POST","api/admin/crawl/tasks",input(3),adminToken).statusCode());assertTrue(requests.isEmpty());
        var sourceResponse=request("GET","api/admin/crawl/sources",null,adminToken);assertEquals(200,sourceResponse.statusCode());assertFalse(sourceResponse.body().contains(OpenAlexClientTest.TOKEN));
        var created=request("POST","api/admin/crawl/tasks",input(4),adminToken);assertEquals(200,created.statusCode());var pending=json.readTree(created.body());String id=pending.path("id").asText();tasks.add(id);
        assertEquals("PENDING",pending.path("state").asText());assertFalse(pending.path("runnable").asBoolean());assertTrue(requests.isEmpty());
        assertEquals(200,request("POST","api/admin/crawl/tasks/"+id+"/actions",Map.of("version",pending.path("version").asInt(),"action","START"),adminToken).statusCode());
        page(1,2,List.of(paper("HTTP one"),paper("HTTP two")));run(store.detail(id));
        var raw=request("GET","api/admin/crawl/tasks/"+id+"/pages/1",null,adminToken);assertEquals(200,raw.statusCode());assertTrue(raw.body().contains("A101"));assertFalse(raw.body().contains(OpenAlexClientTest.TOKEN));
        assertEquals(403,request("GET","api/admin/crawl/tasks/"+id+"/pages/1",null,userToken).statusCode());
    }
    @SuppressWarnings("unchecked")
    @Test void twoPagesPreserveRawOffsetsQuarantineAndPublishWithoutBindingPeople() {
        var one=paper("one");var excluded=paper("excluded");excluded.put("type","dataset");var three=paper("three");var four=paper("four");
        var byline=new ArrayList<Map<String,Object>>((List<Map<String,Object>>)one.get("authorships"));var author=new LinkedHashMap<>(byline.getFirst());author.put("raw_orcid","https://orcid.org/0000-0002-1825-0097");byline.set(0,author);one.put("authorships",byline);
        var task=start(4);page(1,4,List.of(one,excluded));run(task);assertEquals("PENDING",state(task).get("state"));assertEquals(2L,CrawlStore.num(state(task),"received"));assertEquals("2",state(task).get("nextCursor"));
        page(2,4,List.of(three,four));run(task);var done=state(task);assertEquals("SUCCESS",done.get("state"));assertEquals("SOURCE_EXHAUSTED",done.get("completionReason"));assertEquals(4L,CrawlStore.num(done,"received"));assertEquals(3L,CrawlStore.num(done,"inserted"));assertEquals(1L,CrawlStore.num(done,"excluded"));
        assertTrue(requests.get(0).getRawQuery().endsWith("page=1&per_page=2"));assertTrue(requests.get(1).getRawQuery().endsWith("page=2&per_page=2"));assertNull(store.document(task.get("id").toString()));
        assertEquals(0L,db.count("SELECT COUNT(*) FROM crawl_checkpoint WHERE source_id='openalex'"));
        assertEquals(0L,db.count("SELECT COUNT(*) FROM contributor c JOIN work w ON w.id=c.work_id WHERE w.title LIKE ? AND (c.scholar_id IS NOT NULL OR c.institution_id IS NOT NULL)",scope+"%"));
        assertEquals("0000-0002-1825-0097",db.one("SELECT c.orcid FROM contributor c JOIN work w ON w.id=c.work_id WHERE w.doi=? AND c.position=1",one.get("doi")).get("orcid"));
        long revision=CrawlStore.num(done,"publicationRevision");var query=catalog.query(scope,"PAPER","","","",null,null,"real","year",0,20,revision);assertEquals(3L,((Number)catalog.search(query).get("total")).longValue());
        assertEquals(3L,db.count("SELECT COUNT(*) FROM work WHERE title LIKE ? AND simulated=FALSE",scope+"%"));
        long previous=db.count("SELECT revision FROM catalog_release WHERE id=1");var replay=start(4);page(1,4,List.of(one,excluded));run(replay);page(2,4,List.of(three,four));run(replay);
        assertEquals(0L,CrawlStore.num(state(replay),"inserted"));assertEquals(3L,CrawlStore.num(state(replay),"unchanged"));assertEquals(previous,db.count("SELECT revision FROM catalog_release WHERE id=1"));
    }
    @Test void rateLimitKeepsSecondPageAndAbsoluteCooldownWithoutDoubleCounting() {
        var task=start(4);var one=paper("rate one");var two=paper("rate two");var three=paper("rate three");var four=paper("rate four");
        page(1,4,List.of(one,two));run(task);long before=Db.now();
        replies.add(new OpenAlexTransport.Response(429,Map.of("Content-Type",List.of("application/json"),"Retry-After",List.of("54000")),"{}"));run(task);
        var limited=state(task);assertEquals("RETRYING",limited.get("state"));assertEquals("RATE_LIMITED",limited.get("errorCode"));assertEquals("2",limited.get("nextCursor"));assertEquals(2L,CrawlStore.num(limited,"received"));assertEquals(1L,CrawlStore.num(limited,"committedPages"));
        assertTrue(CrawlStore.num(limited,"nextRunAt")>=before+54_000_000L);assertTrue(db.count("SELECT next_request_at FROM crawl_source WHERE id='openalex'")>=before+54_000_000L);
        db.update("UPDATE crawl_task SET next_run_at=0 WHERE id=?",task.get("id"));page(2,4,List.of(three,four));run(task);
        assertEquals(requests.get(1),requests.get(2));assertEquals("SUCCESS",state(task).get("state"));assertEquals(4L,CrawlStore.num(state(task),"received"));assertEquals(4L,CrawlStore.num(state(task),"inserted"));assertEquals(1L,CrawlStore.num(state(task),"retryCount"));
        assertEquals(0L,db.count("SELECT COUNT(*) FROM crawl_checkpoint WHERE source_id='openalex'"));
    }
    @Test void wrongMetaChallengesAndRobotsCannotPublishEmptySuccess() {
        for(var reply:List.of(OpenAlexClientTest.response(200,"application/json",body(2,2,List.of())),OpenAlexClientTest.response(202,"text/html","<html>verify you are human captcha</html>"))) {
            var task=start(2);replies.add(reply);run(task);assertEquals("FAILED",state(task).get("state"));
            assertEquals(reply.status()==202?"ACCESS_CHALLENGE":"INVALID_RESPONSE",state(task).get("errorCode"));assertEquals(0L,CrawlStore.num(state(task),"received"));assertEquals("*",state(task).get("nextCursor"));assertEquals(0L,db.count("SELECT COUNT(*) FROM crawl_page WHERE task_id=?",task.get("id")));
        }
        db.update("DELETE FROM crawl_http_cache WHERE request_url=?","https://api.openalex.org/robots.txt");robots="User-agent: *\nDisallow: /works\n";int before=requests.size();
        var denied=start(2);run(denied);assertEquals("ROBOTS_DENIED",state(denied).get("errorCode"));assertEquals(before,requests.size());assertEquals(0L,CrawlStore.num(state(denied),"committedPages"));
    }
    @Test void stopBeforeCommitKeepsNeitherRowsNorRawPage() {
        var task=start(2);var raw=paper("stopped");page(1,1,List.of(raw));db.update("UPDATE crawl_task SET created_at=0 WHERE id=?",task.get("id"));
        var lease=store.claimNext();assertNotNull(lease);assertEquals(task.get("id"),lease.id());var fetched=client.fetch(lease);var running=state(task);
        store.action(lease.id(),new CrawlStore.Action(((Number)running.get("version")).intValue(),"STOP"),admin);assertFalse(store.commit(lease,fetched));assertEquals("STOPPED",state(task).get("state"));
        assertEquals(0L,db.count("SELECT COUNT(*) FROM work WHERE doi=?",raw.get("doi")));assertEquals(0L,db.count("SELECT COUNT(*) FROM crawl_page WHERE task_id=?",lease.id()));assertNull(store.document(lease.id()));
    }
    @Test void crossSourceDoiAndManuallyLockedChangesRemainProposals() {
        var incoming=paper("OpenAlex candidate");String doi=incoming.get("doi").toString();
        var baseline=new ImportService.WorkInput("PAPER",scope+" publisher baseline","2025",doi,null,null,null,"","Fixture Journal",null,null,"UNKNOWN",false,
            "crossref-fixture-"+scope,"https://api.crossref.org/works/"+doi,List.of(),List.of(),List.of(),Map.of(),Map.of("fixture",true),1000L);
        imports.ingest(new ImportService.Batch(Db.id(),"Crossref",List.of(baseline)),admin);String id=db.one("SELECT id FROM work WHERE doi=?",doi).get("id").toString();
        var result=imports.ingest(new ImportService.Batch(Db.id(),"OpenAlex",List.of(client.map(json.valueToTree(incoming)))),admin);
        assertEquals(1L,CrawlStore.num(result,"conflicts"));assertEquals(0L,CrawlStore.num(result,"inserted"));assertEquals(baseline.title(),db.one("SELECT title FROM work WHERE id=?",id).get("title"));assertEquals(1L,db.count("SELECT COUNT(*) FROM work WHERE doi=?",doi));
        assertEquals(1L,db.count("SELECT COUNT(*) FROM metadata_conflict WHERE work_id=? AND state='OPEN' AND reason='CROSS_SOURCE_FIELD_CONFLICT'",id));
        var owned=paper("owned baseline");var first=client.map(json.valueToTree(owned));imports.ingest(new ImportService.Batch(Db.id(),"OpenAlex",List.of(first)),admin);
        String ownedId=db.one("SELECT id FROM work WHERE doi=?",owned.get("doi")).get("id").toString();db.update("UPDATE work SET metadata_locked=TRUE WHERE id=?",ownedId);
        owned.put("title",scope+" locked candidate");owned.put("updated_date","2026-04-01T00:00:00");
        var blocked=imports.ingest(new ImportService.Batch(Db.id(),"OpenAlex",List.of(client.map(json.valueToTree(owned)))),admin);
        assertEquals(1L,CrawlStore.num(blocked,"conflicts"));assertEquals(first.title(),db.one("SELECT title FROM work WHERE id=?",ownedId).get("title"));
        assertEquals(1L,db.count("SELECT COUNT(*) FROM metadata_conflict WHERE work_id=? AND state='OPEN' AND reason='MANUALLY_LOCKED_METADATA'",ownedId));
    }
    @Test void failedPageCommitRollsBackImportAndRetriesSameCheckpoint() {
        var task=start(2);var raw=paper("atomic publication");String sourceKey=raw.get("id").toString().substring("https://openalex.org/".length());
        String constraint="oa_page_"+UUID.randomUUID().toString().replace("-","").substring(0,16);long revision=db.count("SELECT revision FROM catalog_release WHERE id=1");
        db.update("ALTER TABLE crawl_page ADD CONSTRAINT "+constraint+" CHECK(raw_json NOT LIKE '%"+sourceKey+"%')");
        try {
            page(1,1,List.of(raw));run(task);var failed=state(task);assertEquals("RETRYING",failed.get("state"));assertEquals("PROCESSING_FAILURE",failed.get("errorCode"));assertEquals("*",failed.get("nextCursor"));assertEquals(0L,CrawlStore.num(failed,"received"));
            assertEquals(0L,db.count("SELECT COUNT(*) FROM work WHERE doi=?",raw.get("doi")));assertEquals(0L,db.count("SELECT COUNT(*) FROM source_record WHERE source_name='OpenAlex' AND source_key=?",sourceKey));assertEquals(0L,db.count("SELECT COUNT(*) FROM crawl_page WHERE task_id=?",task.get("id")));assertEquals(revision,db.count("SELECT revision FROM catalog_release WHERE id=1"));
        } finally {db.update("ALTER TABLE crawl_page DROP CONSTRAINT "+constraint);}
        db.update("UPDATE crawl_task SET next_run_at=0 WHERE id=?",task.get("id"));page(1,1,List.of(raw));run(task);
        assertEquals("SUCCESS",state(task).get("state"));assertEquals(1L,CrawlStore.num(state(task),"inserted"));assertEquals(1L,CrawlStore.num(state(task),"received"));assertEquals(1L,db.count("SELECT COUNT(*) FROM work WHERE doi=?",raw.get("doi")));assertEquals(1L,db.count("SELECT COUNT(*) FROM crawl_page WHERE task_id=?",task.get("id")));
    }
}
