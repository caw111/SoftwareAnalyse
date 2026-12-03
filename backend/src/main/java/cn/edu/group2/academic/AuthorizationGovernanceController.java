package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class AuthorizationGovernanceController {
    private final AuthService auth;private final AuthorizationGovernanceService governance;
    AuthorizationGovernanceController(AuthService auth,AuthorizationGovernanceService governance) {this.auth=auth;this.governance=governance;}
    @GetMapping("/admin/authorizations") Object list(HttpServletRequest r,@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return governance.list(q,page,size,auth.require(r));}
    @GetMapping("/admin/authorizations/{userId}") Object detail(HttpServletRequest r,@PathVariable String userId) {return governance.detail(userId,auth.require(r));}
    @PostMapping("/admin/authorizations/{userId}") Object revoke(HttpServletRequest r,@PathVariable String userId,@Valid @RequestBody AuthorizationGovernanceService.Revoke input) {return governance.revoke(userId,input,auth.require(r));}
    @GetMapping("/me/outcome-archives") Object archives(HttpServletRequest r) {return governance.archive(auth.require(r));}
}
