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
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:paperaccess;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false"})
class PaperAccessTest {
    @Autowired GovernanceService governance;
    @Autowired Db db;@Autowired AuthService auth;@Autowired ImportService imports;@Autowired CatalogService catalog;@Autowired PaperAccessService papers;@Autowired CrossrefClient crossref;@Autowired ObjectMapper json;
    @LocalServerPort int port;AuthService.Actor admin;
    @BeforeEach void setup() {admin=new AuthService.Actor(db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString(),"admin","Admin","ADMIN");}
    ImportService.WorkInput paper(String doi,Map<String,Object> details,String status,boolean simulated) {
        return new ImportService.WorkInput("PAPER","Paper access "+doi,"2026",doi,null,null,null,"","Journal",2,"FixtureCitation",status,simulated,doi+(simulated?"-demo":"-real"),"https://example.org/paper",List.of(),List.of(),List.of(),details);
    }
    String publish(ImportService.WorkInput input) {imports.ingest(new ImportService.Batch(Db.id(),"PaperAccessFixture",List.of(input)),admin);return db.one("SELECT id FROM work WHERE doi=? AND simulated=?",input.doi(),input.simulated()).get("id").toString();}
    JsonNode access(String id,Long revision) {return json.valueToTree(catalog.detail(id,revision)).get("paperAccess");}
    String doi() {return "10.5555/access-"+Db.id();}
    Map<String,Object> references(List<?> refs) {return new LinkedHashMap<>(Map.of("references",refs,"referenceTotal",refs.size(),"referencesSource","Fixture references","referencesEvidenceUrl","https://example.org/references"));}
    @Test void knownOaAndReferenceLinksHaveEvidenceAndVersionScopedLocalTargets() {
        String targetDoi=doi(),target=publish(paper(targetDoi,Map.of(),"UNKNOWN",true));String real=publish(paper(targetDoi,Map.of(),"UNKNOWN",false));
        var data=references(List.of(Map.of("doi",targetDoi,"title","Referenced title"),Map.of("citation","Unidentified reference text")));data.putAll(Map.of("oaSource","Repository fixture","oaEvidenceUrl","https://example.org/oa-evidence","oaLandingPage","https://example.org/open","oaPdfUrl","https://example.org/open.pdf"));
        String id=publish(paper(doi(),Map.of("paperAccess",data),"OPEN",true));var result=access(id,null);
        assertEquals(target,result.at("/references/0/local/id").asText());assertNotEquals(real,result.at("/references/0/local/id").asText());assertTrue(result.at("/references/1/local").isNull());assertTrue(result.at("/references/1/publisherUrl").isNull());
        assertTrue(result.get("oaCheckedAt").asLong()>0);assertTrue(result.get("citationCheckedAt").asLong()>0);assertTrue(result.get("referencesCheckedAt").asLong()>0);assertEquals("AVAILABLE",result.get("referencesState").asText());assertTrue(result.get("publisherUrl").asText().startsWith("https://doi.org/"));
    }
    @Test void unknownAndKnownEmptyReferencesAndIncompleteListsRemainDistinct() {
        String unknown=publish(paper(doi(),Map.of(),"UNKNOWN",true));assertEquals("UNKNOWN",access(unknown,null).get("referencesState").asText());assertTrue(access(unknown,null).get("oaCheckedAt").isNull());
        String empty=publish(paper(doi(),Map.of("paperAccess",references(List.of())),"UNKNOWN",true));assertEquals("KNOWN_EMPTY",access(empty,null).get("referencesState").asText());
        var partial=references(List.of(Map.of("citation","Only supplied item")));partial.put("referenceTotal",5);String part=publish(paper(doi(),Map.of("paperAccess",partial),"UNKNOWN",true));assertEquals("PARTIAL",access(part,null).get("referencesState").asText());
    }
    @Test void referenceTargetAppearingLaterDoesNotLeakIntoOldCatalog() {
        String targetDoi=doi();String id=publish(paper(doi(),Map.of("paperAccess",references(List.of(Map.of("doi",targetDoi)))),"UNKNOWN",true));long old=((Number)catalog.detail(id,null).get("revision")).longValue();assertTrue(access(id,old).at("/references/0/local").isNull());
        String target=publish(paper(targetDoi,Map.of(),"UNKNOWN",true));assertEquals(target,access(id,null).at("/references/0/local/id").asText());assertTrue(access(id,old).at("/references/0/local").isNull());
    }
    @Test void rejectedSourceCannotChangeCitationOrOaObservationEvidence() {
        String doi=doi(),id=publish(paper(doi,Map.of(),"UNKNOWN",true));long observed=access(id,null).get("citationCheckedAt").asLong();
        var later=paper(doi,Map.of("paperAccess",Map.of("oaSource","Rejected","oaEvidenceUrl","https://example.org/rejected","oaLandingPage","https://example.org/private")),"OPEN",true);
        imports.ingest(new ImportService.Batch(Db.id(),"RejectedConflictingSource",List.of(later)),admin);
        var after=access(id,null);assertEquals("UNKNOWN",after.get("oaStatus").asText());assertEquals("",after.get("oaSource").asText());assertTrue(after.get("oaCheckedAt").isNull());assertEquals(observed,after.get("citationCheckedAt").asLong());
    }
    @Test void invalidUrlsTypesDuplicateReferencesAndUnprovenOaAreRejected() {
        for(var fields:List.<Map<String,Object>>of(Map.of("oaLandingPage","javascript:alert(1)"),Map.of("oaSource","One field only"),Map.of("oaEvidenceUrl","https://user:pass@example.org/evidence"),Map.of("references","not-an-array"),references(List.of(Map.of())),references(List.of(Map.of("doi","invalid"))),references(List.of(Map.of("doi","10.5555/a"),Map.of("doi","https://doi.org/10.5555/A"))),Map.of("referenceTotal",1.5))) {
            assertThrows(ApiException.class,()->ImportService.normalize(paper(doi(),Map.of("paperAccess",fields),"UNKNOWN",true),"Fixture"));
        }
        var link=Map.<String,Object>of("oaSource","OA fixture","oaEvidenceUrl","https://example.org/evidence","oaLandingPage","https://example.org/pdf");assertThrows(ApiException.class,()->ImportService.normalize(paper(doi(),Map.of("paperAccess",link),"NOT_FOUND",true),"Fixture"));
    }
    @Test void resolverNormalizesDoiAndValidatesPublicHttpContract() throws Exception {
        String doi=doi(),id=publish(paper(doi,Map.of(),"UNKNOWN",true));var query=catalog.query("","","","","",null,null,"demo","year",0,20,null);
        var resolved=json.valueToTree(papers.resolve("https://doi.org/"+doi.toUpperCase(Locale.ROOT),query));assertEquals(id,resolved.at("/local/id").asText());
        String outside=doi();assertTrue(json.valueToTree(papers.resolve(outside,query)).get("local").isNull());
        var http=HttpClient.newHttpClient();for(String path:List.of("doi=not-doi","doi=10.5555/a&dataset=all")) assertEquals(400,http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/papers/resolve?"+path)).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(200,http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/papers/resolve?doi="+doi+"&dataset=demo")).build(),HttpResponse.BodyHandlers.ofString()).statusCode());
    }
    @Test void reprocessingCrossrefBibliographyPublishesOnlyAfterReviewAndPreservesTheOldVersion() {
        String doi=doi();
        var source=Map.of("DOI",doi,"type","journal-article","title",List.of("Bibliography upgrade"),
            "volume","007","issue","S1","page","e1-e9","article-number","e77");
        String body=json.writeValueAsString(Map.of("status","ok","message-type","work","message",source));
        var parsed=crossref.parse(Map.of("doi",doi),"https://api.crossref.org/works/"+doi,body,
            new CrossrefTransport.Response(200,Map.of(),body)).works().getFirst();
        ObjectNode legacy=json.valueToTree(parsed);
        var oldDetails=(ObjectNode)legacy.get("details");
        for(String field:List.of("volume","issue","pages","articleNumber")) oldDetails.remove(field);
        oldDetails.put("parserVersion","crossref-v2-references");
        var oldInput=json.treeToValue(legacy,ImportService.WorkInput.class);
        var initial=imports.ingestTrustedCrossref(new ImportService.Batch(Db.id(),"Crossref",List.of(oldInput)),admin);
        long oldRevision=((Number)initial.get("revision")).longValue();
        String id=db.one("SELECT id FROM work WHERE doi=? AND simulated=FALSE",doi).get("id").toString();

        var resubmitted=imports.ingestTrustedCrossref(new ImportService.Batch(Db.id(),"Crossref",List.of(parsed)),admin);
        assertEquals(1,((Number)resubmitted.get("conflicts")).intValue());
        assertEquals(oldRevision,((Number)resubmitted.get("revision")).longValue());
        assertFalse(json.valueToTree(catalog.detail(id,null)).get("details").has("pages"));
        assertEquals(1,db.count("SELECT COUNT(*) FROM source_record WHERE work_id=? AND source_name='Crossref'",id));
        var conflict=db.one("SELECT id,reason FROM metadata_conflict WHERE work_id=? AND state='OPEN'",id);
        assertEquals("REPROCESS_REVIEW_REQUIRED",conflict.get("reason"));
        governance.decide(conflict.get("id").toString(),new GovernanceService.Decision(0,oldRevision,"ADOPT","原始来源已核对卷、期、页和文章号",true),admin);

        var details=json.valueToTree(catalog.detail(id,null)).get("details");
        var old=json.valueToTree(catalog.detail(id,oldRevision)).get("details");
        for(var field:Map.of("volume","007","issue","S1","pages","e1-e9","articleNumber","e77").entrySet()) {
            assertEquals(field.getValue(),details.get(field.getKey()).asText());
            assertFalse(old.has(field.getKey()));
        }
        var repeated=imports.ingestTrustedCrossref(new ImportService.Batch(Db.id(),"Crossref",List.of(parsed)),admin);
        assertEquals(1,((Number)repeated.get("unchanged")).intValue());
        assertEquals(Boolean.TRUE,db.one("SELECT metadata_locked FROM work WHERE id=?",id).get("metadataLocked"));
    }
    @Test void crossrefReferencesAreBoundedStableAndFullTextLinksDoNotImplyOa() {
        String doi=doi(),target=doi();var refs=new ArrayList<Map<String,Object>>();refs.add(Map.of("DOI",target,"article-title","Target title"));for(int i=0;i<150;i++) refs.add(Map.of("unstructured","Reference "+i+" "+"x".repeat(800)));
        var item=Map.of("DOI",doi,"type","journal-article","title",List.of("Crossref paper"),"reference",refs,"reference-count",151,"link",List.of(Map.of("URL","https://example.org/full-text","content-type","application/pdf")));
        String body=json.writeValueAsString(Map.of("status","ok","message-type","work","message",item));var task=Map.<String,Object>of("doi",doi);var response=new CrossrefTransport.Response(200,Map.of(),body);
        var one=crossref.parse(task,"https://api.crossref.org/works/"+doi,body,response);var two=crossref.parse(task,"https://api.crossref.org/works/"+doi,body,response);assertEquals(1,one.works().size());assertEquals(one.works(),two.works());
        var input=one.works().getFirst();assertEquals("UNKNOWN",input.oaStatus());assertTrue(json.writeValueAsString(input.details()).length()<16000);ImportService.normalize(input,"Crossref");var access=json.valueToTree(input.details()).get("paperAccess");assertEquals(151,access.get("referenceTotal").asInt());assertTrue(access.get("references").size()<100);assertEquals(target,access.at("/references/0/doi").asText());assertFalse(access.has("oaPdfUrl"));
    }
}
