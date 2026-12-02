package cn.edu.group2.academic;

import java.net.URI;
import java.util.*;
import java.util.concurrent.*;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class CrossrefProbe {
    private final CrawlStore store;
    private final CrossrefClient client;
    private final CrossrefTransport transport;
    private final boolean enabled;
    private final ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore capacity=new Semaphore(2);
    CrossrefProbe(CrawlStore store,CrossrefClient client,CrossrefTransport transport,@Value("${app.crawl.precheck-enabled:true}") boolean enabled) {
        this.store=store;this.client=client;this.transport=transport;this.enabled=enabled;
    }
    @PreDestroy void close() {pool.shutdownNow();}
    Map<String,Object> check(Map<String,Object> task) {
        if(!enabled) return unavailable("DISABLED","当前环境未启用外部预检查，本地校验仍有效，可提交人工审核");
        if(!capacity.tryAcquire()) return unavailable("SOURCE_BUSY","预检查繁忙，请稍后检查或提交人工审核");
        var future=pool.submit(()->{try {return execute(task);}finally {capacity.release();}});
        try {return future.get(6,TimeUnit.SECONDS);}
        catch(TimeoutException ex) {future.cancel(true);return unavailable("TIMEOUT","外部预检查超时，未据此判为无数据，可继续人工审核");}
        catch(InterruptedException ex) {future.cancel(true);Thread.currentThread().interrupt();return unavailable("INTERRUPTED","外部预检查已中断");}
        catch(ExecutionException ex) {
            if(ex.getCause() instanceof CrawlFailure failure) {
                if(failure.code.equals("DOI_NOT_FOUND")) return Map.of("code","NO_DATA","message","Crossref暂未返回该DOI，需管理员核对","checkedAt",Db.now(),"matches",List.of());
                return unavailable(failure.code,failure.getMessage());
            }
            return unavailable("UNAVAILABLE","外部预检查暂不可用，保留申请供人工审核");
        }
    }
    private static Map<String,Object> unavailable(String reason,String message) {return Map.of("code","UNAVAILABLE","reason",reason,"message",message,"checkedAt",Db.now(),"matches",List.of());}
    private Map<String,Object> execute(Map<String,Object> task) {
        String token=store.acquireProbe();
        try {
            URI uri=client.requestUri(task);String robotsUrl=CrossrefClient.ENDPOINT+"/robots.txt";
            var robots=store.cached(robotsUrl);String policy;
            if(robots!=null&&CrawlStore.num(robots,"expiresAt")>Db.now()) policy=CrawlStore.str(robots,"body");
            else {
                var headers=client.headers();headers.put("Accept","text/plain");
                var response=request(token,URI.create(robotsUrl),headers);
                if(response.status()==404||response.status()==410) policy="";
                else if(response.status()==200&&!response.body().stripLeading().startsWith("<")) policy=response.body();
                else {client.requireSuccess(response,task);throw new CrawlFailure("ROBOTS_DENIED","robots无法核验，暂不执行外部预检查",false);}
                store.cacheProbe(token,robotsUrl,new CrossrefTransport.Response(200,response.headers(),policy),Db.now()+86_400_000);
            }
            if(!CrossrefClient.robotsAllows(policy,uri.getRawPath())) throw new CrawlFailure("ROBOTS_DENIED","来源robots不允许该查询",false);
            var cached=store.cached(uri.toString());var headers=client.headers();
            if(cached!=null) {
                if(!CrawlStore.str(cached,"etag").isBlank()) headers.put("If-None-Match",CrawlStore.str(cached,"etag"));
                if(!CrawlStore.str(cached,"lastModified").isBlank()) headers.put("If-Modified-Since",CrawlStore.str(cached,"lastModified"));
            }
            var response=request(token,uri,headers);String body=response.body();
            if(response.status()==304&&cached!=null) {
                body=CrawlStore.str(cached,"body");
                if(response.header("Cache-Control").toLowerCase(Locale.ROOT).contains("no-store")) store.cacheProbe(token,uri.toString(),response,0);
            }
            else {
                client.requireSuccess(response,task);
                if(!response.header("Content-Type").toLowerCase(Locale.ROOT).contains("json")) throw new CrawlFailure("NON_JSON","来源没有返回有效JSON",false);
                store.cacheProbe(token,uri.toString(),response,Db.now()+300_000);
            }
            var page=client.parse(task,uri.toString(),body,response);
            var matches=page.works().stream().map(work->Map.of("doi",work.doi(),"title",work.title(),"venue",Objects.toString(work.venue(),""),"date",Objects.toString(work.date(),""))).toList();
            boolean ambiguous=CrawlStore.str(task,"doi").isBlank()&&store.directScope(task).kind().equals("PAPER")&&matches.size()>1;
            return Map.of("code",matches.isEmpty()?(page.finished()?"NO_DATA":"NO_MATCH_IN_PREVIEW"):ambiguous?"AMBIGUOUS":"FOUND","message",matches.isEmpty()?"当前有界预览未找到可用匹配，不能代替最终完整扫描":ambiguous?"存在多个同名候选，须人工核对":"已找到来源候选；预览不等于审核或收录完成",
                "checkedAt",Db.now(),"matches",matches,"received",page.received(),"excluded",page.exclusions().size(),"previewOnly",true);
        } finally {
            boolean interrupted=Thread.interrupted();
            try {store.releaseProbe(token);}finally {if(interrupted) Thread.currentThread().interrupt();}
        }
    }
    private CrossrefTransport.Response request(String token,URI uri,Map<String,String> headers) {
        long wait=store.reserveProbeRequest(token);
        try {if(wait>0) Thread.sleep(wait);}catch(InterruptedException ex) {Thread.currentThread().interrupt();throw new CrawlFailure("INTERRUPTED","预检查已中断",true);}
        var response=transport.get(uri,headers);
        long retry=CrossrefClient.retryAfter(response.header("Retry-After"));if(retry>0) store.probeRate(token,retry);
        try {
            double interval=Double.parseDouble(response.header("X-Rate-Limit-Interval").replace("s","")),limit=Double.parseDouble(response.header("X-Rate-Limit-Limit"));
            if(interval>0&&limit>0) {long delay=(long)Math.ceil(interval*1000/limit);store.probeRate(token,delay>Long.MAX_VALUE-Db.now()?Long.MAX_VALUE:Db.now()+delay);}
        } catch(NumberFormatException ignored) { }
        return response;
    }
}
