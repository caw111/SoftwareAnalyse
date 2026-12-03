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
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:workmerges;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false"})
class WorkMergeIntegrationTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired ImportService imports;@Autowired WorkMergeService merges;
    @Autowired WorkIdentity identities;@Autowired CatalogService catalog;@Autowired ClaimService claims;
    @Autowired PersonalStatisticsService statistics;@Autowired LifecycleService lifecycle;@Autowired ObjectMapper json;@Autowired GovernanceService governance;
    @Autowired PaperAccessService papers;
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();AuthService.Actor admin;
    static final String PASSWORD="WorkMergeTest2026!";

    @BeforeEach void setup() {admin=new AuthService.Actor(db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString(),"admin","Admin","ADMIN");}
    record Published(String id,String source,ImportService.WorkInput input) {}
    ImportService.WorkInput paper(String title,boolean simulated,String person,String institution,String field) {
        String key=Db.id();return new ImportService.WorkInput("PAPER",title,"2026","10.5555/merge-"+key,null,null,null,"Merge fixture abstract","Merge fixture journal",2,"Fixture citations","UNKNOWN",simulated,key,"https://example.org/merge/"+key,
            person==null?List.of():List.of(new ImportService.Contributor(person,"来源署名","AUTHOR",institution)),institution==null?List.of():List.of(institution),field==null?List.of():List.of(field),Map.of(),null,100L);
    }
    Published publish(ImportService.WorkInput input) {
        String source="MergeFixture-"+Db.id();imports.ingest(new ImportService.Batch(Db.id(),source,List.of(input)),admin);
        return new Published(db.one("SELECT id FROM work WHERE doi=? AND simulated=?",input.doi(),input.simulated()).get("id").toString(),source,input);
    }
    Published paper(String title) {return publish(paper(title,true,"S1","I1","归并测试"));}
    long revision(String id) {return db.count("SELECT revision FROM work WHERE id=?",id);}
    long release() {return db.count("SELECT revision FROM catalog_release WHERE id=1");}
    WorkMergeService.Merge request(String source,String target) {return new WorkMergeService.Merge(Db.id(),source,target,revision(source),revision(target),"核对两条独立来源后确认属于同一规范成果","https://example.org/merge-evidence");}
    long merge(String source,String target) {merges.merge(request(source,target),admin);return release();}
    CatalogService.Query query(String text,Long revision) {return catalog.query(text,"","","","",null,null,"demo","relevance",0,20,revision);}
    JsonNode detail(String id,Long revision) {return json.valueToTree(catalog.detail(id,revision));}
    JsonNode search(String text,Long revision) {return json.valueToTree(catalog.search(query(text,revision)));}
    AuthService.Actor researcher() {
        String name="merge-user-"+Db.id().substring(0,9);String id=auth.createUser(name,PASSWORD,name,"RESEARCHER"),scholar="MERGE-"+Db.id();
        db.update("INSERT INTO scholar(id,name,institution_id,bio,simulated) VALUES(?,?,'I1','',TRUE)",scholar,name);db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",id,scholar);
        return new AuthService.Actor(id,name,name,"RESEARCHER");
    }
    String scholar(AuthService.Actor actor) {return db.one("SELECT scholar_id FROM portal_binding WHERE user_id=?",actor.id()).get("scholarId").toString();}
    Map<String,Object> action(Map<String,Object> claim,String action,AuthService.Actor actor) {return claims.action(claim.get("id").toString(),new ClaimService.Action(((Number)claim.get("version")).intValue(),action,"人工核验独立贡献关系",null),actor);}
    void confirm(String work,AuthService.Actor actor,String note,int order) {
        action(action(action(claims.create(new ClaimService.Create("OUTCOME",work,"本人贡献证明不进入公开资料","AUTHOR"),actor),"SUBMIT",actor),"TAKE",admin),"APPROVE",admin);
        long binding=db.count("SELECT binding_id FROM outcome_binding WHERE user_id=? AND work_id=?",actor.id(),work);
        claims.annotate(work,new ClaimService.Annotation(binding,0,"归并前私人标签",note,order),actor);
    }
    HttpResponse<String> request(String method,String path,Object body,String token) throws Exception {
        var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).header("Content-Type","application/json");if(token!=null)b.header("Authorization","Bearer "+token);
        return http.send(b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    String token(AuthService.Actor actor) {return auth.login(actor.username(),PASSWORD).get("token").toString();}

    @Test void mergePublishesOneCanonicalRecordAndOldIdKeepsVersionedMetadataSourcesAndRelations() {
        String scope="mergefixture"+Db.id().replace("-","");
        var source=publish(paper(scope+" source",true,"S1","I1","源领域"));var target=publish(paper(scope+" target",true,"S2","I2","目标领域"));long before=release();
        var originalSources=db.rows("SELECT id,work_id,checksum,raw_json FROM source_record WHERE work_id=?",source.id());
        assertEquals(2,search(scope,null).get("total").asInt());long merged=merge(source.id(),target.id());
        var current=detail(source.id(),null);assertEquals(target.id(),current.get("id").asText());assertEquals(source.id(),current.get("requestedId").asText());assertEquals(target.id(),current.get("canonicalId").asText());assertTrue(current.get("merged").asBoolean());
        assertEquals(target.input().title(),current.get("title").asText());assertEquals(source.id(),detail(source.id(),before).get("id").asText());assertEquals(source.input().title(),detail(source.id(),before).get("title").asText());
        assertEquals(target.id(),identities.resolve(source.id(),merged));assertEquals(source.id(),identities.resolve(source.id(),before));assertEquals(target.id(),identities.current(source.id()));
        assertEquals(1,search(scope,null).get("total").asInt());assertEquals(2,search(scope,before).get("total").asInt());assertEquals(1,json.valueToTree(catalog.stats(query(scope,null))).at("/metrics/total").asInt());
        assertEquals(2,current.get("contributors").size());assertEquals(Set.of("I1","I2"),current.get("institutions").valueStream().map(i->i.get("id").asText()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of("源领域","目标领域"),current.get("fields").valueStream().map(f->f.get("fieldName").asText()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of(source.source(),target.source()),current.get("sources").valueStream().map(s->s.get("sourceName").asText()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(originalSources,db.rows("SELECT id,work_id,checksum,raw_json FROM source_record WHERE work_id=?",source.id()));assertEquals(1,db.count("SELECT COUNT(*) FROM work WHERE id=?",source.id()));assertEquals(1,db.count("SELECT COUNT(*) FROM work WHERE id=?",target.id()));
        assertEquals(1,db.count("SELECT COUNT(*) FROM work WHERE id=? AND metadata_locked=TRUE",target.id()));
    }
    @Test void unrecognizedNamesAreNeverCollapsedAndLargeMergedContributionListsRemainEditable() {
        var people=new ArrayList<ImportService.Contributor>();for(int i=0;i<40;i++) people.add(new ImportService.Contributor(null,"未识别人名","AUTHOR","I1"));
        var a=paper("Unrecognized source "+Db.id(),true,null,"I1",null);var b=paper("Unrecognized target "+Db.id(),true,null,"I1",null);
        ImportService.WorkInput[] inputs={a,b};var published=new ArrayList<Published>();
        for(var w:inputs) published.add(publish(new ImportService.WorkInput(w.type(),w.title(),w.date(),w.doi(),w.identifier(),w.identifierType(),w.authority(),w.abstractText(),w.venue(),w.citationCount(),w.citationSource(),w.oaStatus(),w.simulated(),w.sourceKey(),w.sourceUrl(),people,w.institutionIds(),w.fields(),w.details())));
        merge(published.get(0).id(),published.get(1).id());assertEquals(80,detail(published.get(1).id(),null).get("contributors").size());governance.validate(governance.document(published.get(1).id()));
    }

    @Test void twoContributorsAndSameUserDoubleConfirmationPreserveCompletePrivateArchivesWithoutPublicLeakage() {
        var source=paper("Source private fixture "+Db.id());var target=paper("Target private fixture "+Db.id());var first=researcher();var second=researcher();
        String sourceNote="来源私有"+"甲".repeat(3996),targetNote="目标私有"+"乙".repeat(3996),secondNote="第二贡献者独立私人说明";
        confirm(source.id(),first,sourceNote,9);confirm(target.id(),first,targetNote,3);confirm(source.id(),second,secondNote,12);
        long firstOldBinding=db.count("SELECT binding_id FROM outcome_binding WHERE user_id=? AND work_id=?",first.id(),source.id());
        merge(source.id(),target.id());assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",source.id()));assertEquals(2,db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",target.id()));
        assertEquals(targetNote,db.one("SELECT personal_note FROM outcome_binding WHERE user_id=? AND work_id=?",first.id(),target.id()).get("personalNote"));assertEquals(secondNote,db.one("SELECT personal_note FROM outcome_binding WHERE user_id=? AND work_id=?",second.id(),target.id()).get("personalNote"));
        var archive=json.valueToTree(merges.archive(first));assertEquals(2,archive.size());assertEquals(Set.of(sourceNote,targetNote),archive.valueStream().map(n->n.get("personalNote").asText()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of(3,9),archive.valueStream().map(n->n.get("displayOrder").asInt()).collect(java.util.stream.Collectors.toSet()));assertEquals(1,json.valueToTree(merges.archive(second)).size());
        assertEquals(1,json.valueToTree(statistics.portal(scholar(first),"confirmed",0,20,null)).at("/statistics/metrics/total").asInt());assertEquals(1,json.valueToTree(statistics.portal(scholar(second),"confirmed",0,20,null)).at("/statistics/metrics/total").asInt());
        assertThrows(ApiException.class,()->claims.annotate(source.id(),new ClaimService.Annotation(firstOldBinding,1,"stale","must not change canonical note",0),first));
        String exposed=json.writeValueAsString(catalog.detail(target.id(),null))+json.writeValueAsString(merges.history(source.id(),admin))+json.writeValueAsString(merges.preview(target.id(),paper("Another public fixture "+Db.id()).id(),admin));
        for(String secret:List.of(sourceNote,targetNote,secondNote,"归并前私人标签","personalNote","personalTags")) assertFalse(exposed.contains(secret),secret.substring(0,Math.min(30,secret.length())));
        assertTrue(json.valueToTree(merges.archive(researcher())).isEmpty());assertEquals(403,assertThrows(ApiException.class,()->merges.archive(admin)).status);
    }

    @Test void oldDoiAliasesAndOldSourceRecollectionResolveWithoutCreatingNewWorkOrOverwritingCanonicalMetadata() {
        var source=paper("Source identifier fixture "+Db.id());var target=paper("Target identifier fixture "+Db.id());long before=release();String canonicalTitle=target.input().title();
        merge(source.id(),target.id());long count=db.count("SELECT COUNT(*) FROM work");
        imports.ingest(new ImportService.Batch(Db.id(),source.source(),List.of(source.input())),admin);
        imports.ingest(new ImportService.Batch(Db.id(),"AnotherSource-"+Db.id(),List.of(source.input())),admin);
        assertEquals(count,db.count("SELECT COUNT(*) FROM work"));assertEquals(target.id(),db.one("SELECT work_id FROM source_head WHERE source_name=? AND source_key=?",source.source(),source.input().sourceKey()).get("workId"));
        assertEquals(canonicalTitle,detail(target.id(),null).get("title").asText());assertEquals(target.input().doi(),detail(target.id(),null).get("doi").asText());
        var exact=search("https://doi.org/"+source.input().doi().toUpperCase(Locale.ROOT),null);assertEquals(1,exact.get("total").asInt());assertEquals(target.id(),exact.at("/items/0/id").asText());
        assertEquals(source.id(),search(source.input().doi(),before).at("/items/0/id").asText());assertEquals(target.id(),identities.byKey(ImportService.normalize(source.input(),source.source()).key()).getFirst().get("id"));
    }

    @Test void chainedMergesResolveAtEveryReleaseAndRejectCyclesOrAlreadyMergedTargets() {
        var a=paper("Chain A "+Db.id());var b=paper("Chain B "+Db.id());var c=paper("Chain C "+Db.id());long original=release();long ab=merge(a.id(),b.id());long bc=merge(b.id(),c.id());
        assertEquals(a.id(),identities.resolve(a.id(),original));assertEquals(b.id(),identities.resolve(a.id(),ab));assertEquals(c.id(),identities.resolve(a.id(),bc));assertEquals(c.id(),identities.current(a.id()));
        assertEquals(a.id(),detail(a.id(),original).get("id").asText());assertEquals(b.id(),detail(a.id(),ab).get("id").asText());assertEquals(c.id(),detail(a.id(),null).get("id").asText());
        assertEquals(c.id(),search(a.input().doi(),null).at("/items/0/id").asText());assertEquals(b.id(),search(a.input().doi(),ab).at("/items/0/id").asText());
        assertEquals(409,assertThrows(ApiException.class,()->merges.merge(request(c.id(),a.id()),admin)).status);assertEquals(409,assertThrows(ApiException.class,()->merges.merge(request(a.id(),c.id()),admin)).status);
        assertEquals(3,detail(c.id(),null).get("sources").size());
    }

    @Test void doiResolverAndReferenceLocalLinksFollowMergeOnlyAtTheChosenRelease() {
        var source=paper("Referenced source "+Db.id());var target=paper("Referenced target "+Db.id());
        var citingInput=paper("Citing merge fixture "+Db.id(),true,null,null,null);var access=Map.<String,Object>of("references",List.of(Map.of("doi",source.input().doi(),"title",source.input().title())),"referenceTotal",1,"referencesSource","Merge reference fixture","referencesEvidenceUrl","https://example.org/merge-references");
        var citing=publish(new ImportService.WorkInput(citingInput.type(),citingInput.title(),citingInput.date(),citingInput.doi(),null,null,null,citingInput.abstractText(),citingInput.venue(),citingInput.citationCount(),citingInput.citationSource(),citingInput.oaStatus(),true,citingInput.sourceKey(),citingInput.sourceUrl(),citingInput.contributors(),citingInput.institutionIds(),citingInput.fields(),Map.of("paperAccess",access)));
        long old=release();assertEquals(source.id(),detail(citing.id(),old).at("/paperAccess/references/0/local/id").asText());merge(source.id(),target.id());
        assertEquals(target.id(),json.valueToTree(papers.resolve(source.input().doi(),query("",null))).at("/local/id").asText());assertEquals(source.id(),json.valueToTree(papers.resolve(source.input().doi(),query("",old))).at("/local/id").asText());
        assertEquals(target.id(),detail(citing.id(),null).at("/paperAccess/references/0/local/id").asText());assertEquals(source.id(),detail(citing.id(),old).at("/paperAccess/references/0/local/id").asText());
    }

    @Test void incompatibleDeletedStaleAndUnauthorizedMergesDoNotPublish() {
        var source=paper("Validation source "+Db.id());var target=paper("Validation target "+Db.id());var real=publish(paper("Real fixture "+Db.id(),false,null,null,null));
        String key=Db.id();var award=new ImportService.WorkInput("AWARD","Award fixture "+key,"2026",null,key,"award_project_number","奖项体系","","",null,null,"UNKNOWN",true,key,"https://example.org/award/"+key,List.of(),List.of("I1"),List.of(),Map.of());
        imports.ingest(new ImportService.Batch(Db.id(),"MergeAwardFixture",List.of(award)),admin);String awardId=db.one("SELECT id FROM work WHERE identifier=?",key).get("id").toString();
        assertEquals(400,assertThrows(ApiException.class,()->merges.merge(request(source.id(),source.id()),admin)).status);assertEquals(400,assertThrows(ApiException.class,()->merges.merge(request(source.id(),real.id()),admin)).status);assertEquals(400,assertThrows(ApiException.class,()->merges.merge(request(source.id(),awardId),admin)).status);
        var stale=request(source.id(),target.id());lifecycle.action(source.id(),new LifecycleService.Action(Db.id(),revision(source.id()),"RETRACT","核对撤稿公告","https://example.org/retraction"),admin);
        assertEquals(409,assertThrows(ApiException.class,()->merges.merge(stale,admin)).status);lifecycle.action(source.id(),new LifecycleService.Action(Db.id(),revision(source.id()),"DELETE","核对删除依据","https://example.org/deletion"),admin);
        long release=release();assertEquals(409,assertThrows(ApiException.class,()->merges.merge(request(source.id(),target.id()),admin)).status);assertEquals(403,assertThrows(ApiException.class,()->merges.merge(request(target.id(),source.id()),researcher())).status);assertEquals(release,release());
        assertEquals(0,db.count("SELECT COUNT(*) FROM work_merge WHERE source_id=? OR target_id=?",source.id(),source.id()));
    }

    @Test void indexFailureRollsBackAllSnapshotsSourcesAliasesArchivesAndBindingsAndSameRequestCanRetry() {
        var source=paper("Rollback source "+Db.id());var target=paper("Rollback target "+Db.id());var owner=researcher();confirm(source.id(),owner,"事务故障前完整私人说明",8);long sourceRevision=revision(source.id()),targetRevision=revision(target.id()),release=release();var input=request(source.id(),target.id());
        db.update("ALTER TABLE search_document ADD CONSTRAINT merge_failure_fixture CHECK(revision<="+release+")");
        try {assertThrows(DataIntegrityViolationException.class,()->merges.merge(input,admin));}finally {db.update("ALTER TABLE search_document DROP CONSTRAINT merge_failure_fixture");}
        assertEquals(release,release());assertEquals(sourceRevision,revision(source.id()));assertEquals(targetRevision,revision(target.id()));assertEquals(source.id(),identities.current(source.id()));
        assertEquals(0,db.count("SELECT COUNT(*) FROM work_merge WHERE source_id=?",source.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM merge_outcome_archive WHERE user_id=?",owner.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM work_source_link WHERE work_id=?",target.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM work_key_alias WHERE canonical_key=?",ImportService.normalize(source.input(),source.source()).key()));
        assertEquals(1,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=? AND work_id=?",owner.id(),source.id()));assertEquals(source.id(),db.one("SELECT work_id FROM source_head WHERE source_name=? AND source_key=?",source.source(),source.input().sourceKey()).get("workId"));
        merges.merge(input,admin);long published=release();merges.merge(input,admin);assertEquals(published,release());assertEquals(1,db.count("SELECT COUNT(*) FROM work_merge WHERE source_id=?",source.id()));assertEquals(1,json.valueToTree(merges.archive(owner)).size());
        var reused=new WorkMergeService.Merge(input.requestKey(),input.sourceId(),input.targetId(),input.sourceRevision(),input.targetRevision(),"请求键不能改写含义",input.evidenceUrl());assertEquals(409,assertThrows(ApiException.class,()->merges.merge(reused,admin)).status);
    }

    @Test void competingTargetsHaveExactlyOneWinnerAndCannotSplitConfirmedContributions() throws Exception {
        var source=paper("Race source "+Db.id());var a=paper("Race target A "+Db.id());var b=paper("Race target B "+Db.id());var owner=researcher();confirm(source.id(),owner,"归并竞争下仍保留本人说明",6);
        var one=request(source.id(),a.id());var two=request(source.id(),b.id());var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            var futures=new ArrayList<Future<Integer>>();for(var input:List.of(one,two)) futures.add(pool.submit(()->{start.await();try {merges.merge(input,admin);return 200;}catch(ApiException e){return e.status;}}));start.countDown();var status=List.of(futures.get(0).get(20,TimeUnit.SECONDS),futures.get(1).get(20,TimeUnit.SECONDS));
            assertEquals(1,status.stream().filter(s->s==200).count());assertEquals(1,status.stream().filter(s->s==409).count());assertEquals(1,db.count("SELECT COUNT(*) FROM work_merge WHERE source_id=?",source.id()));
            String winner=identities.current(source.id());assertTrue(Set.of(a.id(),b.id()).contains(winner));assertEquals(1,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=? AND work_id=?",owner.id(),winner));assertEquals(1,json.valueToTree(merges.archive(owner)).size());
        }finally {pool.shutdownNow();}
    }

    @Test void httpRejectsUnauthorizedMutationAndKeepsPrivateArchivesAndHistoryObjectScoped() throws Exception {
        var source=paper("HTTP source "+Db.id());var target=paper("HTTP target "+Db.id());var owner=researcher();var unrelated=researcher();confirm(source.id(),owner,"HTTP私有说明哨兵",2);var input=request(source.id(),target.id());String ownToken=token(owner),otherToken=token(unrelated),adminToken=auth.login("admin","DemoPass2026!").get("token").toString();
        assertEquals(401,request("POST","/api/admin/work-merges",input,null).statusCode());assertEquals(403,request("POST","/api/admin/work-merges",input,ownToken).statusCode());assertEquals(403,request("GET","/api/admin/work-merges/preview?source="+source.id()+"&target="+target.id(),null,otherToken).statusCode());
        assertEquals(200,request("POST","/api/admin/work-merges",input,adminToken).statusCode());assertEquals(401,request("GET","/api/me/outcome-merge-archives",null,null).statusCode());assertEquals(403,request("GET","/api/me/outcome-merge-archives",null,adminToken).statusCode());
        var archive=request("GET","/api/me/outcome-merge-archives?userId="+unrelated.id(),null,ownToken);assertEquals(200,archive.statusCode());assertTrue(archive.body().contains("HTTP私有说明哨兵"));
        var other=request("GET","/api/me/outcome-merge-archives?userId="+owner.id(),null,otherToken);assertEquals(200,other.statusCode());assertEquals("[]",other.body());
        assertEquals(403,request("GET","/api/admin/works/"+source.id()+"/merges",null,ownToken).statusCode());var history=request("GET","/api/admin/works/"+source.id()+"/merges",null,adminToken);assertEquals(200,history.statusCode());assertFalse(history.body().contains("HTTP私有说明哨兵"));
        var publicDetail=request("GET","/api/works/"+source.id(),null,null);assertEquals(200,publicDetail.statusCode());assertEquals(target.id(),json.readTree(publicDetail.body()).get("id").asText());assertFalse(publicDetail.body().contains("HTTP私有说明哨兵"));
    }
}
