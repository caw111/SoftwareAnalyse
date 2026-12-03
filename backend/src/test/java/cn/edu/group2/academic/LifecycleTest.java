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
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:lifecycle;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false"})
class LifecycleTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired ImportService imports;@Autowired LifecycleService lifecycle;@Autowired CatalogService catalog;@Autowired ClaimService claims;@Autowired PersonalStatisticsService statistics;@Autowired CorrectionService corrections;@Autowired GraphService graph;@Autowired ObjectMapper json;
    @LocalServerPort int port;AuthService.Actor admin,owner;String scholar;
    @BeforeEach void setup() {admin=new AuthService.Actor(db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString(),"admin","Admin","ADMIN");String name="life-"+Db.id().substring(0,10);owner=new AuthService.Actor(auth.createUser(name,"LifecycleTest2026!",name,"RESEARCHER"),name,name,"RESEARCHER");scholar="LIFE-"+Db.id();db.update("INSERT INTO scholar VALUES(?,?,'I1','',TRUE)",scholar,name);db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",owner.id(),scholar);}
    ImportService.WorkInput paper(String doi,String title) {return new ImportService.WorkInput("PAPER",title,"2026",doi,null,null,null,"","Journal",1,"Fixture","UNKNOWN",true,doi,"https://example.org/lifecycle",List.of(new ImportService.Contributor(scholar,"Owner","AUTHOR","I1"),new ImportService.Contributor("S2","Coauthor","AUTHOR","I2")),List.of("I1","I2"),List.of("生命周期测试"),Map.of());}
    String publish(ImportService.WorkInput work) {imports.ingest(new ImportService.Batch(Db.id(),"LifecycleFixture",List.of(work)),admin);return db.one("SELECT id FROM work WHERE doi=?",work.doi()).get("id").toString();}
    long revision(String id) {return db.count("SELECT revision FROM work WHERE id=?",id);}
    LifecycleService.Action input(String id,String command) {return new LifecycleService.Action(Db.id(),revision(id),command,"核对来源证据后人工治理","https://example.org/lifecycle-proof");}
    void act(String id,String command) {lifecycle.action(id,input(id,command),admin);}
    Map<String,Object> claimAction(Map<String,Object> c,String command,AuthService.Actor actor) {return claims.action(c.get("id").toString(),new ClaimService.Action(((Number)c.get("version")).intValue(),command,"核对本人贡献",null),actor);}
    void confirm(String id) {claimAction(claimAction(claimAction(claims.create(new ClaimService.Create("OUTCOME",id,"本人确认依据","AUTHOR"),owner),"SUBMIT",owner),"TAKE",admin),"APPROVE",admin);}
    CatalogService.Query query(String doi,Long revision) {return catalog.query(doi,"PAPER","","","",null,null,"demo","relevance",0,20,revision);}
    @Test void deletionAndRestorationPropagateToSearchStatisticsPortalGraphAndPreservePrivateNotesAndOldRelease() {
        var work=paper("10.5555/life-"+Db.id(),"Lifecycle original");String id=publish(work);confirm(id);long old=revision(id);var binding=db.one("SELECT * FROM outcome_binding WHERE user_id=? AND work_id=?",owner.id(),id);
        claims.annotate(id,new ClaimService.Annotation(((Number)binding.get("bindingId")).longValue(),0,"保留标签","私有说明必须完整保留",17),owner);
        assertTrue(json.valueToTree(graph.path(scholar,"S2",query(work.doi(),null))).get("found").asBoolean());act(id,"DELETE");
        assertEquals(0L,catalog.search(query(work.doi(),null)).get("total"));assertEquals(0,json.valueToTree(catalog.stats(query(work.doi(),null))).at("/metrics/total").asInt());
        assertEquals(410,assertThrows(ApiException.class,()->catalog.detail(id,null)).status);assertEquals("Lifecycle original",catalog.detail(id,old).get("title"));assertEquals(1L,catalog.search(query(work.doi(),old)).get("total"));
        assertEquals(0,json.valueToTree(statistics.portal(scholar,"confirmed",0,20,null)).at("/works/total").asInt());assertEquals(0,json.valueToTree(statistics.mine(owner,"demo")).at("/outcomes/metrics/total").asInt());assertFalse(json.valueToTree(graph.path(scholar,"S2",query(work.doi(),null))).get("found").asBoolean());
        assertEquals(0,json.valueToTree(claims.myOutcomes(owner)).size());var archive=json.valueToTree(claims.inactiveOutcomes(owner));assertEquals("私有说明必须完整保留",archive.get(0).get("personalNote").asText());assertEquals(17,archive.get(0).get("displayOrder").asInt());
        assertEquals(409,assertThrows(ApiException.class,()->claims.annotate(id,new ClaimService.Annotation(((Number)binding.get("bindingId")).longValue(),1,"","改写",0),owner)).status);
        act(id,"RESTORE");assertEquals(1L,catalog.search(query(work.doi(),null)).get("total"));assertEquals("私有说明必须完整保留",json.valueToTree(claims.myOutcomes(owner)).get(0).get("personalNote").asText());assertEquals(2,json.valueToTree(lifecycle.history(id,admin)).size());
    }
    @Test void retractionIsExplicitAndRestoreDoesNotRemoveRetraction() {
        String doi="10.5555/retract-"+Db.id(),id=publish(paper(doi,"Retracted fixture"));act(id,"RETRACT");long retracted=revision(id);
        assertEquals("RETRACTED",catalog.detail(id,null).get("lifecycleState"));assertEquals(1L,catalog.search(query(doi,null)).get("total"));assertEquals(0L,catalog.search(query(doi,null).withoutRetracted(true)).get("total"));assertEquals(0,json.valueToTree(catalog.stats(query(doi,null).withoutRetracted(true))).at("/metrics/total").asInt());
        act(id,"DELETE");act(id,"RESTORE");assertEquals("RETRACTED",catalog.detail(id,null).get("lifecycleState"));act(id,"REINSTATE");assertEquals("ACTIVE",catalog.detail(id,null).get("lifecycleState"));assertEquals("RETRACTED",catalog.detail(id,retracted).get("lifecycleState"));
    }
    @Test void sourceRefreshCannotResurrectAndStaleGovernanceCannotOverwrite() {
        String doi="10.5555/refresh-"+Db.id(),id=publish(paper(doi,"Before source refresh"));var stale=input(id,"DELETE");act(id,"DELETE");
        publish(paper(doi,"New source title while removed"));assertEquals("DELETED",db.one("SELECT lifecycle_state FROM work WHERE id=?",id).get("lifecycleState"));assertEquals(0L,catalog.search(query(doi,null)).get("total"));assertEquals(409,assertThrows(ApiException.class,()->lifecycle.action(id,stale,admin)).status);
        act(id,"RESTORE");assertEquals("New source title while removed",catalog.detail(id,null).get("title"));
    }
    @Test void removedTargetRejectsNewAndPreviouslyPendingClaimsAndCorrections() {
        String id=publish(paper("10.5555/pending-"+Db.id(),"Pending fixture"));var proposal=paper(db.one("SELECT doi FROM work WHERE id=?",id).get("doi").toString(),"Correction proposal");
        var pending=claimAction(claimAction(claims.create(new ClaimService.Create("OUTCOME",id,"私有证明","AUTHOR"),owner),"SUBMIT",owner),"TAKE",admin);act(id,"DELETE");
        assertEquals(409,assertThrows(ApiException.class,()->claimAction(pending,"APPROVE",admin)).status);assertEquals("UNDER_REVIEW",db.one("SELECT state FROM claim WHERE id=?",pending.get("id")).get("state"));
        assertEquals(409,assertThrows(ApiException.class,()->corrections.create(new CorrectionService.Details(id,revision(id),proposal,"https://example.org/correction","私有依据"),owner)).status);
        assertEquals(409,assertThrows(ApiException.class,()->claims.create(new ClaimService.Create("OUTCOME",id,"新依据","AUTHOR"),owner)).status);
    }
    @Test void idempotentReplayAndIndexFailureRollbackKeepOnePublication() {
        String id=publish(paper("10.5555/rollback-life-"+Db.id(),"Rollback fixture"));long old=revision(id),release=db.count("SELECT revision FROM catalog_release WHERE id=1");var action=input(id,"DELETE");
        db.jdbc.execute("ALTER TABLE search_document ADD CONSTRAINT lifecycle_failure CHECK(revision<="+release+")");
        try {assertThrows(DataIntegrityViolationException.class,()->lifecycle.action(id,action,admin));} finally {db.jdbc.execute("ALTER TABLE search_document DROP CONSTRAINT lifecycle_failure");}
        assertEquals(old,revision(id));assertEquals(release,db.count("SELECT revision FROM catalog_release WHERE id=1"));assertEquals(0,db.count("SELECT COUNT(*) FROM lifecycle_change WHERE work_id=?",id));assertEquals("ACTIVE",catalog.detail(id,null).get("lifecycleState"));
        lifecycle.action(id,action,admin);long next=revision(id);lifecycle.action(id,action,admin);assertEquals(next,revision(id));assertEquals(1,db.count("SELECT COUNT(*) FROM lifecycle_change WHERE work_id=?",id));
        assertEquals(409,assertThrows(ApiException.class,()->lifecycle.action(id,new LifecycleService.Action(action.requestKey(),action.baseRevision(),"DELETE","different reason",action.evidenceUrl()),admin)).status);
    }
    @Test void twoReviewersCannotPublishTwoIncompatibleTransitions() throws Exception {
        String id=publish(paper("10.5555/race-life-"+Db.id(),"Race fixture"));var delete=input(id,"DELETE");var retract=input(id,"RETRACT");var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {var results=List.of(pool.submit(()->{start.await();try {lifecycle.action(id,delete,admin);return 200;}catch(ApiException e){return e.status;}}),pool.submit(()->{start.await();try {lifecycle.action(id,retract,admin);return 200;}catch(ApiException e){return e.status;}}));start.countDown();var status=List.of(results.get(0).get(15,TimeUnit.SECONDS),results.get(1).get(15,TimeUnit.SECONDS));assertEquals(1,status.stream().filter(s->s==200).count());assertEquals(1,status.stream().filter(s->s==409).count());assertEquals(1,db.count("SELECT COUNT(*) FROM lifecycle_change WHERE work_id=?",id));}finally {pool.shutdownNow();}
    }
    @Test void httpAndPrivateArchiveEnforceObjectScopeAndInput() throws Exception {
        String id=publish(paper("10.5555/http-life-"+Db.id(),"HTTP fixture"));confirm(id);act(id,"DELETE");var http=HttpClient.newHttpClient();String ownToken=auth.login(owner.username(),"LifecycleTest2026!").get("token").toString();
        var read=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/me/outcomes/inactive")).header("Authorization","Bearer "+ownToken).build(),HttpResponse.BodyHandlers.ofString());assertEquals(200,read.statusCode());assertTrue(read.body().contains(id));
        String other=auth.createUser("life-other-"+Db.id().substring(0,8),"LifecycleTest2026!","Other","USER"),token=auth.login(db.one("SELECT username FROM app_user WHERE id=?",other).get("username").toString(),"LifecycleTest2026!").get("token").toString();
        var otherRead=http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/me/outcomes/inactive?userId="+owner.id())).header("Authorization","Bearer "+token).build(),HttpResponse.BodyHandlers.ofString());assertEquals("[]",otherRead.body());
        assertEquals(403,http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/admin/lifecycle")).header("Authorization","Bearer "+token).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(403,assertThrows(ApiException.class,()->lifecycle.action(id,input(id,"RESTORE"),owner)).status);assertEquals(400,assertThrows(ApiException.class,()->lifecycle.action(id,new LifecycleService.Action(Db.id(),revision(id),"RESTORE","why","file:///private"),admin)).status);
    }
}
