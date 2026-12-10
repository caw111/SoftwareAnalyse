package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.net.http.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:openalex-quota;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}", "spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true", "management.server.port=0", "app.crawl.openalex-api-key=test-project-quota",
    "OPENALEX_QUOTA_MASTER_KEY=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
class OpenAlexQuotaTest {
    static final String ME = "/api/me/openalex-quota";
    static final String ADMIN = "/api/admin/crawl/openalex-quotas";
    static final String PERSONAL_KEY = "test-private-quota";
    static final URI ENDPOINT = URI.create("https://api.openalex.org/rate-limit");
    @Autowired Db db;
    @Autowired AuthService auth;
    @Autowired ObjectMapper json;
    @MockitoBean OpenAlexTransport transport;
    @LocalServerPort int port;
    final HttpClient http = HttpClient.newHttpClient();
    String admin, member, other;

    @BeforeEach void sessions() {
        admin = session("ADMIN");
        member = session("USER");
        other = session("RESEARCHER");
    }
    @AfterEach void close() { http.close(); }

    String session(String role) {
        String name = "quota-" + Db.id().substring(0, 16);
        String id = auth.createUser(name, "FixturePassword2026", name, role);
        String token = Db.id();
        db.update("INSERT INTO auth_session(token_hash,user_id,expires_at) VALUES (?,?,?)", AuthService.hash(token), id, Db.now()+180_000);
        return token;
    }
    HttpResponse<String> call(String method, String path, String token, Object body) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path));
        if (token != null) req.header("Authorization", "Bearer "+token);
        req.header("Content-Type","application/json").method(method, body == null ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }
    JsonNode ok(String method, String path, String token, Object body) throws Exception {
        var reply = call(method, path, token, body);
        assertEquals(200, reply.statusCode());
        assertFalse(reply.body().contains(PERSONAL_KEY));
        assertFalse(reply.body().contains("test-project-quota"));
        return json.readTree(reply.body());
    }
    OpenAlexTransport.Response quota(double spent, String reset) {
        return new OpenAlexTransport.Response(200, Map.of(), json.writeValueAsString(Map.of(
            "api_key", PERSONAL_KEY, "rate_limit", Map.of("daily_budget_usd",1,"daily_used_usd",spent,
            "daily_remaining_usd",1-spent,"resets_at",reset))));
    }

    @Test void onlyOwnersCanAuthorizeAndRevokeAndOnlyAdminsCanRefreshOtherAccounts() throws Exception {
        assertEquals(401,call("GET",ADMIN,null,null).statusCode());
        assertEquals(403,call("GET",ADMIN,member,null).statusCode());
        assertEquals(400,call("PUT",ME,member,Map.of("apiKey",PERSONAL_KEY,"consent",false)).statusCode());
        verifyNoInteractions(transport);
        String reset = Instant.now().plusSeconds(1800).toString();
        when(transport.get(eq(ENDPOINT),anyMap())).thenAnswer(invocation -> {
            Map<String,String> headers = invocation.getArgument(1);
            return switch (headers.get("Authorization")) {
                case "Bearer test-private-quota" -> quota(.125,reset);
                case "Bearer test-project-quota" -> quota(1,reset);
                default -> throw new AssertionError("Unexpected credential");
            };
        });
        var binding = ok("PUT",ME,member,Map.of("apiKey",PERSONAL_KEY,"consent",true));
        String id = binding.get("id").asText();
        assertEquals(0.875,binding.get("dailyRemainingUsd").asDouble());
        assertFalse(db.one("SELECT sealed_key FROM openalex_quota_account WHERE id=?",id)
            .get("sealedKey").toString().contains(PERSONAL_KEY));
        assertFalse(ok("GET",ME,other,null).get("bound").asBoolean());
        assertTrue(ok("GET",ADMIN,admin,null).toString().contains(id));
        var project = ok("POST",ADMIN+"/project/refresh",admin,null);
        assertEquals(0,project.get("dailyRemainingUsd").asDouble());
        assertEquals(1,project.get("dailyUsedUsd").asDouble());
        assertEquals(403,call("POST",ADMIN+"/"+id+"/refresh",other,null).statusCode());
        assertEquals(404,call("POST",ME+"/refresh",other,null).statusCode());
        assertEquals(0.875,ok("POST",ME+"/refresh",member,null).get("dailyRemainingUsd").asDouble());
        var refreshed = ok("POST",ADMIN+"/"+id+"/refresh",admin,null);
        assertEquals("OK",refreshed.get("status").asText());
        assertEquals(Instant.parse(reset).toEpochMilli(),refreshed.get("resetsAt").asLong());
        assertTrue(refreshed.get("checkedAt").asLong()>0);
        ok("DELETE",ME,other,null);
        assertTrue(ok("GET",ME,member,null).get("bound").asBoolean());
        ok("DELETE",ME,member,null);
        assertFalse(ok("GET",ADMIN,admin,null).toString().contains(id));
        assertEquals(404,call("POST",ADMIN+"/"+id+"/refresh",admin,null).statusCode());
        verify(transport,times(4)).get(eq(ENDPOINT),anyMap());
        verifyNoMoreInteractions(transport);
    }

    @Test void previouslyCheckedBalanceExpiresAtReset() throws Exception {
        var yesterday = quota(.125,Instant.now().minusSeconds(10).toString());
        when(transport.get(eq(ENDPOINT),anyMap())).thenReturn(yesterday);
        var result = ok("POST",ADMIN+"/project/refresh",admin,null);
        assertEquals("EXPIRED",result.get("status").asText());
        assertTrue(result.get("dailyRemainingUsd").isNull());
        assertTrue(result.get("checkedAt").asLong()>0);
    }

    @Test void encryptionUsesRandomNoncesAndRejectsMissingWrongOrSwappedKeys() {
        var vault = new OpenAlexQuotaKeys("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        var otherVault = new OpenAlexQuotaKeys("AQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        String sealed = vault.seal("alice",PERSONAL_KEY);
        assertNotEquals(sealed,vault.seal("alice",PERSONAL_KEY));
        assertEquals(PERSONAL_KEY,vault.open("alice",sealed));
        assertThrows(ApiException.class,() -> vault.open("bob",sealed));
        assertThrows(ApiException.class,() -> otherVault.open("alice",sealed));
        assertThrows(ApiException.class,() -> new OpenAlexQuotaKeys("").seal("alice",PERSONAL_KEY));
    }

    @Test void upstreamFailuresNeverExposeSecretsOrReturnZeroAsUnknown() throws Exception {
        when(transport.get(eq(ENDPOINT),anyMap())).thenReturn(
            new OpenAlexTransport.Response(403,Map.of(),PERSONAL_KEY),
            new OpenAlexTransport.Response(200,Map.of(),"{\"rate_limit\":{\"daily_budget_usd\":1}}"),
            new OpenAlexTransport.Response(503,Map.of(),PERSONAL_KEY));
        var invalid = call("PUT",ME,member,Map.of("apiKey",PERSONAL_KEY,"consent",true));
        assertEquals(422,invalid.statusCode());
        assertFalse(invalid.body().contains(PERSONAL_KEY));
        assertFalse(ok("GET",ME,member,null).get("bound").asBoolean());
        for (String status : List.of("INVALID_RESPONSE","UPSTREAM_UNAVAILABLE")) {
            var result = ok("POST",ADMIN+"/project/refresh",admin,null);
            assertEquals(status,result.get("status").asText());
            for (String field : List.of("dailyBudgetUsd","dailyUsedUsd","dailyRemainingUsd","resetsAt")) {
                assertTrue(result.path(field).isNull());
            }
            assertTrue(result.get("checkedAt").asLong()>0);
        }
    }
}
