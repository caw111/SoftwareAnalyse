package cn.edu.group2.academic;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** Only explicitly requested intent parsing and public-abstract reading use this client. */
@Service
final class DeepSeekClient {
    private final ObjectMapper json;
    private final Db db;
    private final TransactionTemplate tx;
    private final URI endpoint;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final Semaphore slots=new Semaphore(2);
    private final String key;
    private final int dailyLimit;
    final String model;

    @Autowired
    DeepSeekClient(ObjectMapper json,Environment env,Db db,TransactionTemplate tx) {
        this(json,env,db,tx,URI.create("https://api.deepseek.com/chat/completions"));
    }

    DeepSeekClient(ObjectMapper json,Environment env,Db db,TransactionTemplate tx,URI endpoint) {
        this.json=json;
        this.db=db;
        this.tx=tx;
        this.endpoint=endpoint;
        key=env.getProperty("app.deepseek.enabled",Boolean.class,false)
            ?env.getProperty("app.deepseek.api-key","").strip():"";
        model=env.getProperty("app.deepseek.model","deepseek-flash").strip();
        dailyLimit=env.getProperty("app.deepseek.daily-limit",Integer.class,100);
    }

    boolean enabled() {return !key.isBlank()&&!model.isBlank()&&dailyLimit>0;}

    String complete(String system,String user,int maxTokens,Duration timeout,Runnable reserveProject) {
        if(!enabled()||!slots.tryAcquire())throw new ApiException(503,"MODEL_BUSY","模型不可用或繁忙，请稍后重试");
        try {
            var messages=List.of(Map.of("role","system","content",system),Map.of("role","user","content",user));
            var body=Map.of("model",model,"messages",messages,"response_format",Map.of("type","json_object"),
                "thinking",Map.of("type","disabled"),"stream",false,"temperature",0,"max_tokens",maxTokens);
            var request=HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("Authorization","Bearer "+key).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();

            // Reserve both budgets in one short transaction. Never hold a lock during the network call.
            tx.executeWithoutResult(status->{
                long day=LocalDate.now(ZoneId.of("Asia/Shanghai")).toEpochDay();
                db.update("""
                    INSERT INTO federated_search_budget(source,window_day,requests,next_request_at,lease_until)
                    VALUES('DeepSeek',?,0,0,0) ON CONFLICT DO NOTHING
                    """,day);
                if(db.update("""
                    UPDATE federated_search_budget SET requests=CASE WHEN window_day=? THEN requests+1 ELSE 1 END,
                        window_day=? WHERE source='DeepSeek' AND (window_day<>? OR requests<?)
                    """,day,day,day,dailyLimit)!=1)
                    throw new ApiException(429,"MODEL_LIMIT","今日模型调用次数已用完，可改用本地处理");
                reserveProject.run();
            });
            var response=http.send(request,HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()==429)throw new ApiException(429,"MODEL_LIMIT","模型限流，请稍后重试");
            if(response.statusCode()!=200||response.body().length()>65536)throw new IOException();
            var choice=json.readTree(response.body()).at("/choices/0");
            var content=choice.at("/message/content");
            if(!"stop".equals(choice.path("finish_reason").asText(""))||!content.isString()||content.asText().isBlank())
                throw new IOException();
            return content.asText();
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(503,"INTERRUPTED","任务已中断");
        } catch(IOException|JacksonException e) {
            throw new ApiException(503,"MODEL_RESPONSE","未获得可用的模型响应，已保留已完成部分");
        } finally {
            slots.release();
        }
    }
}
