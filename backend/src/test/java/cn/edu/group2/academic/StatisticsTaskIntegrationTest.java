package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.util.LinkedMultiValueMap;
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:statistics-tasks;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "management.server.port=0","app.demo=true","app.statistics.worker-enabled=false","app.crawl.precheck-enabled=false"})
class StatisticsTaskIntegrationTest {
    @Autowired StatisticsTaskService tasks;
    @Autowired StatisticsTaskRunner runner;
    @Autowired CatalogService catalog;
    @Autowired ImportService imports;
    @Autowired Db db;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();
    final String field="stats-"+Db.id();
    AuthService.Actor admin;
    String adminToken,userToken;

    @BeforeEach void setup() {
        admin=actor("ADMIN");
        adminToken=token(admin);userToken=token(actor("USER"));
    }
    AuthService.Actor actor(String role) {
        String id=Db.id();
        db.update("INSERT INTO app_user(id,username,password_hash,display_name,role,created_at) VALUES(?,?,'unused','统计验收',?,?)",
            id,id,role,Db.now());
        return new AuthService.Actor(id,id,"统计验收",role);
    }
    String token(AuthService.Actor actor) {
        String value=Db.id();
        db.update("INSERT INTO auth_session(token_hash,user_id,expires_at) VALUES(?,?,?)",AuthService.hash(value),actor.id(),Db.now()+300_000);
        return value;
    }
    // Other integration contexts can share a PostgreSQL database. Never leave pending fixture work in their queue.
    @AfterEach void cleanupQueue() {
        db.update("UPDATE statistics_task SET state='FAILED',lease_token=NULL,lease_until=NULL WHERE created_by=? AND state IN ('PENDING','RUNNING')",admin.id());
    }
    long publish(String suffix) {
        var work=new ImportService.WorkInput("PAPER","统计任务合成验收 "+suffix,"2024","10.91111/"+field+suffix,null,null,null,
            "固定测试摘要","统计测试期刊",2,"Synthetic","UNKNOWN",true,field+suffix,"https://example.org/statistics/"+field+suffix,
            List.of(new ImportService.Contributor(null,"验收署名","AUTHOR",null)),List.of(),List.of(field),Map.of("publisher","试验出版社"));
        var batch=imports.ingest(new ImportService.Batch(Db.id(),"StatisticsFixture",List.of(work)),admin);
        return ((Number)batch.get("revision")).longValue();
    }
    LinkedMultiValueMap<String,String> scope() {
        var parameters=new LinkedMultiValueMap<String,String>();
        parameters.add("dataset","demo");parameters.add("field",field);
        parameters.add("type","PAPER");parameters.add("oa","UNKNOWN");parameters.add("publisher","试验");
        parameters.add("venue","测试期刊");parameters.add("includeDescendants","false");
        parameters.add("from","2024");parameters.add("to","2024");return parameters;
    }
    String create(LinkedMultiValueMap<String,String> params) {return tasks.create(admin,params).get("id").toString();}
    JsonNode detail(String id) {return json.valueToTree(tasks.detail(admin,id));}
    HttpResponse<String> call(String method,String path,String token) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/admin/statistics/tasks"+path))
            .method(method,HttpRequest.BodyPublishers.noBody());
        if(token!=null) builder.header("Authorization","Bearer "+token);
        return http.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }

    @Test void frozenAdvancedScopeFreshBuildAndExactSnapshotAfterAnotherPublication() {
        long first=publish("a");var params=scope();
        var original=catalog.requestQuery(params);
        long cached=((Number)catalog.stats(original).get("generatedAt")).longValue();
        String id=create(params);
        long latest=publish("b");
        assertEquals("PENDING",detail(id).get("state").asText());
        assertTrue(runner.executeOne());
        var finished=detail(id);var result=finished.get("result");
        assertEquals("SUCCESS",finished.get("state").asText());assertTrue(finished.get("stale").asBoolean());
        assertEquals(first,result.get("revision").asLong());assertEquals(1,result.at("/metrics/total").asInt());
        assertTrue(result.get("generatedAt").asLong()>cached);
        assertEquals("试验",finished.at("/filters/criteria/publishers/0").asText());
        assertEquals("测试期刊",finished.at("/filters/criteria/venues/0").asText());
        assertFalse(finished.at("/filters/criteria/includeDescendants").asBoolean());
        params.set("sort","title");params.set("size","1");params.set("page","2");params.set("revision",Long.toString(first));
        var publicStats=json.valueToTree(catalog.stats(catalog.requestQuery(params)));
        assertEquals(result.get("generatedAt").asLong(),publicStats.get("generatedAt").asLong());
        params.set("revision",Long.toString(latest));
        assertEquals(2,json.valueToTree(catalog.stats(catalog.requestQuery(params))).at("/metrics/total").asInt());
        params.set("revision",Long.toString(first));params.set("publisher","无此出版商");
        assertEquals(0,json.valueToTree(catalog.stats(catalog.requestQuery(params))).at("/metrics/total").asInt());
    }

    @Test void interruptedLeasePreservesSuccessAndRetryRecomputesWithoutAccumulation() {
        publish("a");var params=scope();
        String first=create(params);assertTrue(runner.executeOne());
        var previous=detail(first).get("result");assertEquals(1,previous.at("/metrics/total").asInt());
        String failed=create(params);var lease=tasks.claimNext();assertEquals(failed,lease.id());
        var query=catalog.requestQuery(params);
        var calculated=catalog.freshStatistics(query);
        db.update("UPDATE statistics_task SET lease_until=? WHERE id=?",Db.now()-1,failed);
        tasks.complete(lease,query,calculated);
        assertFalse(runner.executeOne());
        var interrupted=detail(failed);
        assertEquals("WORKER_INTERRUPTED",interrupted.get("errorCode").asText());
        assertEquals("FAILED",interrupted.get("state").asText());
        assertTrue(interrupted.get("result").isNull());
        assertEquals(first,interrupted.at("/previousSuccess/id").asText());
        assertEquals(previous,interrupted.at("/previousSuccess/result"));
        assertEquals(previous.get("generatedAt").asLong(),((Number)catalog.stats(query).get("generatedAt")).longValue());
        String retried=tasks.retry(admin,failed).get("id").toString();
        assertTrue(runner.executeOne());var success=detail(retried);
        assertEquals(failed,success.get("parentTaskId").asText());assertEquals("SUCCESS",success.get("state").asText());
        assertEquals(1,success.at("/result/metrics/total").asInt());
        tasks.complete(lease,query,calculated);
        assertEquals("FAILED",detail(failed).get("state").asText());
        assertEquals(success.at("/result/generatedAt").asLong(),((Number)catalog.stats(query).get("generatedAt")).longValue());
    }

    @Test void scopeHistoryPrefersNewerReleaseEvenAfterManualOlderRebuild() {
        long first=publish("a");var params=scope();
        long second=publish("b");String newer=create(params);assertTrue(runner.executeOne());
        params.set("revision",Long.toString(first));String old=create(params);assertTrue(runner.executeOne());
        var pending=detail(create(params));var previous=pending.get("previousSuccess");
        assertEquals(newer,previous.get("id").asText());
        assertEquals(second,previous.get("targetRevision").asLong());assertEquals(2,previous.at("/result/metrics/total").asInt());
        assertTrue(detail(old).get("stale").asBoolean());assertEquals(1,detail(old).at("/result/metrics/total").asInt());
    }

    @Test void parallelWorkersCanClaimOneTaskOnlyAndValidationFailureCannotPublish() throws Exception {
        var params=scope();String id=create(params);
        var start=new CountDownLatch(1);var leases=new ArrayList<StatisticsTaskService.Lease>();
        try(var pool=Executors.newFixedThreadPool(2)) {
            Callable<StatisticsTaskService.Lease> attempt=()->{start.await();return tasks.claimNext();};
            var a=pool.submit(attempt);var b=pool.submit(attempt);start.countDown();
            for(var future:List.of(a,b)) {var lease=future.get(10,TimeUnit.SECONDS);if(lease!=null) leases.add(lease);}
        }
        assertEquals(1,leases.size());var lease=leases.getFirst();assertEquals(id,lease.id());
        var query=catalog.requestQuery(params);var wrong=new LinkedHashMap<>(catalog.freshStatistics(query));
        wrong.put("metrics",Map.of("total",99L));
        var ex=assertThrows(ApiException.class,()->tasks.complete(lease,query,wrong));
        assertEquals("STATISTICS_MISMATCH",ex.code);
        tasks.fail(lease,ex.code,ex.getMessage());
        assertEquals("FAILED",detail(id).get("state").asText());assertTrue(detail(id).get("result").isNull());
    }

    @Test void reclaimedQueuedVersionFailsWithoutExposingItsPreviouslySuccessfulResult() throws Exception {
        long original=publish("before-retention");var params=scope();
        var originalQuery=catalog.requestQuery(params);
        String successful=create(params);assertTrue(runner.executeOne());
        assertEquals(1,detail(successful).at("/result/metrics/total").asInt());
        String pending=create(params);
        long current=publish("after-retention");
        long priorFloor=db.count("SELECT minimum_available_revision FROM catalog_retention WHERE id=1");
        try {
            db.update("UPDATE catalog_retention SET minimum_available_revision=? WHERE id=1",current);
            assertTrue(runner.executeOne());
            var failure=detail(pending);
            assertEquals("FAILED",failure.get("state").asText());
            assertEquals("RELEASE_UNAVAILABLE",failure.get("errorCode").asText());
            assertEquals(original,failure.get("targetRevision").asLong());
            assertTrue(failure.get("previousSuccess").isNull());
            var historical=detail(successful);
            assertEquals("SUCCESS",historical.get("state").asText());
            assertFalse(historical.get("releaseAvailable").asBoolean());
            assertTrue(historical.get("result").isNull());
            assertEquals("RELEASE_UNAVAILABLE",assertThrows(ApiException.class,()->catalog.stats(originalQuery)).code);
            assertEquals(410,call("POST","/"+pending+"/retry",adminToken).statusCode());
            String latest=create(params);assertTrue(runner.executeOne());
            assertEquals(2,detail(latest).at("/result/metrics/total").asInt());
        } finally {
            db.update("UPDATE catalog_retention SET minimum_available_revision=? WHERE id=1",priorFloor);
        }
    }

    @Test void adminHttpSubmissionAuthorizationPagingAndErrors() throws Exception {
        assertEquals(401,call("GET","",null).statusCode());assertEquals(403,call("POST","?dataset=demo",userToken).statusCode());
        var response=call("POST","?dataset=demo&field="+field+"&type=PROJECT&type=AWARD",adminToken);
        assertEquals(202,response.statusCode(),response.body());var row=json.readTree(response.body());
        String id=row.get("id").asText();assertEquals(2,row.at("/filters/criteria/types").size());
        var page=json.readTree(call("GET","?size=1&page=0",adminToken).body());
        assertEquals(id,page.at("/items/0/id").asText());assertTrue(page.get("total").asLong()>0);
        assertEquals(200,call("GET","/"+id,adminToken).statusCode());
        assertEquals(409,call("POST","/"+id+"/retry",adminToken).statusCode());
        assertEquals(403,call("GET","/"+id,userToken).statusCode());
        assertEquals(403,call("POST","/"+id+"/retry",userToken).statusCode());
        assertEquals(400,call("POST","?privateUser=any",adminToken).statusCode());
        var misplacedFilter=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/admin/statistics/tasks"))
            .header("Authorization","Bearer "+adminToken).header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"dataset\":\"demo\"}")).build();
        assertEquals(400,http.send(misplacedFilter,HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(410,call("POST","?revision=999999999",adminToken).statusCode());
        assertEquals(400,call("GET","?size=0",adminToken).statusCode());
        var lease=tasks.claimNext();assertEquals(id,lease.id());
        tasks.fail(lease,"STATISTICS_BUILD_FAILED","测试重试");
        var retry=call("POST","/"+id+"/retry",adminToken);
        assertEquals(202,retry.statusCode());assertEquals(id,json.readTree(retry.body()).path("parentTaskId").asText());
    }
}
