package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/outcome-applications")
public class OutcomeApplicationController {
    private final AuthService auth;
    private final OutcomeApplicationService applications;
    OutcomeApplicationController(AuthService auth,OutcomeApplicationService applications) {this.auth=auth;this.applications=applications;}
    @PostMapping Object create(HttpServletRequest request,@Valid @RequestBody OutcomeApplicationService.Details input) {
        return applications.create(input,auth.require(request));
    }
    @PostMapping("/{id}") Object edit(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody OutcomeApplicationService.Edit input) {
        return applications.edit(id,input,auth.require(request));
    }
}
