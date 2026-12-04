package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/statistics/tasks")
public class StatisticsTaskController {
    private final AuthService auth;
    private final StatisticsTaskService tasks;

    StatisticsTaskController(AuthService auth,StatisticsTaskService tasks) {
        this.auth=auth;this.tasks=tasks;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Object create(HttpServletRequest request,@RequestParam MultiValueMap<String,String> parameters,
                         @RequestBody(required=false) java.util.Map<String,Object> body) {
        var actor=auth.require(request);
        actor.admin();
        if(body!=null&&!body.isEmpty()) throw ApiException.bad("请在查询参数中提交统计筛选条件");
        return tasks.create(actor,parameters);
    }

    @GetMapping
    public Object list(HttpServletRequest request,@RequestParam(defaultValue="0") int page,
                       @RequestParam(defaultValue="20") int size) {
        return tasks.list(auth.require(request),page,size);
    }

    @GetMapping("/{id}")
    public Object detail(HttpServletRequest request,@PathVariable String id) {
        return tasks.detail(auth.require(request),id);
    }

    @PostMapping("/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Object retry(HttpServletRequest request,@PathVariable String id) {
        return tasks.retry(auth.require(request),id);
    }
}
