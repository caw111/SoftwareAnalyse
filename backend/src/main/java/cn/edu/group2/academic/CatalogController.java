package cn.edu.group2.academic;

import org.springframework.web.bind.annotation.*;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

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
    Object search(jakarta.servlet.http.HttpServletRequest request,@RequestParam MultiValueMap<String,String> parameters) {
        if(request.getRequestURI().endsWith("statistics")) return catalog.stats(catalog.requestQuery(parameters));
        boolean preferred=SearchCriteria.bool(parameters,"preferExact",false);
        var filters=new LinkedMultiValueMap<>(parameters);
        filters.remove("preferExact");
        var query=catalog.requestQuery(filters);
        return preferred?catalog.searchPreferredExact(query):catalog.search(query);
    }
    @GetMapping("/works/{id}") Object detail(@PathVariable String id,@RequestParam(required=false) Long revision) {return catalog.detail(id,revision);}
    @GetMapping("/scholars") Object scholars(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="real") String dataset,@RequestParam(required=false) Integer page,@RequestParam(defaultValue="20") int size,
        @RequestParam(defaultValue="") String institution,@RequestParam(defaultValue="") String field,@RequestParam(defaultValue="profile") String fieldScope,@RequestParam(defaultValue="true") boolean includeDescendants,@RequestParam(required=false) Long revision) {
        return catalog.scholars(q,dataset,institution,field,fieldScope,includeDescendants,page,size,revision);
    }
    @GetMapping("/reference") Object reference(@RequestParam(required=false) Long revision) {return catalog.referenceData(revision);}
}
