package cn.edu.group2.academic;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class CatalogController {
    private final CatalogService catalog;
    private final PaperAccessService papers;
    CatalogController(CatalogService catalog,PaperAccessService papers) {this.catalog=catalog;this.papers=papers;}
    @GetMapping("/papers/resolve") Object resolve(@RequestParam String doi,@RequestParam(defaultValue="real") String dataset,@RequestParam(required=false) Long revision) {
        return papers.resolve(doi,catalog.query("","","","","",null,null,dataset,"relevance",0,20,revision));
    }
    @GetMapping({"/works","/statistics"})
    Object search(jakarta.servlet.http.HttpServletRequest request,
        @RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String type,
        @RequestParam(defaultValue="") String scholar,@RequestParam(defaultValue="") String institution,
        @RequestParam(defaultValue="") String field,@RequestParam(required=false) Integer from,@RequestParam(required=false) Integer to,
        @RequestParam(defaultValue="real") String dataset,@RequestParam(defaultValue="relevance") String sort,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) Long revision,@RequestParam(defaultValue="false") boolean excludeRetracted) {
        var query=catalog.query(q,type,scholar,institution,field,from,to,dataset,sort,page,size,revision).withoutRetracted(excludeRetracted);
        return request.getRequestURI().endsWith("statistics")?catalog.stats(query):catalog.search(query);
    }
    @GetMapping("/works/{id}") Object detail(@PathVariable String id,@RequestParam(required=false) Long revision) {return catalog.detail(id,revision);}
    @GetMapping("/scholars") Object scholars(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="real") String dataset) {return catalog.scholars(q,dataset);}
    @GetMapping("/reference") Object reference() {return catalog.referenceData();}
}
