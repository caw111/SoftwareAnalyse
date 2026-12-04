package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:personalstats;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false"})
class PersonalStatisticsTest {
    @Autowired Db db;@Autowired AuthService auth;@Autowired ImportService imports;@Autowired ClaimService claims;
    @Autowired CatalogService catalog;@Autowired PersonalStatisticsService statistics;@Autowired ObjectMapper json;@Autowired GovernanceService governance;
    @Autowired StatisticsTaskService tasks;@Autowired StatisticsTaskRunner runner;
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();AuthService.Actor owner,admin;String scholar;
    @BeforeEach void setup() {
        String id=auth.createUser("stats-"+Db.id().substring(0,10),"PersonalStats2026!","同名学者","RESEARCHER");owner=new AuthService.Actor(id,"test","同名学者","RESEARCHER");
        var a=db.one("SELECT id FROM app_user WHERE username='admin'");admin=new AuthService.Actor(a.get("id").toString(),"admin","Admin","ADMIN");
        scholar="STAT-"+Db.id();db.update("INSERT INTO scholar VALUES(?,?,'I1',?,TRUE)",scholar,"同名学者","公开简介");db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",id,scholar);
    }
    ImportService.WorkInput paper(String key,String person,Integer citations,boolean simulated) {
        return new ImportService.WorkInput("PAPER","Statistics fixture "+key,"2026", "10.5555/stats-"+key,null,null,null,"Statistics abstract","Journal",citations,citations==null?null:"CitationFixture","UNKNOWN",simulated,key,"https://example.org/stats/"+key,
            person==null?List.of():List.of(new ImportService.Contributor(person,"同名学者","AUTHOR","I1")),List.of("I1"),List.of("统计验收"),Map.of());
    }
    String publish(ImportService.WorkInput input) {imports.ingest(new ImportService.Batch(Db.id(),"PersonalStatsFixture",List.of(input)),admin);return db.one("SELECT id FROM work WHERE doi=? AND simulated=?",input.doi(),input.simulated()).get("id").toString();}
    Map<String,Object> action(Map<String,Object> claim,String command,AuthService.Actor actor) {return claims.action(claim.get("id").toString(),new ClaimService.Action(((Number)claim.get("version")).intValue(),command,"核对独立人员和贡献的公开证据",null),actor);}
    void confirm(String work) {action(action(action(claims.create(new ClaimService.Create("OUTCOME",work,"仅本人和审核员可读的私有证明","AUTHOR"),owner),"SUBMIT",owner),"TAKE",admin),"APPROVE",admin);}
    JsonNode portal(String section) {return json.valueToTree(statistics.portal(scholar,section,0,20,null));}
    HttpResponse<String> get(String path,String token) throws Exception {var b=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path));if(token!=null)b.header("Authorization","Bearer "+token);return http.send(b.GET().build(),HttpResponse.BodyHandlers.ofString());}
    String token(AuthService.Actor user) {return auth.login(db.one("SELECT username FROM app_user WHERE id=?",user.id()).get("username").toString(),"PersonalStats2026!").get("token").toString();}

    @Test void candidatesAndConfirmedAreDisjointAndConfirmationDoesNotChangeCatalogTotal() {
        String candidate=publish(paper(Db.id(),scholar,7,true));String confirmedWithoutSignature=publish(paper(Db.id(),null,null,true));
        long total=((Number)catalog.search(catalog.query("","","","","",null,null,"demo","year",0,20,null)).get("total")).longValue();
        assertEquals(1,portal("candidates").get("candidateTotal").asInt());assertEquals(0,portal("confirmed").at("/statistics/metrics/total").asInt());
        confirm(candidate);confirm(confirmedWithoutSignature);
        var data=portal("confirmed");assertEquals(2,data.at("/works/total").asInt());assertEquals(0,data.get("candidateTotal").asInt());assertEquals(2,data.at("/statistics/metrics/papers").asInt());assertEquals(1,data.at("/statistics/metrics/citationKnown").asInt());assertEquals(7,data.at("/statistics/citations/0/count").asInt());
        assertEquals(total,catalog.search(catalog.query("","","","","",null,null,"demo","year",0,20,null)).get("total"));
        var binding=db.one("SELECT binding_id FROM outcome_binding WHERE user_id=? AND work_id=?",owner.id(),candidate);
        claims.annotate(candidate,new ClaimService.Annotation(((Number)binding.get("bindingId")).longValue(),0,"秘密标签","私有说明哨兵",1),owner);
        String exposed=json.writeValueAsString(portal("confirmed"));for(String secret:List.of("私有说明哨兵","秘密标签","私有证明","personalNote","userId","passwordHash")) assertFalse(exposed.contains(secret),secret);
    }
    @Test void approvedRevocationImmediatelyUpdatesPublicAndPrivateStatistics() {
        String work=publish(paper(Db.id(),scholar,0,true));confirm(work);
        assertEquals(1,portal("confirmed").at("/statistics/metrics/total").asInt());
        var revoke=claims.create(new ClaimService.Create("REVOKE",work,"本人申请撤销此项关联","AUTHOR"),owner);action(action(action(revoke,"SUBMIT",owner),"TAKE",admin),"APPROVE",admin);
        assertEquals(0,portal("confirmed").at("/statistics/metrics/total").asInt());assertEquals(1,portal("candidates").at("/works/total").asInt());
        var mine=json.valueToTree(statistics.mine(owner,"demo"));assertEquals(0,mine.at("/outcomes/metrics/total").asInt());assertEquals(2,mine.get("applicationTotal").asInt());
    }
    @Test void invalidAuthorizationAndSameNameDoNotCreateEffectiveConfirmation() {
        String work=publish(paper(Db.id(),scholar,2,true));confirm(work);
        db.update("UPDATE app_user SET role='USER' WHERE id=?",owner.id());assertEquals(0,portal("confirmed").at("/works/total").asInt());assertEquals(1,portal("candidates").at("/works/total").asInt());
        db.update("UPDATE app_user SET role='RESEARCHER' WHERE id=?",owner.id());db.update("DELETE FROM portal_binding WHERE user_id=?",owner.id());assertEquals(0,portal("confirmed").at("/works/total").asInt());
        String other="STAT-"+Db.id();db.update("INSERT INTO scholar VALUES(?,?,'I1','',TRUE)",other,"同名学者");db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",owner.id(),other);
        assertEquals(0,json.valueToTree(statistics.portal(other,"confirmed",0,20,null)).at("/works/total").asInt());assertEquals(0,portal("confirmed").at("/works/total").asInt());
    }
    @Test void privateEndpointUsesAuthenticatedObjectAndOrdinaryUsersOnlySeeOwnApplications() throws Exception {
        String work=publish(paper(Db.id(),scholar,1,true));confirm(work);String ownerToken=token(owner);
        var mine=get("/api/me/statistics?dataset=demo&userId=someone-else",ownerToken);assertEquals(200,mine.statusCode());assertEquals(1,json.readTree(mine.body()).get("applicationTotal").asInt());
        String otherId=auth.createUser("stats-other-"+Db.id().substring(0,8),"PersonalStats2026!","Other","USER");var other=new AuthService.Actor(otherId,"other","Other","USER");
        var otherData=json.readTree(get("/api/me/statistics?dataset=demo&userId="+owner.id(),token(other)).body());assertEquals(0,otherData.get("applicationTotal").asInt());assertEquals(0,otherData.at("/outcomes/metrics/total").asInt());
        assertEquals(401,get("/api/me/statistics",null).statusCode());
        String adminToken=auth.login("admin","DemoPass2026!").get("token").toString();assertEquals(403,get("/api/me/statistics",adminToken).statusCode());
        assertEquals(400,get("/api/me/statistics?dataset=all",ownerToken).statusCode());
    }
    @Test void portalPaginationValidationAndOldReleaseUseIndependentIds() throws Exception {
        var batch=new ArrayList<ImportService.WorkInput>();for(int i=0;i<23;i++) batch.add(paper(Db.id(),scholar,null,true));imports.ingest(new ImportService.Batch(Db.id(),"PersonalStatsFixture",batch),admin);
        var first=portal("candidates");assertEquals(23,first.at("/works/total").asInt());assertEquals(20,first.at("/works/items").size());long revision=first.at("/works/revision").asLong();
        var last=json.valueToTree(statistics.portal(scholar,"candidates",1,20,revision));assertEquals(3,last.at("/works/items").size());
        String id=first.at("/works/items/0/id").asText();var input=governance.document(id);var edited=new ImportService.WorkInput(input.type(),"Revised public title",input.date(),input.doi(),input.identifier(),input.identifierType(),input.authority(),input.abstractText(),input.venue(),input.citationCount(),input.citationSource(),input.oaStatus(),input.simulated(),input.sourceKey(),input.sourceUrl(),input.contributors(),input.institutionIds(),input.fields(),input.details());
        governance.revise(id,new GovernanceService.Revision(((Number)catalog.detail(id,null).get("contentRevision")).longValue(),edited,"核对来源更新题名","https://example.org/revision",true),admin);
        assertEquals(first.at("/works/items/0/title").asText(),json.valueToTree(statistics.portal(scholar,"candidates",0,20,revision)).at("/works/items/0/title").asText());
        assertEquals(200,get("/api/scholars/"+scholar+"/portal",null).statusCode());
        for(String query:List.of("section=all","page=-1","size=101","revision=999999999")) assertTrue(Set.of(400,410).contains(get("/api/scholars/"+scholar+"/portal?"+query,null).statusCode()));
        assertEquals(404,get("/api/scholars/missing-person/portal",null).statusCode());
    }
    @Test void realAndSimulatedDataAreSeparatedAndUnboundResearcherHasEmptyOutcomes() {
        String real=publish(paper(Db.id(),null,null,false));String demo=publish(paper(Db.id(),scholar,0,true));confirm(real);confirm(demo);
        assertEquals(1,portal("confirmed").at("/works/total").asInt());assertTrue(portal("confirmed").at("/works/items/0/simulated").asBoolean());
        assertEquals(1,json.valueToTree(statistics.mine(owner,"real")).at("/outcomes/metrics/total").asInt());
        assertEquals(0,json.valueToTree(statistics.mine(owner,"real")).at("/outcomes/metrics/citationKnown").asInt());
        db.update("DELETE FROM portal_binding WHERE user_id=?",owner.id());assertEquals(0,json.valueToTree(statistics.mine(owner,"demo")).at("/outcomes/metrics/total").asInt());
    }
    @Test void twoCoauthorsEachCountTheWorkWhilePublicCatalogStillCountsItOnce() {
        String work=publish(paper(Db.id(),scholar,4,true));confirm(work);
        String otherId=auth.createUser("stats-coauthor-"+Db.id().substring(0,8),"PersonalStats2026!","同名学者","RESEARCHER"),otherScholar="STAT-"+Db.id();
        db.update("INSERT INTO scholar VALUES(?,?,'I1','',TRUE)",otherScholar,"同名学者");db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)",otherId,otherScholar);
        var other=new AuthService.Actor(otherId,"other","同名学者","RESEARCHER");var claim=claims.create(new ClaimService.Create("OUTCOME",work,"另一位合著者单独确认的私有依据","AUTHOR"),other);action(action(action(claim,"SUBMIT",other),"TAKE",admin),"APPROVE",admin);
        assertEquals(1,portal("confirmed").at("/statistics/metrics/total").asInt());assertEquals(1,json.valueToTree(statistics.portal(otherScholar,"confirmed",0,20,null)).at("/statistics/metrics/total").asInt());
        var parameters=new org.springframework.util.LinkedMultiValueMap<String,String>();
        parameters.add("q",db.one("SELECT doi FROM work WHERE id=?",work).get("doi").toString());parameters.add("dataset","demo");
        var scope=catalog.requestQuery(parameters);
        assertEquals(1L,catalog.search(scope).get("total"));
        String snapshot=tasks.create(admin,parameters).get("id").toString();
        assertTrue(runner.executeOne());
        var before=json.valueToTree(catalog.stats(scope));
        assertEquals(1,before.at("/metrics/total").asInt());
        var revoke=claims.create(new ClaimService.Create("REVOKE",work,"撤销本人对共享成果的确认","AUTHOR"),owner);
        action(action(action(revoke,"SUBMIT",owner),"TAKE",admin),"APPROVE",admin);
        assertEquals(0,portal("confirmed").at("/statistics/metrics/total").asInt());
        assertEquals(0,json.valueToTree(statistics.mine(owner,"demo")).at("/outcomes/metrics/total").asInt());
        assertEquals(1,json.valueToTree(statistics.portal(otherScholar,"confirmed",0,20,null)).at("/statistics/metrics/total").asInt());
        assertEquals(before,json.valueToTree(catalog.stats(scope)));
        assertEquals(false,tasks.detail(admin,snapshot).get("stale"));
    }
    @Test void fourBusinessTypesAndUnknownYearRemainSeparateAndUnknownCitationIsNotZero() {
        confirm(publish(paper(Db.id(),scholar,null,true)));
        for(String type:List.of("PATENT","PROJECT","AWARD")) {
            String key=Db.id(),role=type.equals("PATENT")?"INVENTOR":type.equals("PROJECT")?"PI":"AWARDEE";
            var input=new ImportService.WorkInput(type,"四类型确认统计 "+key,null,null,key,type.equals("PATENT")?"application_number":"source_record","验收体系","","",null,null,"UNKNOWN",true,key,"https://example.org/types/"+key,List.of(new ImportService.Contributor(scholar,"同名学者",role,"I1")),List.of("I1"),List.of(),type.equals("PATENT")?Map.of("grantEvidence","https://example.org/grant/"+key):Map.of());
            imports.ingest(new ImportService.Batch(Db.id(),"PersonalTypes",List.of(input)),admin);String work=db.one("SELECT id FROM work WHERE identifier=?",key).get("id").toString();
            var claim=claims.create(new ClaimService.Create("OUTCOME",work,"类型贡献独立核验",role),owner);action(action(action(claim,"SUBMIT",owner),"TAKE",admin),"APPROVE",admin);
        }
        var data=portal("confirmed");assertEquals(4,data.at("/statistics/metrics/total").asInt());assertEquals(4,data.at("/statistics/types").size());assertEquals(0,data.at("/statistics/metrics/citationKnown").asInt());assertTrue(data.at("/statistics/citations").isEmpty());
        var years=data.at("/statistics/years");assertEquals(2,years.size());assertTrue(years.get(1).get("year").isNull());assertEquals(3,years.get(1).get("count").asInt());
    }
}
