package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class PersonalStatisticsController {
    private final PersonalStatisticsService statistics;
    private final AuthService auth;
    PersonalStatisticsController(PersonalStatisticsService statistics,AuthService auth) {this.statistics=statistics;this.auth=auth;}
    @GetMapping("/scholars/{id}/portal") Object portal(@PathVariable String id,@RequestParam(defaultValue="confirmed") String section,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,@RequestParam(required=false) Long revision) {
        return statistics.portal(id,section,page,size,revision);
    }
    @GetMapping("/me/statistics") Object mine(HttpServletRequest request,@RequestParam(defaultValue="real") String dataset) {
        return statistics.mine(auth.require(request),dataset);
    }
}
