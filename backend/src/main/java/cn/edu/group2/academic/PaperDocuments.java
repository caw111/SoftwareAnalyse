package cn.edu.group2.academic;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
class PaperDocuments {
    static final String HOST="https://arxiv.org";
    private static final Pattern ID=Pattern.compile("(?:[0-9]{4}\\.[0-9]{4,5}|[a-z-]+(?:\\.[A-Za-z-]+)?/[0-9]{7})(?:v[1-9][0-9]{0,3})?");
    private static final long DAY=86_400_000L, LEASE=90_000L;
    private static final Map<String,String> HEADERS=Map.of("User-Agent","AcademicPlatform/0.7 (paper archive)");
    record Selection(String paper,String format,boolean scheduled,boolean fetchNow) {}
    private final Db db;
    private final ObjectMapper json;
    private final RegisteredSourceTransport transport;
    private final TransactionTemplate transactions;
    private final boolean workerEnabled;

    PaperDocuments(Db db,ObjectMapper json,RegisteredSourceTransport transport,PlatformTransactionManager manager,
        @Value("${app.crawl.worker-enabled:true}") boolean workerEnabled) {
        this.db=db;this.json=json;this.transport=transport;this.transactions=new TransactionTemplate(manager);this.workerEnabled=workerEnabled;
    }

    static boolean allows(URI uri) {
        if(!"https".equals(uri.getScheme())||!"arxiv.org".equals(uri.getHost())||uri.getPort()!=-1||uri.getUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null) return false;
        String path=uri.getRawPath();
        return "/robots.txt".equals(path)||path!=null&&path.matches("/(?:html|pdf)/"+ID.pattern());
    }

    private static String arxivId(String url) {
        try {
            var uri=URI.create(url);
            if(!"https".equals(uri.getScheme())||!"arxiv.org".equals(uri.getHost())||uri.getUserInfo()!=null||uri.getPort()!=-1) return "";
            String id=uri.getRawPath().replaceFirst("^/(?:abs|html|pdf)/","").replaceFirst("\\.pdf$","");
            return ID.matcher(id).matches()?id:"";
        } catch(IllegalArgumentException ex) {return "";}
    }

    Map<String,Object> select(Selection input,AuthService.Actor actor) {
        actor.admin();
        if(input.paper()==null||input.paper().isBlank()||input.paper().length()>500||!Set.of("HTML","PDF").contains(Objects.toString(input.format(),""))) throw ApiException.bad("请提供论文 DOI 或库内 ID，并选择 HTML 或 PDF");
        String key=CatalogService.exactKey(input.paper().strip().toLowerCase(Locale.ROOT));
        boolean stop=!input.fetchNow()&&!input.scheduled();
        var eligible=stop?"":" AND lifecycle_state='ACTIVE' AND oa_status='OPEN'";
        var works=db.rows("SELECT id,doi,details_json FROM work WHERE (id=? OR doi=?) AND type='PAPER' AND NOT simulated"+eligible+" ORDER BY id LIMIT 1",key,key);
        if(works.isEmpty()) throw ApiException.bad("请先收录有开放获取来源的论文");
        var work=works.getFirst();
        String id=work.get("id").toString();
        return transactions.execute(tx->{
            lock();
            var existing=db.rows("SELECT claim_until,source_url FROM paper_document WHERE work_id=? AND format=?",id,input.format());
            long now=Db.now();
            if(!existing.isEmpty()&&CrawlStore.num(existing.getFirst(),"claimUntil")>now) throw ApiException.conflict("此文件正在采集，请稍后刷新");
            if(stop) {
                if(!existing.isEmpty()) db.update("UPDATE paper_document SET scheduled=FALSE,next_run_at=NULL,state=CASE WHEN state IN ('QUEUED','RUNNING') THEN 'STOPPED' ELSE state END WHERE work_id=? AND format=?",id,input.format());
                return Map.of("workId",id);
            }
            var access=json.readTree(work.get("detailsJson").toString()).path("paperAccess");
            String arxiv=arxivId(access.path("oaLandingPage").asText(""));
            if(arxiv.isEmpty()) arxiv=arxivId(access.path("oaPdfUrl").asText(""));
            String doi=Objects.toString(work.get("doi"),"");
            if(arxiv.isEmpty()&&doi.startsWith("10.48550/arxiv.")) arxiv=arxivId(HOST+"/abs/"+doi.substring("10.48550/arxiv.".length()));
            if(arxiv.isEmpty()) throw ApiException.bad("当前全文采集支持库中有 arXiv 开放版本的论文");
            String url=HOST+"/"+input.format().toLowerCase(Locale.ROOT)+"/"+arxiv;
            if(existing.isEmpty()) {
                if(db.count("SELECT COUNT(*) FROM paper_document")>=256) throw ApiException.conflict("全文采集已达到 256 个文件上限");
                db.update("INSERT INTO paper_document(work_id,format,source_url,scheduled,next_run_at,claim_until,attempt,state) VALUES(?,?,?,?,?,0,0,'QUEUED')",id,input.format(),url,input.scheduled(),now);
            } else {
                if(!url.equals(existing.getFirst().get("sourceUrl"))) db.update("""
                    UPDATE paper_document SET content_base64=NULL,checksum=NULL,byte_count=NULL,fetched_at=NULL,
                        last_checked_at=NULL,etag=NULL,last_modified=NULL,metadata_json=NULL WHERE work_id=? AND format=?
                    """,id,input.format());
                db.update("UPDATE paper_document SET source_url=?,scheduled=?,next_run_at=?,attempt=0,state='QUEUED' WHERE work_id=? AND format=?",url,input.scheduled(),now,id,input.format());
            }
            return Map.of("workId",id);
        });
    }

    List<Map<String,Object>> list() {
        var rows=db.rows("""
            SELECT d.work_id,d.format,d.source_url,d.scheduled,d.next_run_at,d.state,d.last_checked_at,
                d.fetched_at,d.byte_count,d.checksum,d.metadata_json,w.title FROM paper_document d JOIN work w ON w.id=d.work_id
            ORDER BY d.work_id,d.format
            """);
        for(var row:rows) {
            var data=row.remove("metadataJson");
            if(data!=null) row.put("metadata",json.readTree(data.toString()));
        }
        return rows;
    }

    Map<String,Object> file(String id,String format) {
        return db.one("SELECT content_base64 FROM paper_document WHERE work_id=? AND format=? AND content_base64 IS NOT NULL",id,format);
    }

    private long lock() {
        return CrawlStore.num(db.one("SELECT next_request_at FROM paper_document_gate WHERE id=1 FOR UPDATE"),"nextRequestAt");
    }

    @Scheduled(fixedRate=15_000)
    public void tick() {
        if(!workerEnabled) return;
        var job=transactions.execute(tx->{
            long next=lock(),now=Db.now();
            if(next>now) return null;
            var due=db.rows("""
                SELECT d.work_id,d.format,d.source_url,d.etag,d.last_modified,d.scheduled,d.attempt,d.checksum,w.lifecycle_state,w.oa_status
                FROM paper_document d JOIN work w ON w.id=d.work_id
                WHERE d.next_run_at<=? AND d.claim_until<=? ORDER BY d.next_run_at,d.work_id,d.format LIMIT 1
                """,now,now);
            if(due.isEmpty()) return null;
            var row=due.getFirst();
            if(!"ACTIVE".equals(row.get("lifecycleState"))||!"OPEN".equals(row.get("oaStatus"))) {
                db.update("UPDATE paper_document SET scheduled=FALSE,next_run_at=NULL,state='SOURCE_CHANGED' WHERE work_id=? AND format=?",row.get("workId"),row.get("format"));
                return null;
            }
            db.update("UPDATE paper_document_gate SET next_request_at=? WHERE id=1",now+LEASE);
            db.update("UPDATE paper_document SET claim_until=?,state='RUNNING' WHERE work_id=? AND format=?",now+LEASE,row.get("workId"),row.get("format"));
            row.put("claimUntil",now+LEASE);
            return row;
        });
        if(job==null) return;
        try {finish(job,fetch(job),null);}
        catch(CrawlFailure e) {finish(job,null,e);}
    }

    private RegisteredSourceTransport.Response fetch(Map<String,Object> job) {
        URI target=URI.create(CrawlStore.str(job,"sourceUrl"));
        var robots=transport.get(URI.create(HOST+"/robots.txt"),HEADERS);
        checkStatus(robots);
        String policy=new String(robots.body(),StandardCharsets.UTF_8);
        if(robots.status()!=200||!policy.toLowerCase(Locale.ROOT).contains("user-agent:")||!CrossrefClient.robotsAllows(policy,target.getRawPath()))
            throw new CrawlFailure("ROBOTS_DENIED","arXiv robots 未允许该路径",false);
        try {Thread.sleep(15_000);} catch(InterruptedException e) {
            Thread.currentThread().interrupt();throw new CrawlFailure("INTERRUPTED","采集被中断",true);
        }
        var headers=new HashMap<>(HEADERS);
        if(job.get("etag")!=null) headers.put("If-None-Match",job.get("etag").toString());
        if(job.get("lastModified")!=null) headers.put("If-Modified-Since",job.get("lastModified").toString());
        var response=transport.get(target,headers);
        checkStatus(response);
        if(response.status()==304&&job.get("checksum")!=null) return response;
        if(response.status()!=200||!matches(CrawlStore.str(job,"format"),response.header("Content-Type"),response.body()))
            throw new CrawlFailure("FORMAT_UNAVAILABLE","来源未返回指定格式的全文",false);
        return response;
    }

    private static void checkStatus(RegisteredSourceTransport.Response response) {
        int status=response.status();
        if(status==429||status>=500) throw new CrawlFailure("SOURCE_BUSY","arXiv 暂时无法提供全文",true,CrossrefClient.retryAfter(response.header("Retry-After")),false);
        if(status==401||status==403) throw new CrawlFailure("SOURCE_DENIED","arXiv 拒绝访问",false);
    }

    static boolean matches(String format,String mediaType,byte[] body) {
        if(body.length==0||body.length>RegisteredSourceTransport.MAX_BYTES) return false;
        String type=mediaType.toLowerCase(Locale.ROOT).split(";",2)[0].strip();
        if(format.equals("PDF")) return Set.of("application/pdf","application/octet-stream").contains(type)&&body.length>=5&&new String(body,0,5,StandardCharsets.US_ASCII).equals("%PDF-");
        if(!format.equals("HTML")||!type.equals("text/html")) return false;
        String html=new String(body,StandardCharsets.UTF_8);
        return html.contains("ltx_document")&&html.contains("ltx_title_document");
    }

    static Map<String,Object> metadata(String format,byte[] body) {
        var result=new LinkedHashMap<String,Object>();
        if(format.equals("PDF")) {
            try(var document=Loader.loadPDF(body,"",null,null,IOUtils.createTempFileOnlyStreamCache())) {
                var info=document.getDocumentInformation();
                addMetadata(result,"title",info.getTitle());
                addMetadata(result,"author",info.getAuthor());
                result.put("pages",document.getNumberOfPages());
            } catch(IOException e) {throw new CrawlFailure("FORMAT_UNAVAILABLE","PDF 无法读取文档属性",false);}
        } else {
            var document=Jsoup.parse(new String(body,0,Math.min(body.length,262_144),StandardCharsets.UTF_8));
            String title=document.select("meta[name=citation_title]").attr("content");
            if(title.isBlank()) title=document.select(".ltx_title_document").text();
            addMetadata(result,"title",title);
            var authors=document.select("meta[name=citation_author]").stream().limit(40).map(e->e.attr("content")).filter(s->!s.isBlank()).toList();
            addMetadata(result,"author",String.join(", ",authors));
            addMetadata(result,"publicationDate",document.select("meta[name=citation_publication_date]").attr("content"));
        }
        return result;
    }

    private static void addMetadata(Map<String,Object> result,String key,String value) {
        if(value==null||value.isBlank()) return;
        String cleaned=value.strip();
        result.put(key,cleaned.substring(0,cleaned.offsetByCodePoints(0,Math.min(500,cleaned.codePointCount(0,cleaned.length())))));
    }

    private void finish(Map<String,Object> job,RegisteredSourceTransport.Response response,CrawlFailure error) {
        long now=Db.now();int attempts=error==null?0:(int)CrawlStore.num(job,"attempt")+1;
        Long due=CrawlStore.flag(job,"scheduled")?now+DAY:null;
        if(error!=null&&error.retryable&&attempts<3) due=Math.max(now+3_600_000L,error.retryAt);
        if(error!=null&&error.retryAt>now) db.update("UPDATE paper_document_gate SET next_request_at=? WHERE id=1 AND next_request_at<?",error.retryAt,error.retryAt);
        if(attempts>=3) attempts=0;
        if(response!=null&&response.status()==200) {
            byte[] body=response.body();
            String metadata=json.writeValueAsString(metadata(CrawlStore.str(job,"format"),body));
            db.update("""
                UPDATE paper_document SET last_checked_at=?,fetched_at=?,next_run_at=?,claim_until=0,attempt=0,state='AVAILABLE',
                    byte_count=?,checksum=?,etag=?,last_modified=?,content_base64=?,metadata_json=? WHERE work_id=? AND format=? AND claim_until=?
                """,now,now,due,body.length,checksum(body),header(response,"ETag",1000),header(response,"Last-Modified",200),Base64.getEncoder().encodeToString(body),metadata,job.get("workId"),job.get("format"),job.get("claimUntil"));
        } else {
            db.update("UPDATE paper_document SET last_checked_at=?,next_run_at=?,claim_until=0,attempt=?,state=? WHERE work_id=? AND format=? AND claim_until=?",
                now,due,attempts,error==null?"AVAILABLE":error.code,job.get("workId"),job.get("format"),job.get("claimUntil"));
        }
    }

    private static String header(RegisteredSourceTransport.Response response,String name,int maximum) {
        String value=response.header(name);return value.isBlank()||value.length()>maximum||value.chars().anyMatch(Character::isISOControl)?null:value;
    }

    private static String checksum(byte[] bytes) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
}
