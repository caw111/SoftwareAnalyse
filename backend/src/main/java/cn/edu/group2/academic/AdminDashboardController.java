package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/dashboard")
public class AdminDashboardController {
    private final AdminDashboardService dashboard;private final AuthService auth;
    AdminDashboardController(AdminDashboardService dashboard,AuthService auth) {this.dashboard=dashboard;this.auth=auth;}
    @GetMapping Object summary(HttpServletRequest request) {return dashboard.summary(auth.require(request));}
    @GetMapping("/users")
    Object users(HttpServletRequest request, @RequestParam(defaultValue="") String q,
                 @RequestParam(defaultValue="") String role, @RequestParam(defaultValue="0") int page,
                 @RequestParam(defaultValue="20") int size) {
        return dashboard.users(q,role,page,size,auth.require(request));
    }
    @GetMapping("/claims") Object claims(HttpServletRequest request,@RequestParam(defaultValue="") String kind,@RequestParam(defaultValue="") String state,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return dashboard.claims(kind,state,page,size,auth.require(request));}
    @GetMapping("/index-attention") Object indexes(HttpServletRequest request,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return dashboard.indexAttention(page,size,auth.require(request));}
}
