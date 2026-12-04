package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class LifecycleController {
    private final LifecycleService lifecycle;private final AuthService auth;
    LifecycleController(LifecycleService lifecycle,AuthService auth) {this.lifecycle=lifecycle;this.auth=auth;}
    @GetMapping("/lifecycle") Object list(HttpServletRequest request,@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String state,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return lifecycle.list(q,state,page,size,auth.require(request));}
    @GetMapping("/works/{id}/lifecycle") Object history(HttpServletRequest request,@PathVariable String id) {return lifecycle.history(id,auth.require(request));}
    @PostMapping("/works/{id}/lifecycle") Object action(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody LifecycleService.Action input) {return lifecycle.action(id,input,auth.require(request));}
}
