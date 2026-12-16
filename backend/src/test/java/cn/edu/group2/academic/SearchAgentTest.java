package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class SearchAgentTest {
    @Test void sendsOnlyTheQueryToOllamaAndValidatesAndCachesItsCandidates() throws Exception {
        var json=new ObjectMapper();
        var noBaidu=new BaiduSearchTranslation(json,"","","");
        var calls=new AtomicInteger();
        var sent=new AtomicReference<JsonNode>();
        var output=new AtomicReference<>(json.writeValueAsString(Map.of("queries",List.of(
            "固体电池", "solid state batteries", "  твердотельные аккумуляторы  ", "!"))));
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        try {
            server.createContext("/api/chat",exchange->{
                try(exchange) {
                    calls.incrementAndGet();
                    sent.set(json.readTree(exchange.getRequestBody()));
                    byte[] response=json.writeValueAsBytes(Map.of("message",Map.of("content",output.get())));
                    exchange.sendResponseHeaders(200,response.length);
                    exchange.getResponseBody().write(response);
                }
            });
            server.start();
            var agent=new SearchAgent(json,"http://127.0.0.1:"+server.getAddress().getPort(),"local-fixture","en,zh-Hans,ru,de",noBaidu);
            var expected=List.of("solid state batteries","твердотельные аккумуляторы");
            assertEquals(expected,agent.expand("固体电池"));
            assertEquals(expected,agent.expand(" 固体电池 "));
            assertEquals(400,assertThrows(ApiException.class,()->agent.expand("固体电池",List.of("jp"))).status);
            assertEquals(List.of(),agent.expand("https://doi.org/10.1000/example"));
            assertEquals(1,calls.get());
            assertEquals("固体电池",sent.get().at("/messages/1/content").asText());
            assertTrue(sent.get().at("/messages/0/content").asText().contains("en, zh-Hans, ru, de"));
            assertEquals(4,sent.get().at("/format/properties/queries/maxItems").asInt());
            assertFalse(sent.get().path("stream").asBoolean());

            output.set("not structured JSON");
            var failure=assertThrows(ApiException.class,()->agent.expand("other query"));
            assertEquals(503,failure.status);
            output.set("{\"queries\":[\"autre terme\"]}");
            assertEquals(List.of("autre terme"),agent.expand("other query"));
        } finally { server.stop(0); }
        var disabled=new SearchAgent(json,"http://127.0.0.1:11434","","en,zh-Hans,ru",noBaidu);
        assertFalse(disabled.enabled());
        assertEquals("SEARCH_AGENT_DISABLED",assertThrows(ApiException.class,()->disabled.expand("固体电池")).code);
    }

    @Test void baiduApiKeyEnablesExpansionWithoutAnAppId() throws Exception {
        var json=new ObjectMapper();
        var targets=new ArrayList<String>();
        var auth=new AtomicReference<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        try {
            server.createContext("/ait/api/agent/text/translate",exchange->{
                try(exchange) {
                    auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                    var request=json.readTree(exchange.getRequestBody());
                    String target=request.path("to").asText();
                    targets.add(target);
                    Map<String,Object> result=request.path("q").asText().equals("bad credential")
                        ? Map.of("error_code","54001")
                        : Map.of("from","zh","trans_result",List.of(Map.of("dst",switch(target) {
                            case "en" -> "solid state battery";
                            case "jp" -> "全固体電池";
                            case "fra" -> "batterie solide";
                            default -> "твердотельная батарея";
                        })));
                    byte[] response=json.writeValueAsBytes(result);
                    exchange.sendResponseHeaders(200,response.length);
                    exchange.getResponseBody().write(response);
                }
            });
            server.start();
            var origin=URI.create("http://127.0.0.1:"+server.getAddress().getPort());
            var baidu=new BaiduSearchTranslation(json,"fixture-api-key","","",origin);
            var agent=new SearchAgent(json,"http://127.0.0.1:11434","","en,zh-Hans,ru",baidu);
            assertTrue(agent.enabled());
            assertEquals(List.of("solid state battery","твердотельная батарея"),agent.expand("固态电池"));
            assertEquals(List.of("en","ru"),targets);
            assertEquals(List.of("en","zh","ru"),agent.defaultLanguages());
            assertTrue(agent.canTranslate("固态电池"));
            assertFalse(agent.canTranslate("10.1234/example"));
            assertFalse(agent.canTranslate("arXiv:2401.01234"));
            assertFalse(agent.canTranslate("  "));
            var custom=List.of("jp","fra");
            assertEquals(List.of("全固体電池","batterie solide"),agent.expand("固态电池",custom));
            assertEquals(List.of("全固体電池","batterie solide"),agent.expand("固态电池",custom));
            assertEquals(List.of("solid state battery","твердотельная батарея"),agent.expand("固态电池"));
            for(var invalid:List.of(List.<String>of(),List.of("auto"),List.of("not-code"),List.of("en","en"),
                    List.of("jp","kor","fra","en","de"),java.util.Arrays.asList("ru",null))) {
                assertEquals(400,assertThrows(ApiException.class,()->agent.expand("固态电池",invalid)).status);
            }
            assertEquals(List.of("en","ru","jp","fra"),targets);
            assertEquals("Bearer fixture-api-key",auth.get());
            assertEquals("BAIDU_TRANSLATION_AUTH",assertThrows(ApiException.class,()->agent.expand("bad credential")).code);
        } finally { server.stop(0); }
    }

    @Test void catalogContainsOnlySupportedTranslationTargets() {
        var targets=BaiduSearchTranslation.LANGUAGES;
        assertEquals(201,targets.size());
        assertFalse(targets.containsKey("auto"));
        assertEquals("法语",targets.get("fra").zh());
        assertEquals("Traditional Chinese",targets.get("cht").en());
        assertTrue(targets.values().stream().allMatch(l->l.code().matches("[a-z]{2,3}")&&!l.zh().isBlank()&&!l.en().isBlank()));
    }

    @Test void baiduStandardTranslationSignsTheOriginalTextAndSendsFormData() throws Exception {
        var json=new ObjectMapper();
        var parameters=new AtomicReference<Map<String,String>>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        try {
            server.createContext("/api/trans/vip/translate",exchange->{
                try(exchange) {
                    var fields=new HashMap<String,String>();
                    String request=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                    for(String pair:request.split("&")) {
                        String[] parts=pair.split("=",2);
                        fields.put(parts[0],URLDecoder.decode(parts[1],StandardCharsets.UTF_8));
                    }
                    parameters.set(fields);
                    byte[] response=json.writeValueAsBytes(Map.of("from","zh","trans_result",List.of(Map.of("dst","C++ concurrency"))));
                    exchange.sendResponseHeaders(200,response.length);
                    exchange.getResponseBody().write(response);
                }
            });
            server.start();
            var origin=URI.create("http://127.0.0.1:"+server.getAddress().getPort());
            var baidu=new BaiduSearchTranslation(json,"","fixture-app","fixture-secret",origin);
            var agent=new SearchAgent(json,"","","en",baidu);
            assertTrue(agent.enabled());
            assertEquals(List.of("C++ concurrency"),agent.expand("C++ 并发"));
            var signed=parameters.get();
            assertEquals("C++ 并发",signed.get("q"));
            assertEquals("fixture-app",signed.get("appid"));
            assertEquals("en",signed.get("to"));
            String input=signed.get("appid")+signed.get("q")+signed.get("salt")+"fixture-secret";
            assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(input.getBytes(StandardCharsets.UTF_8))),signed.get("sign"));
            assertFalse(signed.containsValue("fixture-secret"));
        } finally { server.stop(0); }
    }
}
