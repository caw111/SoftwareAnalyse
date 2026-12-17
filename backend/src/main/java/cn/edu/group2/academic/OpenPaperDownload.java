package cn.edu.group2.academic;

import java.net.URI;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Allow a browser to save a published open PDF when its origin does not support CORS. */
@RestController
class OpenPaperDownload {
    private final CatalogService catalog;
    private final RegisteredSourceTransport transport;
    private final Semaphore slots=new Semaphore(3);

    OpenPaperDownload(CatalogService catalog,RegisteredSourceTransport transport) {
        this.catalog=catalog;
        this.transport=transport;
    }

    static boolean allows(URI uri) {
        if (!"https".equals(uri.getScheme()) || uri.getHost()==null || !uri.getHost().equals(uri.getRawAuthority())
            || uri.getRawFragment()!=null || uri.getRawPath()==null) return false;
        String path=uri.getRawPath();
        if ("journals.plos.org".equals(uri.getHost()))
            return path.matches("/[a-z]+/article/file") &&
                Objects.toString(uri.getRawQuery(),"").matches("id=10\\.1371/journal\\.[a-z]+\\.[0-9]+&type=printable");
        if (uri.getRawQuery()!=null) return false;
        return switch(uri.getHost()) {
            case "aclanthology.org" -> path.matches("/[a-zA-Z0-9][a-zA-Z0-9._-]{1,160}\\.pdf");
            case "www.nature.com" -> path.matches("/articles/[a-zA-Z0-9-]{1,100}\\.pdf");
            case "arxiv.org" -> path.startsWith("/pdf/") && PaperDocuments.allows(uri);
            default -> false;
        };
    }

    static Optional<URI> source(Map<String,Object> work,String raw) {
        if (!"PAPER".equals(work.get("type")) || !"OPEN".equals(work.get("oaStatus")) ||
            !"ACTIVE".equals(work.get("lifecycleState")) || !Boolean.FALSE.equals(work.get("simulated"))) return Optional.empty();
        try {
            if (raw.startsWith("https://arxiv.org/pdf/")) raw=raw.replaceFirst("\\.pdf$","");
            return Optional.of(URI.create(raw)).filter(OpenPaperDownload::allows);
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    @GetMapping("/api/works/{id}/open-pdf")
    ResponseEntity<byte[]> download(@PathVariable String id,@RequestParam long contentRevision) {
        // Always re-read current publication status. Never accept client-supplied URLs or forward cookies.
        var work=catalog.detail(id,null);
        if (!id.equals(work.get("id")) || !Long.valueOf(contentRevision).equals(work.get("contentRevision")))
            throw ApiException.conflict("论文版本已变化，请刷新后再下载");
        if (!(work.get("paperAccess") instanceof Map<?,?> access)) throw ApiException.notFound();
        URI uri=source(work,Objects.toString(access.get("oaPdfUrl"),"")).orElseThrow(ApiException::notFound);
        if (!slots.tryAcquire()) throw new ApiException(429,"PDF_BUSY","下载请求较多，请稍后重试");
        try {
            var response=transport.get(uri,Map.of("Accept","application/pdf","User-Agent","AcademicPlatform/0.7 (open paper download)"));
            if (response.status()!=200 || !PaperDocuments.matches("PDF",response.header("Content-Type"),response.body()))
                throw new ApiException(502,"INVALID_PDF","来源未返回可保存的 PDF");
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"paper.pdf\"")
                .header("X-Content-Type-Options","nosniff").cacheControl(CacheControl.noStore()).body(response.body());
        } catch (CrawlFailure failure) {
            if ("RESPONSE_TOO_LARGE".equals(failure.code)) throw new ApiException(413,"PDF_TOO_LARGE","文件超过 8 MiB，请到来源站保存");
            throw new ApiException(502,"PDF_UNAVAILABLE","暂时无法连接论文来源");
        } finally {slots.release();}
    }
}
