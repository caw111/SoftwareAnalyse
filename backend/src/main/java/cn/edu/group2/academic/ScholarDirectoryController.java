package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ScholarDirectoryController {
    private final AuthService auth;private final ScholarDirectoryService scholars;
    ScholarDirectoryController(AuthService auth,ScholarDirectoryService scholars) {this.auth=auth;this.scholars=scholars;}
    @GetMapping("/scholars/{id}/fields") Object fields(@PathVariable String id,@RequestParam(required=false) Long revision) {return scholars.fields(id,revision);}
    @PostMapping("/admin/scholars/{id}/fields") Object publish(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody ScholarDirectoryService.Fields input) {return scholars.publishFields(id,input,auth.require(request));}
}
