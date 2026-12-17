package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:httpcontracts;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0","app.crawl.worker-enabled=false"})
class HttpContractTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired Db db;
    final HttpClient client=HttpClient.newHttpClient();
    HttpResponse<String> request(String method,String path,String body,String token) throws Exception {
        return request(method,path,body,token,null);
    }
    HttpResponse<String> request(String method,String path,String body,String token,String cookie) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).header("Content-Type","application/json");
        if(token!=null) builder.header("Authorization","Bearer "+token);
        if(cookie!=null) builder.header("Cookie",cookie);
        builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body));
        return client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
    String login(String username,String password) throws Exception {
        var response=request("POST","/api/auth/login",json.writeValueAsString(Map.of("username",username,"password",password)),null);
        assertEquals(200,response.statusCode(),response.body());return json.readTree(response.body()).get("token").asText();
    }
    @Test void publicCatalogAndExplicitClientErrors() throws Exception {
        var response=request("GET","/api/works?dataset=demo&size=1",null,null);
        assertEquals(200,response.statusCode());assertTrue(json.readTree(response.body()).get("total").asLong()>=64);
        assertEquals(400,request("GET","/api/works?from=2026&to=2020",null,null).statusCode());
        assertEquals(400,request("GET","/api/graph/path",null,null).statusCode());
        assertEquals(404,request("GET","/api/missing",null,null).statusCode());
    }
    @Test void anonymousAndReaderCannotAccessAdmin() throws Exception {
        assertEquals(401,request("GET","/api/admin/imports",null,null).statusCode());
        String token=login("reader","DemoPass2026!");
        assertEquals(403,request("GET","/api/admin/imports",null,token).statusCode());
        assertEquals(403,request("GET","/api/claims?review=true",null,token).statusCode());
        assertEquals(401,request("GET","/api/admin/statistics",null,null).statusCode());
        assertEquals(403,request("GET","/api/admin/statistics",null,token).statusCode());
        assertEquals(403,request("GET","/api/claims?review=true&page=0&size=10",null,token).statusCode());
        for(String path:List.of("/api/admin/crawl/sources","/api/admin/crawl/tasks","/api/admin/crawl/checkpoints","/api/admin/quality")) {
            assertEquals(401,request("GET",path,null,null).statusCode(),path);
            assertEquals(403,request("GET",path,null,token).statusCode(),path);
        }
        String task=json.writeValueAsString(Map.of("sourceId","crossref","doi","10.1038/nphys1170","pageSize",1,"maxPages",1,"maxRecords",1));
        assertEquals(401,request("POST","/api/admin/crawl/tasks",task,null).statusCode());
        assertEquals(403,request("POST","/api/admin/crawl/tasks",task,token).statusCode());
    }
    @Test void logoutRevokesTokenAndRegistrationDoesNotAcceptRoleEscalation() throws Exception {
        String username="http-"+Db.id().substring(0,10),password="HttpTest2026Password!";
        assertEquals(200,request("POST","/api/auth/register",json.writeValueAsString(Map.of("username",username,"password",password,"displayName","Test","role","ADMIN")),null).statusCode());
        String token=login(username,password);
        var me=request("GET","/api/auth/me",null,token);assertEquals("USER",json.readTree(me.body()).get("role").asText());
        assertEquals(200,request("POST","/api/auth/logout","{}",token).statusCode());
        assertEquals(401,request("GET","/api/auth/me",null,token).statusCode());
    }
    @Test void rememberedBrowserRestoresWithAnHttpOnlyCookieAndLogoutRevokesItsSessions() throws Exception {
        assertEquals(204,request("POST","/api/auth/restore","{}",null).statusCode());
        var login=request("POST","/api/auth/login",json.writeValueAsString(Map.of(
            "username","reader","password","DemoPass2026!","remember",true)),null);
        assertEquals(200,login.statusCode());
        String header=login.headers().firstValue("set-cookie").orElseThrow();
        for(String flag:List.of("Secure","HttpOnly","SameSite=Strict","Path=/api/auth","Max-Age=2592000"))
            assertTrue(header.contains(flag),flag);
        String cookie=header.split(";",2)[0];
        String original=json.readTree(login.body()).get("token").asText();
        assertEquals(401,request("GET","/api/auth/me",null,null,cookie).statusCode());
        var resume=request("POST","/api/auth/restore","{}",null,cookie);
        assertEquals(200,resume.statusCode());
        var resumed=json.readTree(resume.body());
        assertEquals("reader",resumed.at("/user/username").asText());
        String replacement=resumed.get("token").asText();
        assertNotEquals(original,replacement);
        var logout=request("POST","/api/auth/logout","{}",replacement,cookie);
        assertEquals(200,logout.statusCode());
        assertTrue(logout.headers().firstValue("set-cookie").orElseThrow().contains("Max-Age=0"));
        for(String token:List.of(original,replacement)) assertEquals(401,request("GET","/api/auth/me",null,token).statusCode());
        assertEquals(204,request("POST","/api/auth/restore","{}",null,cookie).statusCode());
    }
    @Test void oversizedAndInvalidPayloadsAreRejected() throws Exception {
        assertEquals(400,request("POST","/api/auth/login","{broken",null).statusCode());
        assertEquals(400,request("POST","/api/auth/login","{\"username\":\"\",\"password\":\"\"}",null).statusCode());
        assertEquals(413,request("POST","/api/admin/imports","x".repeat(2*1024*1024+1),null).statusCode());
    }

    String newAccount() throws Exception {
        String username="profile-"+Db.id().substring(0,10),password="ProfileTest2026!";
        assertEquals(200,request("POST","/api/auth/register",json.writeValueAsString(Map.of(
            "username",username,"password",password,"displayName","Original")),null).statusCode());
        return login(username,password);
    }
    Map<String,Object> profileInput(int version) {
        return new LinkedHashMap<>(Map.of("displayName","研究者甲","orcid","https://orcid.org/0000-0002-1825-0097",
            "websites",List.of(Map.of("label","GitHub","url","https://github.com/example")),
            "aboutMe","研究方向与公开成果介绍","version",version));
    }
    @Test void personalProfilePersistsWithoutEscalatingPermissionsOrChangingAnotherAccount() throws Exception {
        String token=newAccount(),other=newAccount();
        var input=profileInput(0);
        input.put("role","ADMIN");input.put("scholarId","S1");
        assertEquals(401,request("POST","/api/me/profile",json.writeValueAsString(input),null).statusCode());
        var response=request("POST","/api/me/profile",json.writeValueAsString(input),token);
        assertEquals(200,response.statusCode(),response.body());
        var saved=json.readTree(response.body());
        assertEquals("研究者甲",saved.get("displayName").asText());
        assertEquals("0000-0002-1825-0097",saved.get("orcid").asText());
        assertEquals(1,saved.get("profileVersion").asInt());
        assertEquals("USER",saved.get("role").asText());assertTrue(saved.get("scholarId").isNull());
        assertEquals("https://github.com/example",saved.get("websites").get(0).get("url").asText());
        assertEquals("研究方向与公开成果介绍",saved.get("aboutMe").asText());
        assertEquals(saved,json.readTree(request("GET","/api/auth/me",null,token).body()));
        var untouched=json.readTree(request("GET","/api/auth/me",null,other).body());
        assertEquals("Original",untouched.get("displayName").asText());
        assertEquals(0,untouched.get("profileVersion").asInt());assertEquals(0,untouched.get("websites").size());
        assertEquals(403,request("POST","/api/claims",json.writeValueAsString(Map.of(
            "kind","PORTAL","targetId","S1","evidence","Not verified","contributionRole","")),token).statusCode());
    }
    @Test void staleProfileEditCannotOverwriteNewerValues() throws Exception {
        String token=newAccount();
        assertEquals(200,request("POST","/api/me/profile",json.writeValueAsString(profileInput(0)),token).statusCode());
        var stale=profileInput(0);stale.put("displayName","Stale edit");
        assertEquals(409,request("POST","/api/me/profile",json.writeValueAsString(stale),token).statusCode());
        var current=json.readTree(request("GET","/api/auth/me",null,token).body());
        assertEquals("研究者甲",current.get("displayName").asText());
        var clear=profileInput(1);clear.put("orcid","");clear.put("websites",List.of());clear.put("aboutMe","");
        var response=request("POST","/api/me/profile",json.writeValueAsString(clear),token);
        assertEquals(200,response.statusCode(),response.body());
        assertEquals(2,json.readTree(response.body()).get("profileVersion").asInt());
        assertEquals(0,json.readTree(response.body()).get("websites").size());
    }
    @Test void unsafeLinksInvalidOrcidAndUnboundedProfilesAreRejectedAtomically() throws Exception {
        String token=newAccount();
        for(String url:List.of("javascript:alert(1)","file:///C:/Windows/system.ini","ftp://example.org/file",
                "https://user:password@example.org/","https:///missing-host","https://example.org:70000")) {
            var input=profileInput(0);input.put("websites",List.of(Map.of("label","Website","url",url)));
            assertEquals(400,request("POST","/api/me/profile",json.writeValueAsString(input),token).statusCode(),url);
        }
        var invalid=profileInput(0);invalid.put("orcid","0000-0002-1825-0098");
        assertEquals(400,request("POST","/api/me/profile",json.writeValueAsString(invalid),token).statusCode());
        invalid=profileInput(0);invalid.put("websites",Collections.nCopies(9,Map.of("label","Web","url","https://example.org/")));
        assertEquals(400,request("POST","/api/me/profile",json.writeValueAsString(invalid),token).statusCode());
        invalid=profileInput(0);invalid.remove("version");
        assertEquals(400,request("POST","/api/me/profile",json.writeValueAsString(invalid),token).statusCode());
        var unchanged=json.readTree(request("GET","/api/auth/me",null,token).body());
        assertEquals(0,unchanged.get("profileVersion").asInt());assertEquals("Original",unchanged.get("displayName").asText());
    }
    record OwnedOutcome(String token, String userId, String workId) {}
    OwnedOutcome ownedOutcome() throws Exception {
        String token = newAccount();
        String userId = json.readTree(request("GET", "/api/auth/me", null, token).body()).get("id").asText();
        String scholarId = "annotation-" + Db.id();
        db.update("UPDATE app_user SET role='RESEARCHER' WHERE id=?", userId);
        db.update("INSERT INTO scholar(id,name,institution_id,bio,simulated) VALUES(?,'Annotation test','I1','Fixture',TRUE)", scholarId);
        db.update("INSERT INTO portal_binding(user_id,scholar_id) VALUES(?,?)", userId, scholarId);
        String workId = db.one("SELECT id FROM work WHERE type='PAPER' AND simulated=TRUE AND lifecycle_state<>'DELETED' AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=work.id) ORDER BY id LIMIT 1").get("id").toString();
        db.update("INSERT INTO outcome_binding(user_id,work_id,scholar_id,contribution_role) VALUES(?,?,?,'AUTHOR')", userId, workId, scholarId);
        return new OwnedOutcome(token, userId, workId);
    }
    String annotationBody(OwnedOutcome owner, String tags, String note, int order) throws Exception {
        var binding = db.one("SELECT binding_id,annotation_version FROM outcome_binding WHERE user_id=? AND work_id=?", owner.userId(), owner.workId());
        return json.writeValueAsString(Map.of("bindingId",binding.get("bindingId"),"version",binding.get("annotationVersion"),"tags",tags,"note",note,"displayOrder",order));
    }
    String annotationPath(OwnedOutcome owner) { return "/api/me/outcomes/" + owner.workId() + "/annotation"; }

    @Test void annotationMigrationPreservesLegacyBindings() {
        String schema = "annotation_upgrade_" + Db.id().replace("-", "");
        String url = System.getenv().getOrDefault("TEST_DB_URL", "jdbc:h2:mem:" + schema + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1");
        var source = new org.springframework.jdbc.datasource.SingleConnectionDataSource(url,
            System.getenv().getOrDefault("TEST_DB_USER", "sa"), System.getenv().getOrDefault("TEST_DB_PASSWORD", ""), true);
        var legacy = new org.springframework.jdbc.core.JdbcTemplate(source);
        String prefix = schema + ".";
        try {
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("7").load().migrate();
            legacy.update("INSERT INTO " + prefix + "app_user(id,username,password_hash,display_name,role,created_at) VALUES('legacy-user','legacy','fixture','Legacy','RESEARCHER',0)");
            legacy.update("INSERT INTO " + prefix + "scholar(id,name,bio,simulated) VALUES('legacy-scholar','Legacy','Fixture',TRUE)");
            legacy.update("INSERT INTO " + prefix + "work(id,canonical_key,type,title,search_text,date_kind,abstract_text,venue,oa_status,simulated,revision,created_at,details_json) VALUES('legacy-work','legacy-key','PAPER','Legacy','legacy','publication_date','','','UNKNOWN',TRUE,0,0,'{}')");
            legacy.update("INSERT INTO " + prefix + "outcome_binding(user_id,work_id,scholar_id,contribution_role) VALUES('legacy-user','legacy-work','legacy-scholar','AUTHOR')");
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("8").load().migrate();
            assertEquals(1,legacy.queryForObject("SELECT COUNT(*) FROM " + prefix + "outcome_binding",Integer.class));
            assertTrue(legacy.queryForObject("SELECT binding_id FROM " + prefix + "outcome_binding",Long.class)>0);
            assertEquals("",legacy.queryForObject("SELECT personal_note FROM " + prefix + "outcome_binding",String.class));
            assertEquals(0,legacy.queryForObject("SELECT annotation_version FROM " + prefix + "outcome_binding",Integer.class));
            assertEquals("AUTHOR",legacy.queryForObject("SELECT contribution_role FROM " + prefix + "outcome_binding",String.class));
            legacy.update("INSERT INTO " + prefix + "institution(id,name) VALUES('legacy-institution','Legacy institution')");
            legacy.update("INSERT INTO " + prefix + "claim(id,user_id,kind,target_id,target_label,evidence,contribution_role,state,version,material_version,reason,created_at,updated_at) VALUES('legacy-claim','legacy-user','PORTAL','legacy-scholar','Legacy','Proof','','DRAFT',0,1,'',0,0)");
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("9").load().migrate();
            assertEquals("PORTAL",legacy.queryForObject("SELECT kind FROM " + prefix + "claim WHERE id='legacy-claim'",String.class));
            assertEquals("Legacy institution",legacy.queryForObject("SELECT name FROM " + prefix + "institution WHERE id='legacy-institution'",String.class));
            assertEquals(1,legacy.queryForObject("SELECT COUNT(*) FROM " + prefix + "outcome_binding",Integer.class));
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("10").load().migrate();
            assertEquals("Proof",legacy.queryForObject("SELECT evidence FROM " + prefix + "claim_material WHERE claim_id='legacy-claim' AND material_version=1",String.class));
            assertEquals("MIGRATION_SNAPSHOT",legacy.queryForObject("SELECT action FROM " + prefix + "claim_event WHERE claim_id='legacy-claim'",String.class));
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("12").load().migrate();
            assertEquals("PORTAL",legacy.queryForObject("SELECT kind FROM " + prefix + "claim WHERE id='legacy-claim'",String.class));
            assertEquals(1,legacy.queryForObject("SELECT COUNT(*) FROM " + prefix + "outcome_binding",Integer.class));
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("14").load().migrate();
            assertEquals("Proof",legacy.queryForObject("SELECT evidence FROM " + prefix + "claim_material WHERE claim_id='legacy-claim' AND material_version=1",String.class));
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("15").load().migrate();
            assertEquals("ACTIVE",legacy.queryForObject("SELECT lifecycle_state FROM " + prefix + "work WHERE id='legacy-work'",String.class));
            assertEquals(1,legacy.queryForObject("SELECT COUNT(*) FROM " + prefix + "outcome_binding",Integer.class));
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("16").load().migrate();
            assertEquals(1,legacy.queryForObject("SELECT COUNT(*) FROM " + prefix + "outcome_binding",Integer.class));
            org.flywaydb.core.Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).target("17").load().migrate();
            assertEquals(0,legacy.queryForObject("SELECT COUNT(*) FROM " + prefix + "work_merge",Integer.class));
        } finally {
            try { legacy.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE"); }
            finally { source.destroy(); }
        }
    }

    Map<String,Object> institutionInput() {
        String key=Db.id().replace("-", "");
        return new LinkedHashMap<>(Map.of("name","机构测试"+key,"englishName","Test Institute "+key,
            "country","中国","website","https://www."+key+".example.org/about","emailDomain",key+".edu.example.org",
            "rorId","","reason","公开机构资料及申请依据"));
    }
    String newResearcher() throws Exception {
        String token=newAccount();
        String id=json.readTree(request("GET","/api/auth/me",null,token).body()).get("id").asText();
        db.update("UPDATE app_user SET role='RESEARCHER' WHERE id=?",id); return token;
    }
    Map<String,Object> supplementInput(String type) {
        String suffix=Db.id().replace("-", "");
        var details=new LinkedHashMap<String,Object>();
        String role=type.equals("PATENT")?"INVENTOR":type.equals("PROJECT")?"PI":"AWARDEE";
        if(type.equals("PATENT")) {details.put("grantEvidence","https://example.org/grants/"+suffix);details.put("applicants",List.of("申请单位"));details.put("legalStatus","未核验当前法律状态");}
        if(type.equals("AWARD")) {details.put("awardName","测试奖项");details.put("awardeeInstitutions",List.of("正式公布的完成单位"));details.put("nominators",List.of("提名单位"));}
        var work=new LinkedHashMap<String,Object>(Map.of("type",type,"title","私有补录"+suffix,"date",type.equals("PATENT")?"":"2026",
            "identifier","00"+suffix,"identifierType",type.equals("PATENT")?"application_number":type.equals("PROJECT")?"approval_number":"award_project_number",
            "authority","核验主管机构"+suffix,"sourceKey",suffix,"sourceUrl","https://example.org/records/"+suffix,"simulated",true));
        work.put("abstractText","补录摘要");work.put("venue","");work.put("oaStatus","UNKNOWN");
        work.put("contributors",List.of(Map.of("name","来源贡献人","role",role,"institutionId","I1")));
        work.put("institutionIds",List.of("I1"));work.put("fields",List.of("补录检索测试"));work.put("details",details);
        return new LinkedHashMap<>(Map.of("work",work,"evidence","仅本人和审核员可见的补录核验材料"));
    }
    String supplementDraft(String token,Map<String,Object> input) throws Exception {
        var response=request("POST","/api/outcome-applications",json.writeValueAsString(input),token);
        assertEquals(200,response.statusCode(),response.body());return json.readTree(response.body()).get("id").asText();
    }
    @Test void supplementsPublishAllNonPaperTypesOnlyAfterReviewWithPrivateEvidence() throws Exception {
        String token=newResearcher(),admin=login("admin","DemoPass2026!");
        for(String type:List.of("PATENT","PROJECT","AWARD")) {
            var input=supplementInput(type);@SuppressWarnings("unchecked") var work=(Map<String,Object>)input.get("work");
            String id=supplementDraft(token,input);
            assertEquals(0,db.count("SELECT COUNT(*) FROM work WHERE identifier=?",work.get("identifier")));
            assertFalse(request("GET","/api/works?dataset=demo&q="+work.get("identifier"),null,null).body().contains(work.get("title").toString()));
            institutionAction(id,"SUBMIT",token);institutionAction(id,"TAKE",admin);institutionAction(id,"APPROVE",admin);
            var detail=json.readTree(request("GET","/api/claims/"+id,null,token).body());
            String published=detail.get("supplement").get("approvedWorkId").asText();
            var publicResponse=request("GET","/api/works/"+published,null,null);
            assertEquals(200,publicResponse.statusCode());assertFalse(publicResponse.body().contains("仅本人和审核员"));
            var record=json.readTree(publicResponse.body());assertEquals(type,record.get("type").asText());
            assertEquals(work.get("identifier"),record.get("identifier").asText());
            assertEquals(1,db.count("SELECT COUNT(*) FROM search_document WHERE work_id=?",published));
            assertEquals(1,db.count("SELECT COUNT(*) FROM work_revision WHERE id=?",published));
            assertEquals(409,request("POST","/api/outcome-applications",json.writeValueAsString(input),token).statusCode());
            var variant=new LinkedHashMap<>(work);variant.put("sourceKey",Db.id());
            variant.put("identifier",work.get("identifier").toString().toUpperCase(Locale.ROOT));variant.put("authority",work.get("authority").toString().toUpperCase(Locale.ROOT));
            assertEquals(409,request("POST","/api/outcome-applications",json.writeValueAsString(Map.of("work",variant,"evidence","大小写规范化重复核验")),token).statusCode());
            assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE work_id=?",published));
            if(type.equals("PATENT")) {assertTrue(record.get("dateValue").isNull());assertEquals("grant_date",record.get("dateKind").asText());}
            else assertEquals("2026",record.get("dateValue").asText());
        }
    }
    @Test void supplementEditsVersionsAndReapplicationsPreserveOriginalMaterials() throws Exception {
        String token=newResearcher(),other=newResearcher(),admin=login("admin","DemoPass2026!");
        var input=supplementInput("PROJECT");String id=supplementDraft(token,input);
        assertEquals(403,request("GET","/api/claims/"+id,null,other).statusCode());
        assertEquals(403,request("POST","/api/outcome-applications/"+id,json.writeValueAsString(Map.of("version",0,"details",input)),other).statusCode());
        institutionAction(id,"SUBMIT",token);institutionAction(id,"TAKE",admin);var more=institutionAction(id,"NEED_MORE_INFO",admin);
        @SuppressWarnings("unchecked") var work=(Map<String,Object>)input.get("work");String before=work.get("title").toString();work.put("title","修订后的项目名称");input.put("evidence","补充后的私有证据");
        String edit=json.writeValueAsString(Map.of("version",more.get("version").asInt(),"details",input));
        assertEquals(200,request("POST","/api/outcome-applications/"+id,edit,token).statusCode());
        assertEquals(409,request("POST","/api/outcome-applications/"+id,edit,token).statusCode());
        var detail=json.readTree(request("GET","/api/claims/"+id,null,token).body());
        assertEquals(before,detail.get("materials").get(0).get("details").get("work").get("title").asText());
        institutionAction(id,"WITHDRAW",token);String next=supplementDraft(token,input);
        assertEquals(id,json.readTree(request("GET","/api/claims/"+next,null,token).body()).get("predecessorId").asText());
        assertEquals(0,db.count("SELECT COUNT(*) FROM work WHERE identifier=?",work.get("identifier")));
    }
    @Test void supplementValidationRejectsWrongRolesTypesDatesAndUnprovenOrganizationAwards() throws Exception {
        String token=newResearcher();var input=supplementInput("PATENT");
        assertEquals(401,request("POST","/api/outcome-applications",json.writeValueAsString(input),null).statusCode());
        assertEquals(403,request("POST","/api/outcome-applications",json.writeValueAsString(input),newAccount()).statusCode());
        @SuppressWarnings("unchecked") var work=(Map<String,Object>)input.get("work");
        for(var invalid:List.<Map<String,Object>>of(Map.of("type","PAPER"),Map.of("doi","10.1234/invalid-nonpaper"),Map.of("date","2026-02-30"),Map.of("rawPayload",Map.of("injected","internal")),Map.of("details",Map.of("grantEvidence","public","applicants",List.of("单位"),"awardName","wrong type")),Map.of("details",Map.of("grantEvidence","public","applicants",List.of("单位"),"legalStatusCheckedAt","invalid-date")),Map.of("contributors",List.of(Map.of("name","申请人","role","AUTHOR"))))) {
            var changed=new LinkedHashMap<>(work);changed.putAll(invalid);
            var response=request("POST","/api/outcome-applications",json.writeValueAsString(Map.of("work",changed,"evidence","核验材料")),token);
            assertEquals(400,response.statusCode(),response.body());
        }
        var award=supplementInput("AWARD");@SuppressWarnings("unchecked") var awardWork=(Map<String,Object>)award.get("work");
        awardWork.put("contributors",List.of());awardWork.put("details",Map.of("nominators",List.of("仅提名者")));
        assertEquals(400,request("POST","/api/outcome-applications",json.writeValueAsString(award),token).statusCode());
        awardWork.put("details",Map.of("awardeeInstitutions",List.of("正式公布单位"),"nominators",List.of("提名者")));
        String id=supplementDraft(token,award);String admin=login("admin","DemoPass2026!");
        institutionAction(id,"SUBMIT",token);institutionAction(id,"TAKE",admin);institutionAction(id,"APPROVE",admin);
        String published=json.readTree(request("GET","/api/claims/"+id,null,token).body()).get("supplement").get("approvedWorkId").asText();
        assertEquals(0,db.count("SELECT COUNT(*) FROM contributor WHERE work_id=?",published));
        assertEquals(1,db.count("SELECT COUNT(*) FROM work_institution WHERE work_id=?",published));
    }
    @Test void supplementWeakIdentityCandidatesRequireExplicitDistinctDecision() throws Exception {
        String token=newResearcher(),admin=login("admin","DemoPass2026!");var first=supplementInput("PROJECT");
        @SuppressWarnings("unchecked") var work=(Map<String,Object>)first.get("work");work.put("identifierType","scientific_department_number");
        String id=supplementDraft(token,first);institutionAction(id,"SUBMIT",token);institutionAction(id,"TAKE",admin);institutionAction(id,"APPROVE",admin);
        work.put("sourceKey",Db.id());work.put("sourceUrl","https://example.org/independent/"+Db.id());
        String second=supplementDraft(token,first);var detail=json.readTree(request("GET","/api/claims/"+second,null,admin).body());
        assertEquals(1,detail.get("supplement").get("possibleDuplicates").size());
        institutionAction(second,"SUBMIT",token);institutionAction(second,"TAKE",admin);
        assertEquals(409,portalDecision(second,admin,"").statusCode());
        assertEquals(200,portalDecision(second,admin,"DISTINCT").statusCode());
        assertEquals(2,db.count("SELECT COUNT(*) FROM work WHERE identifier=? AND authority=?",work.get("identifier"),work.get("authority")));
    }
    Map<String,Object> portalInput() {
        return new LinkedHashMap<>(Map.of("name","新门户"+Db.id().substring(0,8),"institutionId","I1","bio","科研简介",
            "sourceUrl","https://example.org/scholars/"+Db.id(),"orcid","","simulated",true,"evidence","第一版私有身份与机构证据"));
    }
    String portalDraft(String token,Map<String,Object> input) throws Exception {
        var response=request("POST","/api/portal-applications",json.writeValueAsString(input),token);
        assertEquals(200,response.statusCode(),response.body());return json.readTree(response.body()).get("id").asText();
    }
    HttpResponse<String> portalDecision(String id,String token,String resolution) throws Exception {
        var claim=json.readTree(request("GET","/api/claims/"+id,null,token).body());
        return request("POST","/api/claims/"+id+"/actions",json.writeValueAsString(Map.of("version",claim.get("version").asInt(),"action","APPROVE","reason","核对机构、公开来源和同名候选后的人工决策","evidence","","resolution",resolution)),token);
    }
    @Test void portalCreationRequiresReviewAndPreservesEveryMaterialVersion() throws Exception {
        String token=newResearcher(),admin=login("admin","DemoPass2026!");
        var input=portalInput();String id=portalDraft(token,input);
        assertEquals(0,db.count("SELECT COUNT(*) FROM scholar WHERE name=?",input.get("name")));
        institutionAction(id,"SUBMIT",token); institutionAction(id,"TAKE",admin);
        var more=institutionAction(id,"NEED_MORE_INFO",admin);
        input.put("name","补充姓名"+Db.id().substring(0,8));input.put("bio","补充后的简介");input.put("evidence","第二版私有证明");
        String edit=json.writeValueAsString(Map.of("version",more.get("version").asInt(),"details",input));
        assertEquals(200,request("POST","/api/portal-applications/"+id,edit,token).statusCode());
        assertEquals(409,request("POST","/api/portal-applications/"+id,edit,token).statusCode());
        institutionAction(id,"SUBMIT",token);institutionAction(id,"TAKE",admin);
        assertEquals(400,portalDecision(id,admin,"").statusCode());
        var approved=portalDecision(id,admin,"CREATE");assertEquals(200,approved.statusCode(),approved.body());
        var detail=json.readTree(request("GET","/api/claims/"+id,null,token).body());
        var materials=detail.get("materials");assertTrue(materials.size()>=4);
        assertEquals("第一版私有身份与机构证据",materials.get(0).get("evidence").asText());
        assertEquals("第二版私有证明",materials.get(2).get("evidence").asText());
        assertEquals("补充后的简介",materials.get(2).get("details").get("bio").asText());
        String scholar=detail.get("portal").get("approvedScholarId").asText();
        var me=json.readTree(request("GET","/api/auth/me",null,token).body());
        assertEquals(scholar,me.get("scholarId").asText());assertEquals("RESEARCHER",me.get("role").asText());
        assertEquals(0,db.count("SELECT COUNT(*) FROM outcome_binding WHERE user_id=?",me.get("id").asText()));
        assertEquals(1,db.count("SELECT COUNT(*) FROM scholar_profile WHERE scholar_id=? AND source_url=?",scholar,input.get("sourceUrl")));
        assertEquals(409,request("POST","/api/portal-applications",json.writeValueAsString(portalInput()),token).statusCode());
        int previous=-1;for(var event:detail.get("events")) {assertTrue(event.get("version").asInt()>previous);previous=event.get("version").asInt();}
        assertTrue(request("GET","/api/scholars?dataset=demo&q="+scholar,null,null).body().contains(scholar));
        assertFalse(request("GET","/api/scholars?dataset=demo&q="+scholar,null,null).body().contains("私有"));
    }
    @Test void portalLinkingUsesExplicitReviewedIdAndRejectsInstitutionOrOwnershipConflicts() throws Exception {
        String token=newResearcher(),admin=login("admin","DemoPass2026!");
        String scholar="LINK-"+Db.id();
        db.update("INSERT INTO scholar(id,name,institution_id,bio,simulated) VALUES(?,'同名测试','I1','已有公开简介',TRUE)",scholar);
        var input=portalInput();input.put("name","同名测试");String id=portalDraft(token,input);
        var detail=json.readTree(request("GET","/api/claims/"+id,null,admin).body());
        assertTrue(detail.get("portal").get("candidates").toString().contains(scholar));
        institutionAction(id,"SUBMIT",token);institutionAction(id,"TAKE",admin);
        assertEquals(409,portalDecision(id,admin,"LINK:S2").statusCode());
        assertEquals(200,portalDecision(id,admin,"LINK:"+scholar).statusCode());
        assertEquals("已有公开简介",db.one("SELECT bio FROM scholar WHERE id=?",scholar).get("bio"));
        String other=newResearcher(),otherId=portalDraft(other,input);
        institutionAction(otherId,"SUBMIT",other);institutionAction(otherId,"TAKE",admin);
        assertEquals(409,portalDecision(otherId,admin,"LINK:"+scholar).statusCode());
        assertEquals(1,db.count("SELECT COUNT(*) FROM portal_binding WHERE scholar_id=?",scholar));
    }
    @Test void portalWithdrawAndReapplyRetainsTerminalRecordAndProtectsEvidence() throws Exception {
        String token=newResearcher(),other=newResearcher();var input=portalInput();String id=portalDraft(token,input);
        assertEquals(401,request("GET","/api/claims/"+id,null,null).statusCode());
        assertEquals(403,request("GET","/api/claims/"+id,null,other).statusCode());
        assertEquals(403,request("POST","/api/portal-applications/"+id,json.writeValueAsString(Map.of("version",0,"details",input)),other).statusCode());
        institutionAction(id,"WITHDRAW",token);String next=portalDraft(token,input);
        var detail=json.readTree(request("GET","/api/claims/"+next,null,token).body());
        assertEquals(id,detail.get("predecessorId").asText());assertEquals(id,detail.get("relatedApplications").get(0).get("id").asText());
        assertEquals("WITHDRAWN",json.readTree(request("GET","/api/claims/"+id,null,token).body()).get("state").asText());
        assertEquals(409,request("POST","/api/portal-applications/"+id,json.writeValueAsString(Map.of("version",1,"details",input)),token).statusCode());
    }
    @Test void portalInputsAndStructuredInstitutionHistoryAreValidated() throws Exception {
        String reader=newAccount(),token=newResearcher(),admin=login("admin","DemoPass2026!");var input=portalInput();
        assertEquals(401,request("POST","/api/portal-applications",json.writeValueAsString(input),null).statusCode());
        assertEquals(403,request("POST","/api/portal-applications",json.writeValueAsString(input),reader).statusCode());
        assertEquals(403,request("POST","/api/portal-applications",json.writeValueAsString(input),admin).statusCode());
        for(var invalid:List.of(Map.of("sourceUrl","file:///etc/passwd"),Map.of("sourceUrl","https://user:secret@example.org"),Map.of("orcid","0000-0002-1825-0098"),Map.of("name","x".repeat(101)),Map.of("evidence"," "))) {
            var body=new LinkedHashMap<>(input);body.putAll(invalid);
            assertEquals(400,request("POST","/api/portal-applications",json.writeValueAsString(body),token).statusCode());
        }
        var institution=institutionInput();String draft=institutionDraft(reader,institution);
        institution.put("country","第二版国家");
        assertEquals(200,request("POST","/api/institution-applications/"+draft,json.writeValueAsString(Map.of("version",0,"details",institution)),reader).statusCode());
        var detail=json.readTree(request("GET","/api/claims/"+draft,null,reader).body());
        assertEquals(2,detail.get("materials").size());
        assertEquals("中国",detail.get("materials").get(0).get("details").get("country").asText());
        assertEquals("第二版国家",detail.get("materials").get(1).get("details").get("country").asText());
    }
    String institutionDraft(String token,Map<String,Object> input) throws Exception {
        var response=request("POST","/api/institution-applications",json.writeValueAsString(input),token);
        assertEquals(200,response.statusCode(),response.body());
        return json.readTree(response.body()).get("id").asText();
    }
    tools.jackson.databind.JsonNode institutionAction(String id,String action,String token) throws Exception {
        var claim=json.readTree(request("GET","/api/claims/"+id,null,token).body());
        var response=request("POST","/api/claims/"+id+"/actions",json.writeValueAsString(Map.of(
            "version",claim.get("version").asInt(),"action",action,"reason","机构材料审核依据","evidence",claim.path("kind").asText().equals("IDENTITY")?claim.path("evidence").asText():"补充后的公开机构核验依据")),token);
        assertEquals(200,response.statusCode(),response.body());
        return json.readTree(response.body());
    }
    @Test void institutionApplicationNeedsNoResearcherRoleAndCompletesSupplementReviewAndSelection() throws Exception {
        String token=newAccount(),admin=login("admin","DemoPass2026!");
        var input=institutionInput(); String id=institutionDraft(token,input);
        assertFalse(request("GET","/api/reference",null,null).body().contains(input.get("name").toString()));
        institutionAction(id,"SUBMIT",token); institutionAction(id,"TAKE",admin);
        var more=institutionAction(id,"NEED_MORE_INFO",admin);
        input.put("country","中国 / 测试地区"); input.put("reason","补充后的完整机构资料依据");
        String edit=json.writeValueAsString(Map.of("version",more.get("version").asInt(),"details",input));
        assertEquals(200,request("POST","/api/institution-applications/"+id,edit,token).statusCode());
        assertEquals(409,request("POST","/api/institution-applications/"+id,edit,token).statusCode());
        institutionAction(id,"SUBMIT",token); institutionAction(id,"TAKE",admin); institutionAction(id,"APPROVE",admin);
        var detail=json.readTree(request("GET","/api/claims/"+id,null,token).body());
        assertEquals("APPROVED",detail.get("state").asText());
        assertEquals("中国 / 测试地区",detail.get("institution").get("country").asText());
        String approved=detail.get("institution").get("approvedInstitutionId").asText();
        assertEquals(1,db.count("SELECT COUNT(*) FROM institution WHERE id=? AND name=?",approved,input.get("name")));
        assertEquals(1,db.count("SELECT COUNT(*) FROM institution_profile WHERE institution_id=? AND country=?",approved,input.get("country")));
        var reference=json.readTree(request("GET","/api/reference",null,null).body()).get("institutions");
        assertTrue(reference.toString().contains(approved));
        assertFalse(reference.toString().contains("补充后的"));
        var me=json.readTree(request("GET","/api/auth/me",null,token).body());
        assertEquals("USER",me.get("role").asText());
        // The newly registered institution can now be selected for the existing identity-review flow.
        var identity=request("POST","/api/claims",json.writeValueAsString(Map.of("kind","IDENTITY","targetId",me.get("id").asText(),
            "contributionRole","","evidence","真实姓名：测试研究者\n所在单位：测试研究所\n工作与研究经历：认证机构："+approved+"；人工身份核验材料")),token);
        assertEquals(200,identity.statusCode(),identity.body());
        institutionAction(json.readTree(identity.body()).get("id").asText(),"SUBMIT",token);
        assertEquals(409,request("POST","/api/institution-applications/"+id,json.writeValueAsString(Map.of("version",detail.get("version").asInt(),"details",input)),token).statusCode());
    }
    @Test void institutionApplicationsValidateInputsAndProtectPrivateMaterialsAndState() throws Exception {
        String token=newAccount(),other=newAccount(),admin=login("admin","DemoPass2026!");
        var input=institutionInput(); String id=institutionDraft(token,input);
        assertEquals(401,request("POST","/api/institution-applications",json.writeValueAsString(input),null).statusCode());
        assertEquals(403,request("POST","/api/institution-applications",json.writeValueAsString(input),admin).statusCode());
        assertEquals(403,request("GET","/api/claims/"+id,null,other).statusCode());
        assertEquals(403,request("GET","/api/claims?review=true",null,other).statusCode());
        assertEquals(403,request("POST","/api/institution-applications/"+id,json.writeValueAsString(Map.of("version",0,"details",input)),other).statusCode());
        assertEquals(409,request("POST","/api/institution-applications",json.writeValueAsString(input),token).statusCode());
        for (var invalid:List.of(Map.of("website","javascript:alert(1)"),Map.of("website","https://user:pass@example.org"),
            Map.of("emailDomain","person@example.org"),Map.of("rorId","03vek6s53"),Map.of("name"," "),
            Map.of("country"," "),Map.of("reason"," "),Map.of("englishName","x".repeat(201)))) {
            var body=new LinkedHashMap<>(input); body.putAll(invalid);
            assertEquals(400,request("POST","/api/institution-applications",json.writeValueAsString(body),token).statusCode(),invalid.toString());
        }
        institutionAction(id,"SUBMIT",token);
        assertEquals(409,request("POST","/api/institution-applications/"+id,json.writeValueAsString(Map.of("version",1,"details",input)),token).statusCode());
        assertEquals(403,request("POST","/api/claims/"+id+"/actions",json.writeValueAsString(Map.of("version",1,"action","APPROVE","reason","forged","evidence","")),other).statusCode());
        institutionAction(id,"WITHDRAW",token);
        String replacement=institutionDraft(token,input);
        assertNotEquals(id,replacement);
        institutionAction(replacement,"SUBMIT",token); institutionAction(replacement,"TAKE",admin); institutionAction(replacement,"REJECT",admin);
        assertEquals(0,db.count("SELECT COUNT(*) FROM institution WHERE name=?",input.get("name")));
    }
    @Test void institutionNamesAndDomainsAreReviewedCandidatesWhileRorRemainsStrong() throws Exception {
        String token=newAccount(),admin=login("admin","DemoPass2026!");
        var original=institutionInput(); original.put("rorId","https://ror.org/03vek6s52");
        String id=institutionDraft(token,original);
        institutionAction(id,"SUBMIT",token); institutionAction(id,"TAKE",admin); institutionAction(id,"APPROVE",admin);
        for (var duplicate:List.of(Map.of("name","  "+original.get("name")+"  "),
            Map.of("name",original.get("englishName").toString().toUpperCase(Locale.ROOT)),
            Map.of("website",original.get("website").toString().replace("www.","")),
            Map.of("website","https://"+original.get("emailDomain")+"/"),Map.of("emailDomain",URI.create(original.get("website").toString()).getHost()))) {
            var input=institutionInput(); input.putAll(duplicate);
            var response=request("POST","/api/institution-applications",json.writeValueAsString(input),token);
            assertEquals(200,response.statusCode(),response.body());
            String candidate=json.readTree(response.body()).get("id").asText();
            var detail=json.readTree(request("GET","/api/claims/"+candidate,null,admin).body());
            assertFalse(detail.get("institution").get("duplicateCandidates").isEmpty());
            institutionAction(candidate,"SUBMIT",token);institutionAction(candidate,"TAKE",admin);
            assertEquals(409,portalDecision(candidate,admin,"").statusCode());
            assertEquals(200,portalDecision(candidate,admin,"DISTINCT").statusCode());
        }
        var strong=institutionInput();strong.put("rorId","03vek6s52");
        assertEquals(409,request("POST","/api/institution-applications",json.writeValueAsString(strong),token).statusCode());
        assertEquals(409,request("POST","/api/admin/institutions",json.writeValueAsString(Map.of("id","manual-"+Db.id(),"name",original.get("name"))),admin).statusCode());
    }

    @Test void outcomeAnnotationsPersistPrivatelyAndPreservePublicMetadata() throws Exception {
        var owner = ownedOutcome();
        var coauthor = ownedOutcome();
        var original = db.one("SELECT title,doi,revision FROM work WHERE id=?", owner.workId());
        var payload = json.readValue(annotationBody(owner,"  阅读重点  ","  本人贡献说明  ",7),Map.class);
        payload.put("doi","10.99999/forged");
        payload.put("userId",coauthor.userId());
        assertEquals(200,request("POST",annotationPath(owner),json.writeValueAsString(payload),owner.token()).statusCode());
        var mine = json.readTree(request("GET","/api/me/outcomes",null,owner.token()).body()).get(0);
        assertEquals("阅读重点",mine.get("personalTags").asText());
        assertEquals("本人贡献说明",mine.get("personalNote").asText());
        assertEquals(7,mine.get("displayOrder").asInt());
        assertEquals(1,mine.get("annotationVersion").asInt());
        var other = json.readTree(request("GET","/api/me/outcomes",null,coauthor.token()).body()).get(0);
        assertEquals("",other.get("personalNote").asText());
        assertEquals(original,db.one("SELECT title,doi,revision FROM work WHERE id=?",owner.workId()));
        var publicDetail = request("GET","/api/works/"+owner.workId(),null,null).body();
        assertFalse(publicDetail.contains("本人贡献说明"));
        assertEquals(1,db.count("SELECT COUNT(*) FROM audit_event WHERE actor_id=? AND object_id=? AND action='OUTCOME_ANNOTATION_UPDATED'",owner.userId(),owner.workId()));
    }

    @Test void outcomeAnnotationRejectsStaleEditsAndReplacedBindings() throws Exception {
        var owner = ownedOutcome();
        String stale = annotationBody(owner,"旧标签","旧说明",0);
        assertEquals(200,request("POST",annotationPath(owner),annotationBody(owner,"新标签","新说明",5),owner.token()).statusCode());
        assertEquals(409,request("POST",annotationPath(owner),stale,owner.token()).statusCode());
        String removed = annotationBody(owner,"撤销前","旧关联",0);
        db.update("DELETE FROM outcome_binding WHERE user_id=? AND work_id=?",owner.userId(),owner.workId());
        assertEquals(404,request("POST",annotationPath(owner),removed,owner.token()).statusCode());
        db.update("INSERT INTO outcome_binding(user_id,work_id,scholar_id,contribution_role) SELECT user_id,?,scholar_id,'AUTHOR' FROM portal_binding WHERE user_id=?",owner.workId(),owner.userId());
        assertEquals(409,request("POST",annotationPath(owner),stale,owner.token()).statusCode());
        assertEquals("",db.one("SELECT personal_note FROM outcome_binding WHERE user_id=? AND work_id=?",owner.userId(),owner.workId()).get("personalNote"));
    }

    @Test void outcomeAnnotationEnforcesRoleOwnershipAndInputLimits() throws Exception {
        var owner = ownedOutcome();
        String body = annotationBody(owner,"标签","说明",0);
        assertEquals(401,request("POST",annotationPath(owner),body,null).statusCode());
        String unrelated = newAccount();
        assertEquals(403,request("POST",annotationPath(owner),body,unrelated).statusCode());
        assertEquals(403,request("POST",annotationPath(owner),body,login("admin","DemoPass2026!")).statusCode());
        String id = json.readTree(request("GET","/api/auth/me",null,unrelated).body()).get("id").asText();
        db.update("UPDATE app_user SET role='RESEARCHER' WHERE id=?",id);
        assertEquals(404,request("POST",annotationPath(owner),body,unrelated).statusCode());
        for (String invalid : List.of(annotationBody(owner,"x".repeat(501),"",0),annotationBody(owner,"","x".repeat(4001),0),annotationBody(owner,"","",-1),annotationBody(owner,"","",100001)))
            assertEquals(400,request("POST",annotationPath(owner),invalid,owner.token()).statusCode());
        assertEquals(0,db.count("SELECT annotation_version FROM outcome_binding WHERE user_id=? AND work_id=?",owner.userId(),owner.workId()));
    }

    @Test void personalOutcomeOrderAndClearingFollowTheCurrentBinding() throws Exception {
        var owner = ownedOutcome();
        String secondWork = db.one("SELECT id FROM work WHERE id<>? AND lifecycle_state<>'DELETED' AND NOT EXISTS(SELECT 1 FROM work_redirect_current r WHERE r.source_id=work.id) ORDER BY id LIMIT 1",owner.workId()).get("id").toString();
        db.update("INSERT INTO outcome_binding(user_id,work_id,scholar_id,contribution_role) SELECT user_id,?,scholar_id,'AUTHOR' FROM portal_binding WHERE user_id=?",secondWork,owner.userId());
        assertEquals(200,request("POST",annotationPath(owner),annotationBody(owner,"置后","说明",99),owner.token()).statusCode());
        var list = json.readTree(request("GET","/api/me/outcomes",null,owner.token()).body());
        assertEquals(secondWork,list.get(0).get("id").asText());
        assertEquals(200,request("POST",annotationPath(owner),annotationBody(owner,"","",0),owner.token()).statusCode());
        assertEquals("",db.one("SELECT personal_tags FROM outcome_binding WHERE user_id=? AND work_id=?",owner.userId(),owner.workId()).get("personalTags"));
    }

    @Test void pagedApplicationsIncludeOnlyOwnerAndAdminSummaryRequiresAdmin() throws Exception {
        String token=newAccount(),other=newAccount();
        String owner=json.readTree(request("GET","/api/auth/me",null,token).body()).get("id").asText();
        String foreign=json.readTree(request("GET","/api/auth/me",null,other).body()).get("id").asText();
        for(int i=0;i<3;i++) {
            String id=Db.id(),user=i<2?owner:foreign;
            db.update("""
                INSERT INTO claim(id,user_id,kind,target_id,target_label,evidence,contribution_role,state,version,material_version,reason,created_at,updated_at)
                VALUES(?,?,'IDENTITY',?,'Test identity','Private evidence','','WITHDRAWN',1,1,'Test fixture',?,?)
                """,id,user,user,Db.now(),Db.now()+i);
        }
        var first=json.readTree(request("GET","/api/claims?page=0&size=1",null,token).body());
        var second=json.readTree(request("GET","/api/claims?page=1&size=1",null,token).body());
        assertEquals(2,first.get("total").asInt());assertEquals(1,first.get("items").size());
        assertEquals(owner,first.get("items").get(0).get("userId").asText());
        assertEquals(owner,second.get("items").get(0).get("userId").asText());
        assertNotEquals(first.get("items").get(0).get("id"),second.get("items").get(0).get("id"));
        assertEquals(0,json.readTree(request("GET","/api/claims?page=2&size=1",null,token).body()).get("items").size());
        assertEquals(2,json.readTree(request("GET","/api/claims",null,token).body()).size());
        assertEquals(400,request("GET","/api/claims?page=-1&size=1",null,token).statusCode());
        assertEquals(400,request("GET","/api/claims?page=0&size=101",null,token).statusCode());
        var statistics=request("GET","/api/admin/statistics",null,login("admin","DemoPass2026!"));
        assertEquals(200,statistics.statusCode(),statistics.body());
        var summary=json.readTree(statistics.body());
        assertTrue(summary.get("catalogTotal").asLong()>=64);
        assertEquals(summary.get("catalogTotal").asLong(),summary.get("realCatalogTotal").asLong()+summary.get("demoCatalogTotal").asLong());
        assertEquals(4,summary.get("byType").size());
    }
}
