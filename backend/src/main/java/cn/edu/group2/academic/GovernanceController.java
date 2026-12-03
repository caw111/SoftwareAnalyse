package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class GovernanceController {
    private final AuthService auth;private final GovernanceService governance;private final CorrectionService corrections;
    GovernanceController(AuthService auth,GovernanceService governance,CorrectionService corrections) {this.auth=auth;this.governance=governance;this.corrections=corrections;}
    @GetMapping("/works/{id}/correction-template") Object template(@PathVariable String id) {return governance.template(id);}
    @PostMapping("/correction-applications") Object create(HttpServletRequest request,@Valid @RequestBody CorrectionService.Details input) {return corrections.create(input,auth.require(request));}
    @PostMapping("/correction-applications/{id}") Object edit(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody CorrectionService.Edit input) {return corrections.edit(id,input,auth.require(request));}
    @PostMapping("/admin/works/{id}/revision") Object revise(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody GovernanceService.Revision input) {return governance.revise(id,input,auth.require(request));}
    @PostMapping("/admin/works/{id}/lock") Object lock(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody GovernanceService.Lock input) {return governance.lock(id,input,auth.require(request));}
    @GetMapping("/admin/works/{id}/changes") Object changes(HttpServletRequest request,@PathVariable String id) {return governance.changes(id,auth.require(request));}
    @GetMapping("/admin/quality/conflicts/{id}") Object conflict(HttpServletRequest request,@PathVariable String id) {return governance.conflict(id,auth.require(request));}
    @PostMapping("/admin/quality/conflicts/{id}") Object decision(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody GovernanceService.Decision input) {return governance.decide(id,input,auth.require(request));}
}
