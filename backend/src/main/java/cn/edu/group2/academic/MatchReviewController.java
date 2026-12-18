package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/matches")
public class MatchReviewController {
    private final AuthService auth;private final MatchReviewService service;
    MatchReviewController(AuthService auth,MatchReviewService service) {this.auth=auth;this.service=service;}
    @GetMapping("/sources") Object sources(HttpServletRequest request,@RequestParam(defaultValue="PERSON") String kind,@RequestParam(defaultValue="") String workId,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="false") boolean quick) {
        return service.sources(kind,workId,page,size,quick,auth.require(request));
    }
    @GetMapping("/candidates") Object candidates(HttpServletRequest request,@RequestParam String kind,@RequestParam(defaultValue="") String alias,@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="real") String dataset,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return service.candidates(kind,alias,q,dataset,page,size,auth.require(request));}
    @GetMapping Object reviews(HttpServletRequest request,@RequestParam(defaultValue="") String kind,@RequestParam(defaultValue="OPEN") String state,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return service.reviews(kind,state,page,size,auth.require(request));}
    @PostMapping Object create(HttpServletRequest request,@Valid @RequestBody MatchReviewService.Create input) {return service.create(input,auth.require(request));}
    @GetMapping("/{id}") Object detail(HttpServletRequest request,@PathVariable String id) {return service.detail(id,auth.require(request));}
    @PostMapping("/{id}") Object decide(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody MatchReviewService.Decision input) {return service.decide(id,input,auth.require(request));}
    @PostMapping("/{id}/refresh") Object refresh(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody MatchReviewService.Refresh input) {return service.refresh(id,input,auth.require(request));}
}
