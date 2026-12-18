package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:matchreviews;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false"})
class MatchReviewIntegrationTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired ImportService imports;@Autowired GovernanceService governance;
    @Autowired CatalogService catalog;@Autowired PersonalStatisticsService statistics;@Autowired LifecycleService lifecycle;@Autowired ObjectMapper json;
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();AuthService.Actor admin;String adminToken;
    static final String PASSWORD="MatchReviewTest2026!";

    @BeforeEach void setup() {
        admin=new AuthService.Actor(db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString(),"admin","Admin","ADMIN");
        adminToken=auth.login("admin","DemoPass2026!").get("token").toString();
    }
    record Published(String id,String source,ImportService.WorkInput input) {}
    Published paper(boolean simulated,ImportService.Contributor... people) {
        String key=Db.id(),source="MatchFixture-"+Db.id();
        var input=new ImportService.WorkInput("PAPER","Weak match fixture "+key,"2026","10.5555/match-"+key,null,null,null,"Original source abstract","Match fixture journal",3,"Fixture citations","UNKNOWN",simulated,key,"https://example.org/match/"+key,List.of(people),List.of(),List.of("弱匹配验收"),Map.of(),null,100L);
        imports.ingest(new ImportService.Batch(Db.id(),source,List.of(input)),admin);
        return new Published(db.one("SELECT id FROM work WHERE doi=? AND simulated=?",input.doi(),simulated).get("id").toString(),source,input);
    }
    ImportService.Contributor person(String name,String orcid,String... affiliations) {return new ImportService.Contributor(null,name,"AUTHOR",null,orcid,List.of(affiliations));}
    String scholar(String name,boolean simulated,String orcid) {
        String id="MATCH-"+Db.id();db.update("INSERT INTO scholar(id,name,institution_id,bio,simulated) VALUES(?,?,NULL,'独立来源人物',?)",id,name,simulated);
        if(orcid!=null) db.update("INSERT INTO scholar_profile(scholar_id,orcid,source_url) VALUES(?,?,?)",id,orcid,"https://example.org/scholar/"+id);
        return id;
    }
    String institution(String name) {String id="MATCH-I-"+Db.id();db.update("INSERT INTO institution(id,name) VALUES(?,?)",id,name);return id;}
    AuthService.Actor user() {
        String name="match-user-"+Db.id().substring(0,10),id=auth.createUser(name,PASSWORD,name,"RESEARCHER");return new AuthService.Actor(id,name,name,"RESEARCHER");
    }
    long revision(String id) {return db.count("SELECT revision FROM work WHERE id=?",id);}
    long release() {return db.count("SELECT revision FROM catalog_release WHERE id=1");}
    JsonNode tree(Object value) {return json.valueToTree(value);}
    JsonNode detail(String id,Long revision) {return tree(catalog.detail(id,revision));}
    HttpResponse<String> request(String method,String path,Object body,String token) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(30)).header("Content-Type","application/json");
        if(token!=null)builder.header("Authorization","Bearer "+token);
        return http.send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    JsonNode ok(String method,String path,Object body) throws Exception {
        var response=request(method,path,body,adminToken);assertEquals(200,response.statusCode(),response.body());return json.readTree(response.body());
    }
    Map<String,Object> proposal(String kind,Published work,int position,String target,String alias) {
        return Map.of("kind",kind,"workId",work.id(),"position",position,"targetId",target,"baseRevision",revision(work.id()),"aliasText",alias,"reason","已核对独立来源及明确的署名上下文","evidenceUrl","https://example.org/match-evidence");
    }
    JsonNode create(String kind,Published work,int position,String target,String alias) throws Exception {return ok("POST","/api/admin/matches",proposal(kind,work,position,target,alias));}
    JsonNode decide(JsonNode review,String action) throws Exception {return ok("POST","/api/admin/matches/"+review.get("id").asText(),Map.of("version",review.get("version").asInt(),"action",action,"reason","逐项复核来源署名及独立目标后裁决"));}
    JsonNode review(String id) throws Exception {return ok("GET","/api/admin/matches/"+id,null);}
    String id(JsonNode review) {return review.get("id").asText();}
    String url(String value) {return URLEncoder.encode(value,StandardCharsets.UTF_8);}
    JsonNode sources(Published work,String kind) throws Exception {return ok("GET","/api/admin/matches/sources?kind="+kind+"&workId="+work.id()+"&page=0&size=100",null);}
    JsonNode candidates(String kind,String alias,String dataset) throws Exception {return ok("GET","/api/admin/matches/candidates?kind="+kind+"&alias="+url(alias)+"&dataset="+dataset+"&page=0&size=100",null);}
    Set<String> ids(JsonNode items) {var result=new HashSet<String>();items.forEach(row->result.add(row.get("id").asText()));return result;}
    String orcid(String first15) {
        int total=0;for(char c:first15.toCharArray())total=(total+c-'0')*2;int check=(12-total%11)%11;
        String full=first15+(check==10?"X":Integer.toString(check));return full.replaceAll("(.{4})(?!$)","$1-");
    }

    @Test void fastSourcePagesUseOneExtraRowAndPreserveTheDefaultCount() throws Exception {
        var work=paper(true,person("甲","","一所大学"),person("乙",""),person("丙","","二所大学"));
        String path="/api/admin/matches/sources?quick=true&workId="+work.id()+"&size=2";
        var first=ok("GET",path,null);
        var last=ok("GET",path+"&page=1",null);
        assertFalse(first.has("total"));
        assertTrue(first.get("hasMore").asBoolean());
        assertFalse(first.get("windowEnd").asBoolean());
        assertEquals(2,first.get("items").size());
        assertEquals(1,last.get("items").size());
        assertFalse(last.get("hasMore").asBoolean());
        var exact=sources(work,"PERSON");
        assertEquals(3,exact.get("total").asInt());
        assertEquals(exact.get("items").get(0),first.get("items").get(0));
        assertEquals(exact.get("items").get(1),first.get("items").get(1));
        assertEquals(exact.get("items").get(2),last.get("items").get(0));
        var units=ok("GET",path+"&kind=INSTITUTION",null);
        assertEquals(2,units.get("items").size());
        assertFalse(units.get("hasMore").asBoolean());
        assertEquals("二所大学",units.get("items").get(1).get("unmatchedAffiliations").get(0).asText());
        assertEquals(0,ok("GET",path+"&page=2",null).get("items").size());
        assertEquals(400,request("GET",path+"&page=5000",null,adminToken).statusCode());
        assertEquals(401,request("GET",path,null,null).statusCode());
    }

    @Test void ambiguousNameCandidatesKeepIndependentIdsWithoutChangingSourceOrAuthorizations() throws Exception {
        String name="同名候选"+Db.id().substring(0,8),one=scholar(name,true,null),two=scholar(name,true,null),real=scholar(name,false,null);
        var work=paper(true,person(name,"","未核验来源单位"));long old=release();
        var candidate=candidates("PERSON",name,"demo");assertTrue(ids(candidate.get("items")).containsAll(Set.of(one,two)));assertFalse(ids(candidate.get("items")).contains(real));
        assertEquals(1,sources(work,"PERSON").get("total").asInt());assertTrue(detail(work.id(),null).at("/contributors/0/scholarId").isNull());
        assertEquals(old,release());assertEquals(0,db.count("SELECT COUNT(*) FROM match_review WHERE work_id=?",work.id()));
        assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",work.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM portal_binding WHERE scholar_id IN (?,?)",one,two));
    }

    @Test void personAdoptionChangesOnlyChosenPositionPreservesOriginalEvidenceAndDoesNotGrantContribution() throws Exception {
        String name="人物署名"+Db.id().substring(0,8),target=scholar(name,true,null);
        var work=paper(true,person(name,"","原始机构甲","原始机构乙"),person(name,"","不同历史机构"));long old=release();
        var original=db.rows("SELECT id,work_id,checksum,raw_json FROM source_record WHERE work_id=?",work.id());
        var before=detail(work.id(),old).at("/contributors/0");var review=create("PERSON",work,1,target,name);assertEquals("OPEN",review.get("state").asText());
        decide(review,"ADOPT");var current=detail(work.id(),null);var chosen=current.at("/contributors/0");
        assertEquals(target,chosen.get("scholarId").asText());assertTrue(current.at("/contributors/1/scholarId").isNull());
        for(String field:List.of("name","role","institutionId","orcid","rawAffiliationsJson"))assertEquals(before.get(field),chosen.get(field),field);
        assertTrue(detail(work.id(),old).at("/contributors/0/scholarId").isNull());assertEquals(1,sources(work,"PERSON").get("total").asInt());
        assertEquals(original,db.rows("SELECT id,work_id,checksum,raw_json FROM source_record WHERE work_id=? AND source_name=?",work.id(),work.source()));
        assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",work.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM portal_binding WHERE scholar_id=?",target));
        assertEquals(0,tree(statistics.portal(target,"confirmed",0,20,null)).at("/statistics/metrics/total").asInt());
        assertEquals(1,tree(statistics.portal(target,"candidates",0,20,null)).at("/works/total").asInt());
        assertEquals(1,db.count("SELECT COUNT(*) FROM work WHERE id=? AND metadata_locked=TRUE",work.id()));
        imports.ingest(new ImportService.Batch(Db.id(),work.source(),List.of(work.input())),admin);
        assertEquals(target,detail(work.id(),null).at("/contributors/0/scholarId").asText());
        assertEquals("ADOPTED",review(id(review)).get("state").asText());
        assertEquals(2,db.count("SELECT COUNT(*) FROM match_review_event WHERE review_id=?",id(review)));
    }

    @Test void eachRawAffiliationMapsSeparatelyRetainsRemainderAndConfirmedAliasOnlySuggestsFutureTargets() throws Exception {
        String personName="多机构贡献者"+Db.id().substring(0,8),target=scholar(personName,true,null),rawOne=" 来源旧机构 Ａ甲 "+Db.id()+" ",rawTwo="来源旧机构乙"+Db.id();
        String normalizedAlias=InstitutionService.key(rawOne);
        String first=institution("规范机构甲"+Db.id()),second=institution("规范机构乙"+Db.id());
        var work=paper(true,new ImportService.Contributor(target,personName,"AUTHOR",null,"",List.of(rawOne,rawTwo)));long old=release();
        decide(create("INSTITUTION",work,1,first,normalizedAlias),"ADOPT");var incomplete=sources(work,"INSTITUTION").at("/items/0");
        assertEquals(1,incomplete.get("affiliationMatches").size());assertEquals(List.of(rawTwo),json.readValue(incomplete.get("unmatchedAffiliations").toString(),List.class));
        assertEquals(rawOne,incomplete.at("/affiliationMatches/0/sourceText").asText());
        assertEquals(rawOne,db.one("SELECT source_text FROM contributor_affiliation WHERE work_id=? AND position=1 AND institution_id=?",work.id(),first).get("sourceText"));
        decide(create("INSTITUTION",work,1,second,rawTwo),"ADOPT");var current=detail(work.id(),null);
        assertEquals(2,current.at("/contributors/0/affiliationMatches").size());assertEquals(first,current.at("/contributors/0/institutionId").asText());
        assertEquals(Set.of(first,second),ids(current.get("institutions")));assertEquals(List.of(rawOne,rawTwo),json.readValue(current.at("/contributors/0/rawAffiliationsJson").asText(),List.class));
        assertEquals(0,detail(work.id(),old).at("/contributors/0/affiliationMatches").size());assertEquals(0,sources(work,"INSTITUTION").at("/items/0/unmatchedAffiliations").size());
        assertNull(db.one("SELECT institution_id FROM scholar WHERE id=?",target).get("institutionId"));
        for(String institution:List.of(first,second)) assertEquals(1,((Number)catalog.search(catalog.query("","",target,institution,"",null,null,"demo","year",0,20,null)).get("total")).intValue());
        var future=paper(true,person("另一个人","",rawOne));assertEquals(0,detail(future.id(),null).at("/contributors/0/affiliationMatches").size());assertTrue(detail(future.id(),null).at("/contributors/0/institutionId").isNull());
        var suggested=candidates("INSTITUTION",rawOne,"demo");assertTrue(ids(suggested.get("items")).contains(first));
        assertEquals(1,db.count("SELECT COUNT(*) FROM entity_alias WHERE kind='INSTITUTION' AND target_id=? AND alias_text=?",first,normalizedAlias));
        assertEquals(400,request("POST","/api/admin/matches",proposal("INSTITUTION",work,1,second,"不存在于该署名的机构原文"),adminToken).statusCode());
        assertEquals(409,request("POST","/api/admin/matches",proposal("INSTITUTION",work,1,second,rawOne),adminToken).statusCode());
    }

    @Test void importingAffiliationMappingsRejectsInventedSourcesDuplicateAssertionsAndMissingInstitutions() {
        String institution=institution("映射校验机构"+Db.id());long old=release();
        var fabricated=new ImportService.Contributor(null,"映射校验人","AUTHOR",null,"",List.of("实际来源"),List.of(new ImportService.AffiliationMatch("编造来源",institution)));
        assertEquals(400,assertThrows(ApiException.class,()->paper(true,fabricated)).status);
        var duplicate=new ImportService.Contributor(null,"映射校验人","AUTHOR",null,"",List.of("实际来源"),List.of(new ImportService.AffiliationMatch("实际来源",institution),new ImportService.AffiliationMatch("实 际 来 源",institution)));
        assertEquals(400,assertThrows(ApiException.class,()->paper(true,duplicate)).status);
        var missing=new ImportService.Contributor(null,"映射校验人","AUTHOR",null,"",List.of("实际来源"),List.of(new ImportService.AffiliationMatch("实际来源","NO-"+Db.id())));
        assertEquals(400,assertThrows(ApiException.class,()->paper(true,missing)).status);assertEquals(old,release());
    }

    @Test void mergeKeepsEveryAffiliationMappingAndConflictingAssertionsRemainSeparateContributions() throws Exception {
        String name="归并机构贡献者"+Db.id().substring(0,8),person=scholar(name,true,null),first=institution("归并机构甲"+Db.id()),second=institution("归并机构乙"+Db.id());
        String rawOne="归并原文甲",rawTwo="归并原文乙";
        var source=paper(true,new ImportService.Contributor(person,name,"AUTHOR",first,"",List.of(rawOne),List.of(new ImportService.AffiliationMatch(rawOne,first))));
        var target=paper(true,new ImportService.Contributor(person,name,"AUTHOR",first,"",List.of(rawTwo),List.of(new ImportService.AffiliationMatch(rawTwo,second))));long old=release();
        ok("POST","/api/admin/work-merges",Map.of("requestKey",Db.id(),"sourceId",source.id(),"targetId",target.id(),"sourceRevision",revision(source.id()),"targetRevision",revision(target.id()),"reason","核验同一人物并保留双边历史机构原文","evidenceUrl","https://example.org/mapped-merge"));
        var current=detail(target.id(),null);assertEquals(1,current.get("contributors").size());assertEquals(2,current.at("/contributors/0/affiliationMatches").size());
        assertEquals(Set.of(rawOne,rawTwo),new HashSet<>(json.readValue(current.at("/contributors/0/rawAffiliationsJson").asText(),List.class)));
        assertEquals(1,detail(target.id(),old).at("/contributors/0/affiliationMatches").size());assertEquals(Set.of(first,second),ids(current.get("institutions")));
        var conflict=paper(true,new ImportService.Contributor(person,name,"AUTHOR",first,"",List.of(rawOne),List.of(new ImportService.AffiliationMatch(rawOne,second))));
        ok("POST","/api/admin/work-merges",Map.of("requestKey",Db.id(),"sourceId",conflict.id(),"targetId",target.id(),"sourceRevision",revision(conflict.id()),"targetRevision",revision(target.id()),"reason","保留同名机构原文的两条冲突断言供后续核验","evidenceUrl","https://example.org/mapped-conflict"));
        assertEquals(2,detail(target.id(),null).get("contributors").size());assertEquals(3,db.count("SELECT COUNT(*) FROM contributor_affiliation WHERE work_id=?",target.id()));
    }

    @Test void keepAndRejectKeepCatalogUnchangedAndPersistDistinctDecisionsWithoutConfirmingAliases() throws Exception {
        String name="保留驳回人物"+Db.id().substring(0,8),one=scholar(name,true,null),two=scholar(name,true,null);var work=paper(true,person(name,""));
        var keep=create("PERSON",work,1,one,name);var reject=create("PERSON",work,1,two,name);long old=release();
        decide(keep,"KEEP");decide(reject,"REJECT");assertEquals(old,release());assertTrue(detail(work.id(),null).at("/contributors/0/scholarId").isNull());
        assertEquals("KEPT",review(id(keep)).get("state").asText());assertEquals("REJECTED",review(id(reject)).get("state").asText());
        assertEquals(0,db.count("SELECT COUNT(*) FROM entity_alias WHERE kind='PERSON' AND target_id IN (?,?)",one,two));
        for(var review:List.of(keep,reject)) {
            var body=Map.of("version",0,"action","ADOPT","reason","旧版本不能重做终审");assertEquals(409,request("POST","/api/admin/matches/"+id(review),body,adminToken).statusCode());
            assertEquals(2,db.count("SELECT COUNT(*) FROM match_review_event WHERE review_id=?",id(review)));
        }
    }

    @Test void staleSourceAndChangedTargetRequireExplicitRefreshBeforeAdoption() throws Exception {
        String name="版本核验人物"+Db.id().substring(0,8),target=scholar(name,true,null);var work=paper(true,person(name,"","来源机构"));var review=create("PERSON",work,1,target,name);
        governance.revise(work.id(),new GovernanceService.Revision(revision(work.id()),governance.document(work.id()),"新来源上下文重新发布","https://example.org/changed",true),admin);
        assertEquals(409,request("POST","/api/admin/matches/"+id(review),Map.of("version",0,"action","ADOPT","reason","旧成果版本不能直接采纳"),adminToken).statusCode());
        var refreshed=ok("POST","/api/admin/matches/"+id(review)+"/refresh",Map.of("version",0,"baseRevision",revision(work.id()),"reason","已逐项核对最新成果上下文"));
        assertEquals(1,refreshed.get("version").asInt());assertEquals(revision(work.id()),refreshed.get("baseRevision").asLong());
        db.update("UPDATE scholar SET name=? WHERE id=?",name+" 已更正",target);
        assertEquals(409,request("POST","/api/admin/matches/"+id(review),Map.of("version",1,"action","ADOPT","reason","目标资料已变化，需要再次核对"),adminToken).statusCode());
        refreshed=ok("POST","/api/admin/matches/"+id(review)+"/refresh",Map.of("version",1,"baseRevision",revision(work.id()),"reason","核对目标最新公开资料和姓名更正依据"));
        decide(refreshed,"ADOPT");assertEquals(target,detail(work.id(),null).at("/contributors/0/scholarId").asText());
        assertEquals(4,db.count("SELECT COUNT(*) FROM match_review_event WHERE review_id=?",id(review)));
    }

    @Test void institutionWebsiteAndRorChangesRequireExplicitReviewRefreshEvenWhenIdAndNameStayTheSame() throws Exception {
        String target=institution("机构资料版本核验"+Db.id()),raw="来源历史单位"+Db.id();
        db.update("INSERT INTO institution_profile(institution_id,english_name,country,website,website_domain,email_domain,ror_id) VALUES(?,?,?,?,?,?,?)",target,"Original institution","中国","https://example.org/original-institution","example.org","example.org","000000001");
        var work=paper(true,person("历史署名人","",raw));var review=create("INSTITUTION",work,1,target,raw);long old=release();
        assertEquals("https://example.org/original-institution",review.at("/basis/target/website").asText());
        db.update("UPDATE institution_profile SET website=? WHERE institution_id=?","https://example.org/changed-institution",target);
        assertEquals(409,request("POST","/api/admin/matches/"+id(review),Map.of("version",0,"action","ADOPT","reason","官网变化后必须重新比较候选资料"),adminToken).statusCode());
        assertEquals(old,release());assertEquals(0,db.count("SELECT COUNT(*) FROM contributor_affiliation WHERE work_id=?",work.id()));
        var refreshed=ok("POST","/api/admin/matches/"+id(review)+"/refresh",Map.of("version",0,"baseRevision",revision(work.id()),"reason","核对变动后的官网与历史署名关系"));
        assertEquals("https://example.org/changed-institution",refreshed.at("/basis/target/website").asText());
        db.update("UPDATE institution_profile SET ror_id=? WHERE institution_id=?","000000002",target);
        assertEquals(409,request("POST","/api/admin/matches/"+id(review),Map.of("version",1,"action","ADOPT","reason","强标识变化后必须再次核验"),adminToken).statusCode());
        assertEquals(old,release());assertEquals(0,db.count("SELECT COUNT(*) FROM entity_alias WHERE kind='INSTITUTION' AND target_id=?",target));
        refreshed=ok("POST","/api/admin/matches/"+id(review)+"/refresh",Map.of("version",1,"baseRevision",revision(work.id()),"reason","已核对更正后的机构强标识"));
        assertEquals("000000002",refreshed.at("/basis/target/rorId").asText());decide(refreshed,"ADOPT");
        assertEquals(target,detail(work.id(),null).at("/contributors/0/affiliationMatches/0/institutionId").asText());
        var history=review(id(review));assertEquals(4,history.get("events").size());
        assertEquals("https://example.org/original-institution",history.at("/events/0/basis/target/website").asText());
        assertEquals("000000001",history.at("/events/0/basis/target/rorId").asText());
    }

    @Test void mismatchedOrcidDatasetNonexistentTargetsAndFabricatedSourceAliasesCannotBeAdopted() throws Exception {
        String name="标识冲突人物"+Db.id().substring(0,8),sourceOrcid=orcid("000000000000001"),differentOrcid=orcid("000000000000002");
        String conflict=scholar(name,true,differentOrcid),real=scholar(name,false,sourceOrcid),correct=scholar(name,true,sourceOrcid);var work=paper(true,person(name,sourceOrcid,"来源单位"));
        assertEquals(409,request("POST","/api/admin/matches",proposal("PERSON",work,1,conflict,name),adminToken).statusCode());
        assertEquals(400,request("POST","/api/admin/matches",proposal("PERSON",work,1,real,name),adminToken).statusCode());
        assertEquals(404,request("POST","/api/admin/matches",proposal("PERSON",work,1,"NO-"+Db.id(),name),adminToken).statusCode());
        assertEquals(400,request("POST","/api/admin/matches",proposal("PERSON",work,1,correct,"并非本条贡献的姓名"),adminToken).statusCode());
        assertEquals(404,request("POST","/api/admin/matches",proposal("PERSON",work,99,correct,name),adminToken).statusCode());
        decide(create("PERSON",work,1,correct,name),"ADOPT");assertEquals(sourceOrcid,detail(work.id(),null).at("/contributors/0/orcid").asText());
    }

    @Test void deletedOrMergedSourcesCannotBeReviewedAsCurrentRecords() throws Exception {
        String name="失效上下文"+Db.id().substring(0,8),target=scholar(name,true,null);var deleted=paper(true,person(name,""));var review=create("PERSON",deleted,1,target,name);
        lifecycle.action(deleted.id(),new LifecycleService.Action(Db.id(),revision(deleted.id()),"DELETE","已核实删除来源","https://example.org/delete"),admin);
        assertEquals(409,request("POST","/api/admin/matches/"+id(review),Map.of("version",0,"action","ADOPT","reason","已删除成果不再采纳"),adminToken).statusCode());
        assertEquals(409,request("POST","/api/admin/matches",proposal("PERSON",deleted,1,target,name),adminToken).statusCode());
        var source=paper(true,person(name,""));var destination=paper(true,person("规范记录的署名",""));
        var mergedReview=create("PERSON",source,1,target,name);
        var merge=Map.of("requestKey",Db.id(),"sourceId",source.id(),"targetId",destination.id(),"sourceRevision",revision(source.id()),"targetRevision",revision(destination.id()),"reason","已核对重复来源并人工归并","evidenceUrl","https://example.org/merge");
        ok("POST","/api/admin/work-merges",merge);
        assertEquals(409,request("POST","/api/admin/matches/"+id(mergedReview),Map.of("version",0,"action","ADOPT","reason","已归并的贡献位置不允许再按原位置采纳"),adminToken).statusCode());
        assertEquals(0,sources(source,"PERSON").get("total").asInt());
    }

    @Test void competingReviewTargetsHaveOneWinnerAndNeverPublishTwoBindings() throws Exception {
        String name="并发同名人物"+Db.id().substring(0,8),one=scholar(name,true,null),two=scholar(name,true,null);var work=paper(true,person(name,""));
        var a=create("PERSON",work,1,one,name);var b=create("PERSON",work,1,two,name);long old=release();var start=new CountDownLatch(1);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs=new ArrayList<Future<Integer>>();for(var review:List.of(a,b))jobs.add(pool.submit(()->{start.await();return request("POST","/api/admin/matches/"+id(review),Map.of("version",0,"action","ADOPT","reason","并发核验选择独立目标"),adminToken).statusCode();}));
            start.countDown();var statuses=List.of(jobs.get(0).get(30,TimeUnit.SECONDS),jobs.get(1).get(30,TimeUnit.SECONDS));
            assertEquals(1,statuses.stream().filter(s->s==200).count());assertEquals(1,statuses.stream().filter(s->s==409).count());
        }
        assertEquals(old+1,release());assertTrue(Set.of(one,two).contains(detail(work.id(),null).at("/contributors/0/scholarId").asText()));
        assertEquals(1,db.count("SELECT COUNT(*) FROM match_review WHERE work_id=? AND state='ADOPTED'",work.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",work.id()));
    }

    @Test void failedIndexPublicationRollsBackReviewAliasRelationEvidenceAndPointerAndRetryPublishesOnce() throws Exception {
        String name="回滚人物"+Db.id().substring(0,8),target=scholar(name,true,null);var work=paper(true,person(name,"","回滚机构原文"));var review=create("PERSON",work,1,target,name);
        long old=release(),oldSourceCount=db.count("SELECT COUNT(*) FROM source_record WHERE work_id=?",work.id()),oldRevision=revision(work.id());
        var action=Map.of("version",0,"action","ADOPT","reason","事务失败后原请求应能够重试一次");
        db.update("ALTER TABLE search_document ADD CONSTRAINT match_failure_fixture CHECK(revision<="+old+")");
        try {var failed=request("POST","/api/admin/matches/"+id(review),action,adminToken);assertEquals(409,failed.statusCode());assertEquals("CONSTRAINT_CONFLICT",json.readTree(failed.body()).get("code").asText());}
        finally {db.update("ALTER TABLE search_document DROP CONSTRAINT match_failure_fixture");}
        assertEquals(old,release());assertEquals(oldRevision,revision(work.id()));assertEquals("OPEN",review(id(review)).get("state").asText());assertTrue(detail(work.id(),null).at("/contributors/0/scholarId").isNull());
        assertEquals(0,db.count("SELECT COUNT(*) FROM entity_alias WHERE kind='PERSON' AND target_id=?",target));assertEquals(1,db.count("SELECT COUNT(*) FROM match_review_event WHERE review_id=?",id(review)));
        assertEquals(oldSourceCount,db.count("SELECT COUNT(*) FROM source_record WHERE work_id=?",work.id()));assertEquals(0,db.count("SELECT COUNT(*) FROM governance_change WHERE work_id=?",work.id()));
        ok("POST","/api/admin/matches/"+id(review),action);assertEquals(old+1,release());assertEquals(2,db.count("SELECT COUNT(*) FROM match_review_event WHERE review_id=?",id(review)));
        assertEquals(200,request("POST","/api/admin/matches/"+id(review),action,adminToken).statusCode());assertEquals(old+1,release());assertEquals(2,db.count("SELECT COUNT(*) FROM match_review_event WHERE review_id=?",id(review)));
    }

    @Test void httpBoundaryRejectsGuestsResearchersInvalidPagesAndMissingEvidence() throws Exception {
        String name="权限人物"+Db.id().substring(0,8),target=scholar(name,true,null);var work=paper(true,person(name,""));var user=user();String token=auth.login(user.username(),PASSWORD).get("token").toString();
        var body=proposal("PERSON",work,1,target,name);
        for(String path:List.of("/api/admin/matches","/api/admin/matches/sources?kind=PERSON","/api/admin/matches/candidates?kind=PERSON&alias="+url(name)+"&dataset=demo")) {
            assertEquals(401,request("GET",path,null,null).statusCode());assertEquals(403,request("GET",path,null,token).statusCode());
        }
        assertEquals(401,request("POST","/api/admin/matches",body,null).statusCode());assertEquals(403,request("POST","/api/admin/matches",body,token).statusCode());
        for(String path:List.of("/api/admin/matches?page=-1","/api/admin/matches?size=101","/api/admin/matches/sources?kind=UNKNOWN","/api/admin/matches/candidates?kind=PERSON&dataset=unknown"))assertEquals(400,request("GET",path,null,adminToken).statusCode(),path);
        var incomplete=new HashMap<>(body);incomplete.put("reason","");assertEquals(400,request("POST","/api/admin/matches",incomplete,adminToken).statusCode());
        incomplete.put("reason","缺少来源地址");incomplete.put("evidenceUrl","file:///private-evidence");assertEquals(400,request("POST","/api/admin/matches",incomplete,adminToken).statusCode());
    }
}
