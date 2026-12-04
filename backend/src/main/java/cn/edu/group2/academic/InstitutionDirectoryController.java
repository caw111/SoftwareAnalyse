package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class InstitutionDirectoryController {
    private final InstitutionDirectoryService directory;private final AuthService auth;
    InstitutionDirectoryController(InstitutionDirectoryService directory,AuthService auth) {this.directory=directory;this.auth=auth;}
    @GetMapping("/institutions") Object page(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="all") String state,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) Long revision) {return directory.page(q,state,page,size,revision);}
    @GetMapping("/institutions/{id}") Object detail(@PathVariable String id,@RequestParam(required=false) Long revision) {return directory.detail(id,revision);}
    @GetMapping("/admin/institutions/{id}/history") Object history(HttpServletRequest request,@PathVariable String id) {return directory.history(id,auth.require(request));}
    @PostMapping("/admin/institution-register") Object register(HttpServletRequest request,@Valid @RequestBody InstitutionDirectoryService.Register input) {return directory.register(input,auth.require(request));}
    @PostMapping("/admin/institutions/{id}/edit") Object edit(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody InstitutionDirectoryService.Edit input) {return directory.edit(id,input,auth.require(request));}
    @PostMapping("/admin/institutions/{id}/state") Object state(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody InstitutionDirectoryService.State input) {return directory.state(id,input,auth.require(request));}
    @GetMapping("/admin/institution-merges/preview") Object preview(HttpServletRequest request,@RequestParam String source,@RequestParam String target) {return directory.preview(source,target,auth.require(request));}
    @PostMapping("/admin/institution-merges") Object merge(HttpServletRequest request,@Valid @RequestBody InstitutionDirectoryService.Merge input) {return directory.merge(input,auth.require(request));}
}
