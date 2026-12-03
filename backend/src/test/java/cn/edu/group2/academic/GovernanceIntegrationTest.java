package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

@SpringBootTest(properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:governance;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false"})
class GovernanceIntegrationTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired ImportService imports;@Autowired GovernanceService governance;
    @Autowired CorrectionService corrections;@Autowired ClaimService claims;@Autowired CatalogService catalog;
    AuthService.Actor admin;
    @BeforeEach void setup() {var u=db.one("SELECT * FROM app_user WHERE username='admin'");admin=new AuthService.Actor(u.get("id").toString(),"admin","Admin","ADMIN");}
    AuthService.Actor user() {String name="govern-"+Db.id().substring(0,10),id=auth.createUser(name,"GovernanceTest2026!",name,"RESEARCHER");return new AuthService.Actor(id,name,name,"RESEARCHER");}
    ImportService.WorkInput paper(String doi,String key,String title,long time) {
        return new ImportService.WorkInput("PAPER",title,"2026",doi,null,null,null,"Original abstract","Journal",3,"Fixture","UNKNOWN",true,key,"https://example.org/source/"+key,
            List.of(new ImportService.Contributor("S1","来源署名","AUTHOR","I1")),List.of("I1"),List.of("治理验收"),Map.of(),null,time);
    }
    String publish(ImportService.WorkInput work,String source) {imports.ingest(new ImportService.Batch(Db.id(),source,List.of(work)),admin);return db.one("SELECT id FROM work WHERE doi=? AND simulated=TRUE",work.doi()).get("id").toString();}
    long revision(String id) {return db.count("SELECT revision FROM work WHERE id=?",id);}
    ImportService.WorkInput edit(ImportService.WorkInput work,String title) {return new ImportService.WorkInput(work.type(),title,work.date(),work.doi(),work.identifier(),work.identifierType(),work.authority(),work.abstractText(),work.venue(),work.citationCount(),work.citationSource(),work.oaStatus(),work.simulated(),work.sourceKey(),work.sourceUrl(),work.contributors(),work.institutionIds(),work.fields(),work.details());}
    Map<String,Object> action(Map<String,Object> claim,String action,AuthService.Actor user) {return claims.action(claim.get("id").toString(),new ClaimService.Action(((Number)claim.get("version")).intValue(),action,"已核对公开证据和修订前后差异",null),user);}
    @SuppressWarnings("unchecked") Map<String,Object> draft(String id,ImportService.WorkInput proposal,AuthService.Actor user) {return (Map<String,Object>)corrections.create(new CorrectionService.Details(id,revision(id),proposal,"https://example.org/public-correction","私有机构及身份说明不得进入公开来源"),user);}
    @Test void reviewedCorrectionPublishesAtomicRevisionAndKeepsOldCatalogAndPrivateEvidence() {
        var input=paper("10.5555/govern-"+Db.id(),Db.id(),"Old title",100);String id=publish(input,"GovFixture");long old=revision(id);var user=user();
        var claim=draft(id,edit(input,"Confirmed new title"),user);
        assertEquals("Old title",catalog.detail(id,null).get("title"));
        var taken=action(action(claim,"SUBMIT",user),"TAKE",admin);action(taken,"APPROVE",admin);
        assertEquals("Confirmed new title",catalog.detail(id,null).get("title"));assertEquals("Old title",catalog.detail(id,old).get("title"));
        assertEquals(1L,catalog.search(catalog.query("Confirmed new title","","","","",null,null,"demo","relevance",0,20,null)).get("total"));
        assertEquals(1,db.count("SELECT COUNT(*) FROM governance_change WHERE work_id=?",id));assertEquals(1,db.count("SELECT COUNT(*) FROM work WHERE id=? AND metadata_locked=TRUE",id));
        assertEquals(0,db.count("SELECT COUNT(*) FROM source_record WHERE work_id=? AND raw_json LIKE '%私有机构%'",id));
        assertEquals("APPROVED",db.one("SELECT state FROM claim WHERE id=?",claim.get("id")).get("state"));
        assertEquals(revision(id),db.count("SELECT published_revision FROM correction_application WHERE claim_id=?",claim.get("id")));
    }
    @Test void staleCorrectionCannotOverwriteNewRevisionAndCanBeReturnedForNewEvidence() {
        var input=paper("10.5555/stale-"+Db.id(),Db.id(),"Base",100);String id=publish(input,"StaleFixture");var user=user();
        var taken=action(action(draft(id,edit(input,"Stale proposal"),user),"SUBMIT",user),"TAKE",admin);
        governance.revise(id,new GovernanceService.Revision(revision(id),edit(input,"Newer accepted"),"新证据先到","https://example.org/newer",true),admin);
        assertEquals(409,assertThrows(ApiException.class,()->action(taken,"APPROVE",admin)).status);
        assertEquals("Newer accepted",catalog.detail(id,null).get("title"));assertEquals("UNDER_REVIEW",db.one("SELECT state FROM claim WHERE id=?",taken.get("id")).get("state"));
        var more=action(taken,"NEED_MORE_INFO",admin);var updated=corrections.edit(taken.get("id").toString(),new CorrectionService.Edit(((Number)more.get("version")).intValue(),new CorrectionService.Details(id,revision(id),edit(input,"Merged latest evidence"),"https://example.org/merged","补充核对最新资料")),user);
        assertNotNull(updated);
    }
    @Test void adopterComparesBothSourcesAndLockBlocksLaterSourceOverwriteUntilExplicitUnlock() {
        String doi="10.5555/conflict-"+Db.id(),key=Db.id();var one=paper(doi,key,"Primary current",100);String id=publish(one,"PrimaryFixture");
        var other=paper(doi,Db.id(),"Other source candidate",200);publish(other,"OtherFixture");
        String conflict=db.one("SELECT id FROM metadata_conflict WHERE work_id=?",id).get("id").toString();long base=revision(id);
        @SuppressWarnings("unchecked") var detail=(Map<String,Object>)governance.conflict(conflict,admin);assertEquals("Primary current",((ImportService.WorkInput)detail.get("current")).title());assertEquals("Other source candidate",((ImportService.WorkInput)detail.get("candidate")).title());
        governance.decide(conflict,new GovernanceService.Decision(0,base,"ADOPT","采纳经人工核实的第二来源",true),admin);
        assertEquals("Other source candidate",catalog.detail(id,null).get("title"));assertEquals("Primary current",catalog.detail(id,base).get("title"));
        publish(paper(doi,key,"Future automatic update",300),"PrimaryFixture");assertEquals("Other source candidate",catalog.detail(id,null).get("title"));
        assertTrue(db.count("SELECT COUNT(*) FROM metadata_conflict WHERE work_id=? AND reason='MANUALLY_LOCKED_METADATA'",id)>0);
        governance.lock(id,new GovernanceService.Lock(revision(id),false,"人工复核后解除记录锁定"),admin);
        publish(paper(doi,key,"Authorized refresh after unlock",400),"PrimaryFixture");assertEquals("Authorized refresh after unlock",catalog.detail(id,null).get("title"));
        assertEquals(409,assertThrows(ApiException.class,()->governance.decide(conflict,new GovernanceService.Decision(0,base,"REJECT","旧裁决不能覆盖",false),admin)).status);
    }
    @Test void staleSourceProposalNeedsNewCorrectionAndKeepOrRejectDoNotRewritePublicData() {
        var input=paper("10.5555/oldproposal-"+Db.id(),Db.id(),"Current",100);String id=publish(input,"CurrentFixture");publish(paper(input.doi(),Db.id(),"Candidate",200),"CandidateFixture");
        String conflict=db.one("SELECT id FROM metadata_conflict WHERE work_id=?",id).get("id").toString();
        governance.revise(id,new GovernanceService.Revision(revision(id),edit(input,"Human newer"),"先有新证据修订","https://example.org/human",true),admin);
        assertEquals(409,assertThrows(ApiException.class,()->governance.decide(conflict,new GovernanceService.Decision(0,revision(id),"ADOPT","过期提案",true),admin)).status);
        long revision=revision(id);governance.decide(conflict,new GovernanceService.Decision(0,revision,"KEEP","保留当前经核实资料",true),admin);
        assertEquals(revision,revision(id));assertEquals("Human newer",catalog.detail(id,null).get("title"));
        publish(paper(input.doi(),Db.id(),"Rejected source",300),"ThirdFixture");String next=db.one("SELECT id FROM metadata_conflict WHERE work_id=? AND state='OPEN'",id).get("id").toString();
        governance.decide(next,new GovernanceService.Decision(0,revision,"REJECT","来源证据不足",true),admin);
        assertEquals("REJECTED",db.one("SELECT state FROM metadata_conflict WHERE id=?",next).get("state"));assertEquals(revision,revision(id));
    }
    @Test void governanceIndexFailureRollsBackRevisionSourcesAndClaimAndRetryPublishesOnce() {
        var input=paper("10.5555/rollbackgov-"+Db.id(),Db.id(),"Original",100);String id=publish(input,"GovRollback");var user=user();
        var taken=action(action(draft(id,edit(input,"Revised"),user),"SUBMIT",user),"TAKE",admin);long release=db.count("SELECT revision FROM catalog_release WHERE id=1"),sourceCount=db.count("SELECT COUNT(*) FROM source_record WHERE work_id=?",id);
        db.update("ALTER TABLE search_document ADD CONSTRAINT gov_rollback_fixture CHECK(revision<="+release+")");
        try {assertThrows(DataIntegrityViolationException.class,()->action(taken,"APPROVE",admin));assertEquals(release,db.count("SELECT revision FROM catalog_release WHERE id=1"));assertEquals("Original",catalog.detail(id,null).get("title"));assertEquals(sourceCount,db.count("SELECT COUNT(*) FROM source_record WHERE work_id=?",id));assertEquals(0,db.count("SELECT COUNT(*) FROM governance_change WHERE work_id=?",id));}
        finally {db.update("ALTER TABLE search_document DROP CONSTRAINT gov_rollback_fixture");}
        action(taken,"APPROVE",admin);assertEquals(1,db.count("SELECT COUNT(*) FROM governance_change WHERE work_id=?",id));assertEquals("Revised",catalog.detail(id,null).get("title"));
    }
    @Test void concurrentManualRevisionsAndUnauthorizedActorsCannotOverwritePublicData() throws Exception {
        var input=paper("10.5555/racegov-"+Db.id(),Db.id(),"Original",100);String id=publish(input,"GovRace");long base=revision(id);var barrier=new CyclicBarrier(2);
        assertEquals(403,assertThrows(ApiException.class,()->governance.revise(id,new GovernanceService.Revision(base,edit(input,"Forbidden"),"越权","https://example.org/proof",true),user())).status);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs=new ArrayList<Future<Boolean>>();
            for(String title:List.of("First revision","Second revision")) jobs.add(pool.submit(()->{barrier.await();try {governance.revise(id,new GovernanceService.Revision(base,edit(input,title),"并发修订核验","https://example.org/proof",true),admin);return true;}catch(ApiException ex){assertEquals(409,ex.status);return false;}}));
            assertNotEquals(jobs.get(0).get(15,TimeUnit.SECONDS),jobs.get(1).get(15,TimeUnit.SECONDS));
        }
        assertEquals(1,db.count("SELECT COUNT(*) FROM governance_change WHERE work_id=?",id));assertEquals("Original",catalog.detail(id,base).get("title"));
    }
}
