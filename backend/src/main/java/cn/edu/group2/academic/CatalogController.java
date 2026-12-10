package cn.edu.group2.academic;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.util.MultiValueMap;

@RestController
@RequestMapping("/api")
public class CatalogController {
    private final CatalogService catalog;
    private final PaperAccessService papers;
    private final SearchAgent searchAgent;
    CatalogController(CatalogService catalog,PaperAccessService papers,SearchAgent searchAgent) {this.catalog=catalog;this.papers=papers;this.searchAgent=searchAgent;}
    record ExpansionRequest(String q) {}
    @PostMapping("/works/expansions")
    Object expand(@RequestBody ExpansionRequest request) {return Map.of("queries",searchAgent.expand(request.q()));}
    @GetMapping("/papers/resolve") Object resolve(@RequestParam String doi,@RequestParam(defaultValue="real") String dataset,@RequestParam(required=false) Long revision) {
        return papers.resolve(doi,catalog.query("","","","","",null,null,dataset,"relevance",0,20,revision));
    }
    @GetMapping({"/works","/statistics"})
    Object search(jakarta.servlet.http.HttpServletRequest request,@RequestParam MultiValueMap<String,String> parameters) {
        var query=catalog.requestQuery(parameters);
        if(request.getRequestURI().endsWith("statistics")) return catalog.stats(query);
        var result=catalog.search(query);
        if(!searchAgent.enabled()) return result;
        var enhanced=new LinkedHashMap<>(result);
        enhanced.put("searchAgentEnabled",true);
        return enhanced;
    }
    @GetMapping("/works/{id}") Object detail(@PathVariable String id,@RequestParam(required=false) Long revision) {return catalog.detail(id,revision);}
    @GetMapping("/scholars") Object scholars(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="real") String dataset,@RequestParam(required=false) Integer page,@RequestParam(defaultValue="20") int size,
        @RequestParam(defaultValue="") String institution,@RequestParam(defaultValue="") String field,@RequestParam(defaultValue="profile") String fieldScope,@RequestParam(defaultValue="true") boolean includeDescendants,@RequestParam(required=false) Long revision) {
        return catalog.scholars(q,dataset,institution,field,fieldScope,includeDescendants,page,size,revision);
    }
    @GetMapping("/reference") Object reference(@RequestParam(required=false) Long revision) {return catalog.referenceData(revision);}
}
