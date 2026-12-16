package cn.edu.group2.academic;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
final class BaiduSearchTranslation {
    private static final URI ORIGIN=URI.create("https://fanyi-api.baidu.com");
    private static final Duration STANDARD_INTERVAL=Duration.ofMillis(1050);
    record Language(String code,String zh,String en) {}
    // Baidu target codes (not ISO codes). https://ai.baidu.com/ai-doc/MT/4kqryjku9#语种列表
    static final Map<String,Language> LANGUAGES=loadLanguages();

    private static Map<String,Language> loadLanguages() {
        try(var input=BaiduSearchTranslation.class.getResourceAsStream("/baidu-languages.tsv");
            var reader=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))) {
            return reader.lines().map(line->{
                String[] fields=line.split("\\t");
                return new Language(fields[0],fields[1],fields[2]);
            }).collect(Collectors.toUnmodifiableMap(Language::code,language->language));
        } catch(IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final URI endpoint;
    private final String apiKey;
    private final String appId;
    private final String secret;
    private long lastStandardRequest;

    @Autowired
    BaiduSearchTranslation(ObjectMapper json,@Value("${app.search-agent.baidu.api-key}") String apiKey,
                           @Value("${app.search-agent.baidu.app-id}") String appId,
                           @Value("${app.search-agent.baidu.secret-key}") String secret) {
        this(json,apiKey,appId,secret,ORIGIN);
    }

    BaiduSearchTranslation(ObjectMapper json,String apiKey,String appId,String secret,URI origin) {
        this.json=json;
        this.apiKey=apiKey.strip();
        this.appId=appId.strip();
        this.secret=secret.strip();
        if(this.apiKey.codePoints().anyMatch(cp->cp<=32||cp>=127))
            throw new IllegalArgumentException("百度翻译 API Key 格式无效");
        endpoint=origin.resolve(this.apiKey.isEmpty()?"/api/trans/vip/translate":"/ait/api/agent/text/translate");
    }

    boolean enabled() {return !apiKey.isEmpty()||(!appId.isEmpty()&&!secret.isEmpty());}

    // SearchAgent serializes translation calls for this provider. The standard tier allows one request per second.
    List<String> translate(String query,List<String> languages) throws IOException,InterruptedException {
        long deadline=System.nanoTime()+Duration.ofSeconds(12).toNanos();
        var translations=new ArrayList<String>();
        String source="auto";
        for(String target:languages) {
            if(target.equals(source)) continue;
            if(apiKey.isEmpty()) waitForStandardSlot();
            long remaining=deadline-System.nanoTime();
            if(remaining<=0) throw new IOException("Baidu translation timed out");
            var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofNanos(remaining)).header("Accept","application/json");
            if(apiKey.isEmpty()) {
                request.header("Content-Type","application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(signedForm(query,source,target)));
            } else {
                request.header("Content-Type","application/json").header("Authorization","Bearer "+apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("q",query,"from",source,"to",target))));
            }
            var response=http.send(request.build(),HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()==401||response.statusCode()==403) throw authenticationFailed();
            if(response.statusCode()==429) throw rateLimited();
            if(response.statusCode()!=200||response.body().length()>32_768) throw new IOException("Invalid Baidu response");
            var result=json.readTree(response.body());
            String error=result.path("error_code").asText("");
            if(List.of("52003","54001","58000","58002").contains(error)) throw authenticationFailed();
            if(List.of("54003","54005").contains(error)) throw rateLimited();
            var entries=result.path("trans_result");
            if(!entries.isArray()||entries.isEmpty()) throw new IOException("Missing Baidu translation");
            String translated=entries.valueStream().map(entry->entry.path("dst").asText("")).collect(Collectors.joining(" ")).strip();
            if(!translated.isEmpty()) translations.add(translated);
            String from=result.path("from").asText("");
            if(from.matches("[a-z]{2,3}")) source=from;
        }
        return translations;
    }

    private void waitForStandardSlot() throws InterruptedException {
        long wait=STANDARD_INTERVAL.toNanos()-(System.nanoTime()-lastStandardRequest);
        if(lastStandardRequest!=0&&wait>0) Thread.sleep(Duration.ofNanos(wait));
        lastStandardRequest=System.nanoTime();
    }

    private String signedForm(String query,String source,String target) {
        String salt=Long.toString(ThreadLocalRandom.current().nextLong(1,Long.MAX_VALUE));
        String sign=HexFormat.of().formatHex(digest(appId+query+salt+secret));
        return Map.of("appid",appId,"q",query,"from",source,"to",target,"salt",salt,"sign",sign).entrySet().stream()
            .map(entry->entry.getKey()+"="+URLEncoder.encode(entry.getValue(),StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }

    private static byte[] digest(String text) {
        try {
            return MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch(java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("MD5 is required for Baidu standard translation",ex);
        }
    }

    static String languageCode(String tag) {
        String normalized=tag.toLowerCase(Locale.ROOT);
        if(List.of("zh-hant","zh-tw","zh-hk","zh-mo").contains(normalized)) return "cht";
        String language=normalized.split("-",2)[0];
        return switch(language) {
            case "ar" -> "ara";
            case "es" -> "spa";
            case "fr" -> "fra";
            case "ja" -> "jp";
            case "ko" -> "kor";
            case "sv" -> "swe";
            case "uk" -> "ukr";
            case "vi" -> "vie";
            default -> language;
        };
    }

    private static ApiException authenticationFailed() {
        return new ApiException(503,"BAIDU_TRANSLATION_AUTH","百度翻译鉴权失败，请核对后台凭据和翻译服务开通状态");
    }

    private static ApiException rateLimited() {
        return new ApiException(429,"BAIDU_TRANSLATION_BUSY","百度翻译请求过于频繁，请稍后重试");
    }
}
