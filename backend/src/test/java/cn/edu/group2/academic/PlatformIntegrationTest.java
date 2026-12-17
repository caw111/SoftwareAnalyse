package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

@SpringBootTest(properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:tests;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0"})
class PlatformIntegrationTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired ClaimService claims;
    @Autowired ImportService imports;@Autowired CatalogService catalog;@Autowired GraphService graph;
    @Autowired InstitutionService institutions;
    @Autowired PortalApplicationService portalApplications;
    @Autowired OutcomeApplicationService supplements;
    AuthService.Actor admin;
    @BeforeEach void setup() {
        var u=db.one("SELECT * FROM app_user WHERE username='admin'");
        admin=new AuthService.Actor(u.get("id").toString(),"admin","Admin","ADMIN");
    }
    AuthService.Actor user(String role) {
        String username="test-"+Db.id().substring(0,12);
        String id=auth.createUser(username,"TestPassword2026!",username,role);
        return new AuthService.Actor(id,username,username,role);
    }
    String scholar() {
        String id="S-"+Db.id();db.update("INSERT INTO scholar VALUES(?,?,'I1','Test',TRUE)",id,"同名测试");return id;
    }
    Map<String,Object> action(Map<String,Object> c,String action,AuthService.Actor actor) {
        return claims.action(c.get("id").toString(),new ClaimService.Action(((Number)c.get("version")).intValue(),action,"测试审核依据",action.equals("SUBMIT")&&c.get("state").equals("NEED_MORE_INFO")?"补充证据":null),actor);
    }
    Map<String,Object> pending(AuthService.Actor u,String kind,String target,String role) {
        return action(claims.create(new ClaimService.Create(kind,target,kind.equals("IDENTITY")?"真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：从事软件工程研究":"人工测试证明",role),u),"SUBMIT",u);
    }
    void portal(AuthService.Actor u,String target) {action(action(pending(u,"PORTAL",target,""),"TAKE",admin),"APPROVE",admin);}
    CatalogService.Query query(String q,Long version) {return catalog.query(q,"","","","",null,null,"demo","year",0,20,version);}
    ImportService.WorkInput sample(int id) {return Bootstrap.sample(id,new String[]{"林知远","林知远","陈思宁","周予安","李文澜","王清和","赵亦舟","刘星遥","孙嘉禾","吴明川","郑时雨","许予墨"});}

    @Test void defaultsNeverMixSimulatedWithReal() {
        var real=catalog.query("","","","","",null,null,"real","year",0,20,null);
        var realResult=catalog.search(real);var demoResult=catalog.search(query("",null));
        @SuppressWarnings("unchecked") var realItems=(List<Map<String,Object>>)realResult.get("items");
        @SuppressWarnings("unchecked") var demoItems=(List<Map<String,Object>>)demoResult.get("items");
        assertTrue(realItems.stream().allMatch(w->Boolean.FALSE.equals(w.get("simulated"))));
        assertTrue(demoItems.stream().allMatch(w->Boolean.TRUE.equals(w.get("simulated"))));
        assertTrue((long)demoResult.get("total")>=64);
    }
    @Test void concurrentInstitutionApprovalsCreateExactlyOneRegisteredInstitution() throws Exception {
        var first=user("USER"); var second=user("USER");
        String suffix=Db.id().replace("-", "");
        var input=new InstitutionService.Details("并发机构"+suffix,"","中国","https://"+suffix+".example.org","","","机构公开核验材料");
        var one=action(institutions.create(input,first),"SUBMIT",first);
        var two=action(institutions.create(input,second),"SUBMIT",second);
        var takenOne=action(one,"TAKE",admin); var takenTwo=action(two,"TAKE",admin);
        var results=race(()->action(takenOne,"APPROVE",admin),()->action(takenTwo,"APPROVE",admin));
        assertEquals(1,results.stream().filter(Boolean::booleanValue).count(),results.toString());
        var loser=results.getFirst()?takenTwo:takenOne;
        assertEquals(409,assertThrows(ApiException.class,()->action(loser,"APPROVE",admin)).status);
        assertEquals(1,db.count("SELECT COUNT(*) FROM institution WHERE name=?",input.name()));
        assertEquals(1,db.count("SELECT COUNT(*) FROM institution_application WHERE name=? AND approved_institution_id IS NOT NULL",input.name()));
    }
    @Test void invalidQueryIsDifferentFromEmptyResult() {
        assertThrows(ApiException.class,()->catalog.query("","","","","",2025,2020,"demo","year",0,20,null));
        assertEquals(0L,catalog.search(query("no-such-title-123456",null)).get("total"));
        assertThrows(ApiException.class,()->query("",Long.MAX_VALUE));
    }
    OutcomeApplicationService.Details supplementDetails(String identifier,String sourceKey) {
        var record=new ImportService.WorkInput("PROJECT","补录并发及事务测试","2026",null,identifier,"approval_number","测试资助机构",
            "","",null,null,"UNKNOWN",true,sourceKey,"https://example.org/project/"+sourceKey,
            List.of(new ImportService.Contributor(null,"来源负责人","PI","I1")),List.of("I1"),List.of("软件工程"),Map.of("currentOutcomes","已验证原型","futurePlan","扩大样本"));
        return new OutcomeApplicationService.Details(record,"核验来源及正式编号的私有材料");
    }
    @Test void competingSupplementApprovalsPublishOnlyOneCanonicalOutcome() throws Exception {
        var a=user("RESEARCHER");var b=user("RESEARCHER");String identifier="00"+Db.id();
        var first=action(action(supplements.create(supplementDetails(identifier,Db.id()),a),"SUBMIT",a),"TAKE",admin);
        var second=action(action(supplements.create(supplementDetails(identifier,Db.id()),b),"SUBMIT",b),"TAKE",admin);
        var result=race(()->action(first,"APPROVE",admin),()->action(second,"APPROVE",admin));
        assertEquals(1,result.stream().filter(Boolean::booleanValue).count());
        assertEquals(1,db.count("SELECT COUNT(*) FROM work WHERE identifier=?",identifier));
        String publishedId=db.one("SELECT id FROM work WHERE identifier=?",identifier).get("id").toString();
        var details=(Map<?,?>)catalog.detail(publishedId,null).get("details");
        assertEquals("已验证原型",details.get("currentOutcomes"));
        assertEquals("扩大样本",details.get("futurePlan"));
        var loser=result.getFirst()?second:first;
        assertEquals(409,assertThrows(ApiException.class,()->action(loser,"APPROVE",admin)).status);
    }
    @Test void supplementIndexFailureRollsBackPublicationAndApprovalThenRetrySucceeds() {
        var applicant=user("RESEARCHER");String identifier="rollback-"+Db.id();
        var taken=action(action(supplements.create(supplementDetails(identifier,Db.id()),applicant),"SUBMIT",applicant),"TAKE",admin);
        long revision=db.count("SELECT revision FROM catalog_release WHERE id=1"), sources=db.count("SELECT COUNT(*) FROM source_record");
        db.update("ALTER TABLE search_document ADD CONSTRAINT supplement_rollback_fixture CHECK(revision<="+revision+")");
        try {
            assertThrows(DataIntegrityViolationException.class,()->action(taken,"APPROVE",admin));
            assertEquals(revision,db.count("SELECT revision FROM catalog_release WHERE id=1"));
            assertEquals(sources,db.count("SELECT COUNT(*) FROM source_record"));
            assertEquals(0,db.count("SELECT COUNT(*) FROM work WHERE identifier=?",identifier));
            assertEquals("UNDER_REVIEW",db.one("SELECT state FROM claim WHERE id=?",taken.get("id")).get("state"));
            assertNull(db.one("SELECT approved_work_id FROM outcome_application WHERE claim_id=?",taken.get("id")).get("approvedWorkId"));
        } finally {db.update("ALTER TABLE search_document DROP CONSTRAINT supplement_rollback_fixture");}
        action(taken,"APPROVE",admin);
        assertEquals(1,db.count("SELECT COUNT(*) FROM work WHERE identifier=?",identifier));
        assertEquals(revision+1,db.count("SELECT revision FROM catalog_release WHERE id=1"));
    }
    PortalApplicationService.Details portalDetails(String name) {
        return new PortalApplicationService.Details(name,"I1","私有草稿简介","https://example.org/portal/"+Db.id(),"",true,"人工核验依据");
    }
    Map<String,Object> portalApprove(Map<String,Object> claim,String resolution,AuthService.Actor reviewer) {
        return claims.action(claim.get("id").toString(),new ClaimService.Action(((Number)claim.get("version")).intValue(),"APPROVE","公开来源、机构及同名人工核验",null,resolution),reviewer);
    }
    @Test void newAndExistingPortalClaimsCompeteForTheSameUniqueOwner() throws Exception {
        String target=scholar();var a=user("RESEARCHER");var b=user("RESEARCHER");
        var first=action(action(portalApplications.create(portalDetails("同名测试"),a),"SUBMIT",a),"TAKE",admin);
        var second=action(pending(b,"PORTAL",target,""),"TAKE",admin);
        var results=race(()->portalApprove(first,"LINK:"+target,admin),()->action(second,"APPROVE",admin));
        assertEquals(1,results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1,db.count("SELECT COUNT(*) FROM portal_binding WHERE scholar_id=?",target));
        assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id IN (?,?)",a.id(),b.id()));
    }
    @Test void applicantAndTwoReviewersCannotCompetePastTheCurrentLeaseAndVersion() throws Exception {
        var applicant=user("RESEARCHER");var otherAdmin=user("ADMIN");
        var taken=action(action(portalApplications.create(portalDetails("三方竞争"+Db.id().substring(0,6)),applicant),"SUBMIT",applicant),"TAKE",admin);
        var barrier=new CyclicBarrier(3);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<?>> actions=List.of(()->portalApprove(taken,"CREATE",admin),()->action(taken,"WITHDRAW",applicant),()->action(taken,"TAKE",otherAdmin));
            var tasks=new ArrayList<Future<Boolean>>();
            for(var task:actions) tasks.add(pool.submit(()->{barrier.await();try{task.call();return true;}catch(ApiException ex){assertTrue(ex.status==409||ex.status==403);return false;}}));
            int wins=0;for(var task:tasks) if(task.get(15,TimeUnit.SECONDS)) wins++;
            assertEquals(1,wins);
        }
        String state=db.one("SELECT state FROM claim WHERE id=?",taken.get("id")).get("state").toString();
        assertEquals(state.equals("APPROVED")?1:0,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",applicant.id()));
    }
    @Test void duplicateOrcidCannotCreateAnotherScholarAndHomonymsAreNeverAutoMerged() {
        var a=user("RESEARCHER");var b=user("RESEARCHER");String name="同名独立"+Db.id().substring(0,6);
        String digits=Long.toString(ThreadLocalRandom.current().nextLong(100000000000000L,999999999999999L));
        int sum=0;for(char digit:digits.toCharArray()) sum=(sum+digit-'0')*2;
        int check=(12-sum%11)%11;String value=digits+(check==10?"X":Integer.toString(check));
        String orcid=value.substring(0,4)+"-"+value.substring(4,8)+"-"+value.substring(8,12)+"-"+value.substring(12);
        var data=new PortalApplicationService.Details(name,"I1","","https://example.org/person",orcid,true,"真实机构材料由管理员核验");
        var first=action(action(portalApplications.create(data,a),"SUBMIT",a),"TAKE",admin);
        portalApprove(first,"CREATE",admin);
        var second=action(action(portalApplications.create(data,b),"SUBMIT",b),"TAKE",admin);
        assertEquals(409,assertThrows(ApiException.class,()->portalApprove(second,"CREATE",admin)).status);
        assertEquals(1,db.count("SELECT COUNT(*) FROM scholar WHERE name=?",name));
        assertEquals(0,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",b.id()));
        String existing=db.one("SELECT scholar_id FROM portal_binding WHERE user_id=?",a.id()).get("scholarId").toString();
        assertEquals(409,assertThrows(ApiException.class,()->portalApprove(second,"LINK:"+existing,admin)).status);
        var c=user("RESEARCHER");var third=action(action(portalApplications.create(portalDetails(name),c),"SUBMIT",c),"TAKE",admin);
        portalApprove(third,"CREATE",admin);
        assertEquals(2,db.count("SELECT COUNT(*) FROM scholar WHERE name=?",name));
    }
    @Test void samePersonInstitutionMustBelongToSameContribution() {
        String key=Db.id(),field="paired-contribution-"+key;
        var work=new ImportService.WorkInput("PAPER","贡献与署名机构条件隔离","2026","10.5555/pair."+key,null,null,null,
            "","Functional fixture",null,null,"UNKNOWN",true,key,"https://example.org/"+key,
            List.of(new ImportService.Contributor("S1","林知远","AUTHOR","I1"),new ImportService.Contributor("S2","同名作者","AUTHOR","I2")),
            List.of("I1","I2"),List.of(field),Map.of());
        imports.ingest(new ImportService.Batch(key,"pair-fixture-"+key,List.of(work)),admin);
        var correct=catalog.query("","","S1","I1",field,null,null,"demo","year",0,20,null);
        var wrong=catalog.query("","","S1","I2",field,null,null,"demo","year",0,20,null);
        assertEquals(1L,catalog.search(correct).get("total"));assertEquals(0L,catalog.search(wrong).get("total"));
    }
    @Test void normalizeDoiAndDoNotInventDatePrecision() {
        assertEquals("10.1234/test",ImportService.normalizeDoi(" HTTPS://DOI.ORG/10.1234/TEST "));
        assertThrows(ApiException.class,()->ImportService.normalizeDoi("not a doi"));
        var n=ImportService.normalize(sample(1),"test");assertEquals("year",n.precision());
        var missing=ImportService.normalize(sample(0),"test");assertNull(missing.year());assertNull(missing.precision());
    }
    @Test void replayAndCrossSourceDoiDoNotDuplicateWork() {
        long before=db.count("SELECT COUNT(*) FROM work");var w=sample(0);
        String key=Db.id();var batch=new ImportService.Batch(key,"test-"+key,List.of(w));
        var first=imports.ingest(batch,admin);var replay=imports.ingest(batch,admin);
        assertEquals(first.get("id"),replay.get("id"));assertEquals(before,db.count("SELECT COUNT(*) FROM work"));
        assertThrows(ApiException.class,()->imports.ingest(new ImportService.Batch(key,"other",List.of(w)),admin));
    }
    @Test void failedBatchRollsBackWorkAndReleaseAndSource() {
        long version=db.count("SELECT revision FROM catalog_release"),count=db.count("SELECT COUNT(*) FROM work");
        String key=Db.id();var valid=sample(100001);var bad=sample(100002);
        var broken=new ImportService.WorkInput(bad.type()," ",bad.date(),bad.doi(),bad.identifier(),bad.identifierType(),bad.authority(),bad.abstractText(),bad.venue(),bad.citationCount(),bad.citationSource(),bad.oaStatus(),bad.simulated(),bad.sourceKey(),bad.sourceUrl(),bad.contributors(),bad.institutionIds(),bad.fields(),bad.details());
        assertThrows(ApiException.class,()->imports.ingest(new ImportService.Batch(key,"rollback",List.of(valid,broken)),admin));
        assertEquals(version,db.count("SELECT revision FROM catalog_release"));assertEquals(count,db.count("SELECT COUNT(*) FROM work"));assertEquals(0,db.count("SELECT COUNT(*) FROM import_task WHERE request_key=?",key));
    }
    @Test void previousReleaseSurvivesNewPublication() {
        var q=query("",null);long total=(long)catalog.search(q).get("total");
        var task=imports.ingest(new ImportService.Batch(Db.id(),"snapshot-test",List.of(sample(ThreadLocalRandom.current().nextInt(200000,100000000)))),admin);
        assertEquals(total,catalog.search(q).get("total"));assertEquals(total+1,catalog.search(query("",null)).get("total"));
        String id=db.one("SELECT id FROM work WHERE revision=?",task.get("revision")).get("id").toString();
        assertThrows(ApiException.class,()->catalog.detail(id,q.revision()));
    }
    @Test void applicantEvidenceIsPrivate() {
        var u=user("RESEARCHER");var other=user("RESEARCHER");var c=pending(u,"PORTAL",scholar(),"");
        assertThrows(ApiException.class,()->claims.detail(c.get("id").toString(),other));
        assertNotNull(claims.detail(c.get("id").toString(),u));
        assertThrows(ApiException.class,()->claims.list(other,true));
    }
    @Test void ordinaryAccountCannotClaimPortalBeforeIdentityApproval() {
        var u=user("USER");assertThrows(ApiException.class,()->pending(u,"PORTAL",scholar(),""));
        var identity=pending(u,"IDENTITY",u.id(),"");action(action(identity,"TAKE",admin),"APPROVE",admin);
        assertEquals("RESEARCHER",db.one("SELECT role FROM app_user WHERE id=?",u.id()).get("role"));
        assertEquals(0,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",u.id()));
    }
    @Test void submittingEditedDraftSavesMaterialAndRejectsStaleVersion() {
        var applicant=user("USER");
        var draft=claims.create(new ClaimService.Create("IDENTITY",applicant.id(),"草稿原始材料",""),applicant);
        String id=draft.get("id").toString();
        for(String incomplete:List.of("只有一段说明","真实姓名：\n所在单位：实验室\n工作与研究经历：研究",
                "真实姓名：测试者\n所在单位： \n工作与研究经历：研究","真实姓名：测试者\n所在单位：实验室\n工作与研究经历： ")) {
            assertEquals(400,assertThrows(ApiException.class,
                ()->claims.action(id,new ClaimService.Action(0,"SUBMIT","",incomplete),applicant)).status);
        }
        assertEquals(400,assertThrows(ApiException.class,()->claims.action(id,new ClaimService.Action(0,"SUBMIT","",null),applicant)).status);
        var submitted=claims.action(id,new ClaimService.Action(0,"SUBMIT","","真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：补全后的机构与身份证明"),applicant);
        assertEquals("PENDING_REVIEW",submitted.get("state"));
        assertEquals("真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：补全后的机构与身份证明",submitted.get("evidence"));
        assertEquals(2,((Number)submitted.get("materialVersion")).intValue());
        var stale=assertThrows(ApiException.class,()->claims.action(id,new ClaimService.Action(0,"SUBMIT","","过期窗口的内容"),applicant));
        assertEquals(409,stale.status);
        assertEquals("真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：补全后的机构与身份证明",db.one("SELECT evidence FROM claim WHERE id=?",id).get("evidence"));
    }
    @Test void blankDraftMaterialIsRejectedAndOmittedMaterialPreservesLegacyDraft() {
        var applicant=user("USER");
        var draft=claims.create(new ClaimService.Create("IDENTITY",applicant.id(),"真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：已有的有效材料",""),applicant);
        String id=draft.get("id").toString();
        var invalid=assertThrows(ApiException.class,()->claims.action(id,new ClaimService.Action(0,"SUBMIT","","  "),applicant));
        assertEquals(400,invalid.status);
        var unchanged=db.one("SELECT * FROM claim WHERE id=?",id);
        assertEquals("DRAFT",unchanged.get("state"));assertEquals("真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：已有的有效材料",unchanged.get("evidence"));
        assertEquals(0,((Number)unchanged.get("version")).intValue());
        assertEquals(1,((Number)unchanged.get("materialVersion")).intValue());
        var submitted=claims.action(id,new ClaimService.Action(0,"SUBMIT","",null),applicant);
        assertEquals("PENDING_REVIEW",submitted.get("state"));assertEquals("真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：已有的有效材料",submitted.get("evidence"));
        assertEquals(1,((Number)submitted.get("materialVersion")).intValue());
    }
    @Test void supplementPreservesHistoryAndIncreasesMaterialVersion() {
        var u=user("RESEARCHER");var c=action(action(pending(u,"PORTAL",scholar(),""),"TAKE",admin),"NEED_MORE_INFO",admin);
        c=action(c,"SUBMIT",u);assertEquals("PENDING_REVIEW",c.get("state"));assertEquals(2,((Number)c.get("materialVersion")).intValue());
        assertEquals(0,db.count("SELECT COUNT(*) FROM portal_binding WHERE user_id=?",u.id()));
        assertTrue(db.count("SELECT COUNT(*) FROM audit_event WHERE object_id=?",c.get("id"))>=9);
    }
    @Test void expiredReviewLeaseCannotApproveButCanBeRetaken() {
        var u=user("RESEARCHER");var c=action(pending(u,"PORTAL",scholar(),""),"TAKE",admin);
        db.update("UPDATE claim SET lease_until=0 WHERE id=?",c.get("id"));
        assertThrows(ApiException.class,()->action(c,"APPROVE",admin));
        assertEquals("UNDER_REVIEW",action(c,"TAKE",admin).get("state"));
    }
    @Test void concurrentApprovalAndWithdrawalHaveExactlyOneWinner() throws Exception {
        var u=user("RESEARCHER");String target=scholar();var c=action(pending(u,"PORTAL",target,""),"TAKE",admin);
        var results=race(()->action(c,"APPROVE",admin),()->action(c,"WITHDRAW",u));
        assertEquals(1,results.stream().filter(Boolean::booleanValue).count());
        var finalState=db.one("SELECT state FROM claim WHERE id=?",c.get("id")).get("state");
        assertEquals(finalState.equals("APPROVED")?1:0,db.count("SELECT COUNT(*) FROM portal_binding WHERE scholar_id=?",target));
    }
    @Test void concurrentCompetingPortalClaimsCannotCreateTwoOwners() throws Exception {
        String target=scholar();var a=user("RESEARCHER");var b=user("RESEARCHER");
        var ca=action(pending(a,"PORTAL",target,""),"TAKE",admin);var cb=action(pending(b,"PORTAL",target,""),"TAKE",admin);
        var results=race(()->action(ca,"APPROVE",admin),()->action(cb,"APPROVE",admin));
        assertEquals(1,results.stream().filter(Boolean::booleanValue).count());assertEquals(1,db.count("SELECT COUNT(*) FROM portal_binding WHERE scholar_id=?",target));
    }
    @Test void coauthorsCanBothClaimAndRevokeOnlyOwnRelationship() {
        var a=user("RESEARCHER");var b=user("RESEARCHER");portal(a,scholar());portal(b,scholar());
        var task=imports.ingest(new ImportService.Batch(Db.id(),"coauthor-test",List.of(sample(ThreadLocalRandom.current().nextInt(30000,1000000)*8))),admin);
        String work=db.one("SELECT id FROM work WHERE revision=?",task.get("revision")).get("id").toString();
        action(action(pending(a,"OUTCOME",work,"AUTHOR"),"TAKE",admin),"APPROVE",admin);
        action(action(pending(b,"OUTCOME",work,"AUTHOR"),"TAKE",admin),"APPROVE",admin);
        assertEquals(2,db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",work));
        action(action(pending(a,"REVOKE",work,"AUTHOR"),"TAKE",admin),"APPROVE",admin);
        assertEquals(1,db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",work));assertEquals(1,db.count("SELECT COUNT(*) FROM work WHERE id=?",work));
    }
    @Test void concurrentAnnotationUpdatesHaveExactlyOneWinner() throws Exception {
        var owner = user("RESEARCHER");
        portal(owner,scholar());
        String workId = db.one("SELECT id FROM work WHERE type='PAPER' AND simulated=TRUE AND lifecycle_state<>'DELETED' AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=work.id) ORDER BY id LIMIT 1").get("id").toString();
        action(action(pending(owner,"OUTCOME",workId,"AUTHOR"),"TAKE",admin),"APPROVE",admin);
        long bindingId = db.count("SELECT binding_id FROM outcome_binding WHERE user_id=? AND work_id=?",owner.id(),workId);
        var a = new ClaimService.Annotation(bindingId,0,"A","First",1);
        var b = new ClaimService.Annotation(bindingId,0,"B","Second",2);
        var results = race(() -> claims.annotate(workId,a,owner),() -> claims.annotate(workId,b,owner));
        assertEquals(1,results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1,db.count("SELECT annotation_version FROM outcome_binding WHERE user_id=? AND work_id=?",owner.id(),workId));
    }
    @Test void graphReturnsEvidenceAndDistinguishesSameNamePeople() {
        // Scope the seeded pair: PostgreSQL also retains independent capacity fixtures from other test classes.
        var q=catalog.query("","PAPER","S1","","",null,null,"demo","year",0,20,null);
        @SuppressWarnings("unchecked") var result=(Map<String,Object>)graph.path("S1","S2",q);
        assertEquals(true,result.get("found"));assertEquals(1,result.get("hops"));assertFalse(((List<?>)result.get("edges")).isEmpty());
    }
    @Test void statisticsCountCanonicalWorksAndSeparateUnknownCitations() {
        var stats=catalog.stats(query("",null));@SuppressWarnings("unchecked") var metrics=(Map<String,Object>)stats.get("metrics");
        assertEquals(db.count("SELECT COUNT(*) FROM work WHERE simulated=TRUE AND lifecycle_state<>'DELETED' AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=work.id)"),((Number)metrics.get("total")).longValue());
        assertTrue(((Number)metrics.get("citationKnown")).longValue()<((Number)metrics.get("papers")).longValue());
    }
    @Test void organizationAwardKeepsInstitutionWithoutInventingPeople() {
        String id=db.one("SELECT w.id FROM work w WHERE w.type='AWARD' AND w.lifecycle_state<>'DELETED' AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=w.id) AND NOT EXISTS(SELECT 1 FROM contributor c WHERE c.work_id=w.id) LIMIT 1").get("id").toString();
        var detail=catalog.detail(id,null);
        assertTrue(((List<?>)detail.get("contributors")).isEmpty());
        assertFalse(((List<?>)detail.get("institutions")).isEmpty());
        assertEquals("award_year",detail.get("dateKind"));
    }
    List<Boolean> race(Callable<?> a,Callable<?> b) throws Exception {
        var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> jobs=new ArrayList<>();
            for(var task:List.of(a,b)) jobs.add(pool.submit(()->{barrier.await();try{task.call();return true;}catch(ApiException|DataIntegrityViolationException e){return false;}}));
            return List.of(jobs.get(0).get(15,TimeUnit.SECONDS),jobs.get(1).get(15,TimeUnit.SECONDS));
        }
    }
}
