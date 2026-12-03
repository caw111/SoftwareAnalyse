package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties={"spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:authgov;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}","spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false"})
class AuthorizationGovernanceTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired AuthorizationGovernanceService governance;@Autowired ClaimService claims;@Autowired PersonalStatisticsService statistics;@Autowired ObjectMapper json;
    AuthService.Actor admin,owner;String scholar,work;
    @BeforeEach void setup() {
        admin=new AuthService.Actor(db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString(),"admin","Admin","ADMIN");String name="authgov-"+Db.id().substring(0,9);owner=new AuthService.Actor(auth.createUser(name,"AuthorizationTest2026!",name,"RESEARCHER"),name,name,"RESEARCHER");
        scholar="AUTH-"+Db.id();db.update("INSERT INTO scholar VALUES(?,?,'I1','',TRUE)",scholar,name);db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",owner.id(),scholar);
        work=db.one("SELECT id FROM work WHERE simulated=TRUE AND type='PAPER' AND lifecycle_state='ACTIVE' AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=work.id) ORDER BY id LIMIT 1").get("id").toString();
        db.update("INSERT INTO outcome_binding(user_id,work_id,scholar_id,contribution_role,personal_tags,personal_note,display_order) VALUES(?,?,?,'AUTHOR','归档标签','私有说明必须仅本人可见',11)",owner.id(),work,scholar);
    }
    long binding() {return db.count("SELECT binding_id FROM outcome_binding WHERE user_id=? AND work_id=?",owner.id(),work);}
    long portal() {return db.count("SELECT binding_id FROM portal_binding WHERE user_id=?",owner.id());}
    AuthorizationGovernanceService.Revoke input(String action,long id) {return new AuthorizationGovernanceService.Revoke(Db.id(),action,id,0,"已核对错误关联及公开来源","https://example.org/authorization-proof");}
    @Test void revokeOneOutcomeArchivesPrivateValuesAndUpdatesLiveStatisticsWithoutChangingCatalog() {
        long release=db.count("SELECT revision FROM catalog_release WHERE id=1");var action=input("REVOKE_OUTCOME",binding());governance.revoke(owner.id(),action,admin);
        assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=?",owner.id()));assertEquals(1,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",owner.id()));
        var archive=json.valueToTree(governance.archive(owner));assertEquals("私有说明必须仅本人可见",archive.get(0).get("personalNote").asText());assertEquals(11,archive.get(0).get("displayOrder").asInt());assertEquals(0,json.valueToTree(statistics.portal(scholar,"confirmed",0,20,null)).at("/works/total").asInt());assertEquals(release,db.count("SELECT revision FROM catalog_release WHERE id=1"));
        governance.revoke(owner.id(),action,admin);assertEquals(1,json.valueToTree(governance.archive(owner)).size());
        assertFalse(json.writeValueAsString(governance.detail(owner.id(),admin)).contains("私有说明"));
    }
    @Test void unbindArchivesAllCurrentOutcomesAndOldPortalTokenCannotRevokeRegrantedAuthorization() {
        long original=portal();governance.revoke(owner.id(),input("UNBIND_PORTAL",original),admin);
        assertEquals(0,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",owner.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=?",owner.id()));assertEquals("RESEARCHER",db.one("SELECT role FROM app_user WHERE id=?",owner.id()).get("role"));assertEquals(1,json.valueToTree(governance.archive(owner)).size());
        db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",owner.id(),scholar);assertNotEquals(original,portal());assertEquals(409,assertThrows(ApiException.class,()->governance.revoke(owner.id(),input("UNBIND_PORTAL",original),admin)).status);
        assertEquals(0,json.valueToTree(claims.myOutcomes(owner)).size());assertEquals(1,json.valueToTree(governance.archive(owner)).size());
    }
    @Test void stalePersonalEditAndRecreatedOutcomeAreProtectedAndArchiveIsOwnerOnly() {
        long old=binding();claims.annotate(work,new ClaimService.Annotation(old,0,"new","新的本人说明",4),owner);
        assertEquals(409,assertThrows(ApiException.class,()->governance.revoke(owner.id(),input("REVOKE_OUTCOME",old),admin)).status);
        var current=new AuthorizationGovernanceService.Revoke(Db.id(),"REVOKE_OUTCOME",old,1,"核实后撤销","https://example.org/proof");governance.revoke(owner.id(),current,admin);
        db.update("INSERT INTO outcome_binding(user_id,work_id,scholar_id,contribution_role) VALUES(?,?,?,'AUTHOR')",owner.id(),work,scholar);
        assertEquals(404,assertThrows(ApiException.class,()->governance.revoke(owner.id(),input("REVOKE_OUTCOME",old),admin)).status);assertEquals("",db.one("SELECT personal_note FROM outcome_binding WHERE user_id=? AND work_id=?",owner.id(),work).get("personalNote"));
        String other=auth.createUser("auth-other-"+Db.id().substring(0,8),"AuthorizationTest2026!","Other","USER");assertTrue(json.valueToTree(governance.archive(new AuthService.Actor(other,"other","Other","USER"))).isEmpty());assertEquals(403,assertThrows(ApiException.class,()->governance.archive(admin)).status);
    }
    @Test void archiveFailureRollsBackAuthorizationAndCanRetrySameRequest() {
        var action=input("UNBIND_PORTAL",portal());db.update("ALTER TABLE outcome_binding_archive ADD CONSTRAINT auth_archive_failure CHECK(user_id<>'"+owner.id()+"')");
        try {assertThrows(DataIntegrityViolationException.class,()->governance.revoke(owner.id(),action,admin));}finally {db.update("ALTER TABLE outcome_binding_archive DROP CONSTRAINT auth_archive_failure");}
        assertEquals(1,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",owner.id()));assertEquals(1,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=?",owner.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM authorization_change WHERE user_id=?",owner.id()));governance.revoke(owner.id(),action,admin);assertEquals(1,json.valueToTree(governance.archive(owner)).size());
    }
    @Test void concurrentAdministrativeRevocationHasOneWinnerAndCannotAffectAnotherActor() throws Exception {
        var one=input("REVOKE_OUTCOME",binding());var two=input("REVOKE_OUTCOME",binding());var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {var futures=new ArrayList<Future<Integer>>();for(var action:List.of(one,two)) futures.add(pool.submit(()->{start.await();try {governance.revoke(owner.id(),action,admin);return 200;}catch(ApiException e){return e.status;}}));start.countDown();var results=List.of(futures.get(0).get(15,TimeUnit.SECONDS),futures.get(1).get(15,TimeUnit.SECONDS));assertEquals(1,results.stream().filter(s->s==200).count());assertEquals(1,db.count("SELECT COUNT(*) FROM outcome_binding_archive WHERE user_id=?",owner.id()));}finally {pool.shutdownNow();}
        assertEquals(403,assertThrows(ApiException.class,()->governance.revoke(owner.id(),input("UNBIND_PORTAL",portal()),owner)).status);
    }
}
