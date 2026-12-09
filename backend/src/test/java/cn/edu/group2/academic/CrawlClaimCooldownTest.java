package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:crawl-claim-cooldown;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}","spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false","app.crawl.precheck-enabled=false"})
@Transactional
class CrawlClaimCooldownTest {
    @Autowired Db db;@Autowired CrawlStore store;
    AuthService.Actor admin;long blockedUntil;String scope;List<Map<String,Object>> others;
    @BeforeEach void fixture() {
        scope="claim-"+Db.id();long now=Db.now();blockedUntil=now+54_000_000L;
        for(String source:List.of("openalex","crossref")) {
            var row=db.one("SELECT * FROM crawl_source WHERE id=? FOR UPDATE",source);
            assertTrue(CrawlStore.num(row,"leaseUntil")<=now,"Fixture refuses to overwrite an active source lease");
        }
        var user=db.one("SELECT * FROM app_user WHERE username='admin'");
        admin=new AuthService.Actor(user.get("id").toString(),"admin","Admin","ADMIN");
        others=db.rows("SELECT * FROM crawl_source WHERE id NOT IN ('openalex','crossref') ORDER BY id");
        db.update("UPDATE crawl_source SET enabled=TRUE,next_request_at=? WHERE id='openalex'",blockedUntil);
        db.update("UPDATE crawl_source SET enabled=TRUE,next_request_at=0 WHERE id='crossref'");
    }
    @AfterEach void untouchedSources() {
        assertEquals(others,db.rows("SELECT * FROM crawl_source WHERE id NOT IN ('openalex','crossref') ORDER BY id"));
    }
    @SuppressWarnings("unchecked")
    String queued(String source,int order) {
        String date=LocalDate.now(ZoneOffset.UTC).minusDays(1).toString();
        var input=new CrawlStore.Create(source,"",scope+"-"+order,"",source.equals("crossref")?date:null,source.equals("crossref")?date:null,
            2,2,null,"BOUNDED",4,null,null,null);
        var task=(Map<String,Object>)store.create(input,admin);String id=task.get("id").toString();
        store.action(id,new CrawlStore.Action(((Number)task.get("version")).intValue(),"START"),admin);
        // Only these transaction-local fixtures are prioritised; other tasks and leases are never reset.
        db.update("UPDATE crawl_task SET created_at=? WHERE id=?",-1_000_000L+order,id);return id;
    }
    void readyLease(String id) {
        var lease=store.claimNext();assertNotNull(lease);assertEquals(id,lease.id());assertEquals("crossref",lease.sourceId());
        assertEquals(blockedUntil,db.count("SELECT next_request_at FROM crawl_source WHERE id='openalex'"));
    }
    @Test void twentyOlderCooledTasksCannotStarveAnotherReadySource() {
        var cold=new ArrayList<String>();for(int at=0;at<20;at++) cold.add(queued("openalex",at));
        String ready=queued("crossref",100);readyLease(ready);
        for(String id:cold) {var task=store.detail(id);assertEquals("PENDING",task.get("state"));assertEquals(0L,CrawlStore.num(task,"received"));}
    }
    @Test void workersCanHoldDifferentSourcesButCannotTakeTheSameSourceTwice() {
        db.update("UPDATE crawl_source SET next_request_at=0 WHERE id='openalex'");
        String first=queued("openalex",0),blocked=queued("openalex",1),other=queued("crossref",2);
        var left=store.claimNext();var right=store.claimNext();
        assertNotNull(left);assertNotNull(right);
        assertEquals(first,left.id());assertEquals(other,right.id());assertNotEquals(left.token(),right.token());
        assertEquals("PENDING",store.detail(blocked).get("state"));
    }
    @Test void stopControlStillRunsWhileItsSourceIsCooling() {
        String cold=queued("openalex",0);db.update("UPDATE crawl_task SET stop_requested=TRUE WHERE id=?",cold);
        readyLease(queued("crossref",100));assertEquals("STOPPED",store.detail(cold).get("state"));
    }
    @Test void expiredLeaseStillRecoversWhileItsSourceIsCooling() {
        String cold=queued("openalex",0),token=Db.id();long expired=Db.now()-1;
        db.update("UPDATE crawl_task SET state='RUNNING',attempt=1,lease_token=?,lease_until=? WHERE id=?",token,expired,cold);
        db.update("UPDATE crawl_source SET lease_token=?,lease_until=? WHERE id='openalex'",token,expired);
        readyLease(queued("crossref",100));var task=store.detail(cold);
        assertEquals("RETRYING",task.get("state"));assertEquals("LEASE_EXPIRED",task.get("errorCode"));
    }
}
