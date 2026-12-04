package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class FieldTaxonomyController {
    private final AuthService auth;private final FieldTaxonomyService fields;
    FieldTaxonomyController(AuthService auth,FieldTaxonomyService fields) {this.auth=auth;this.fields=fields;}
    @GetMapping("/fields/tree") Object tree(@RequestParam(required=false) Long revision) {return fields.tree(revision);}
    @PostMapping("/admin/fields/tree") Object replace(HttpServletRequest request,@Valid @RequestBody FieldTaxonomyService.Replace input) {return fields.replace(input,auth.require(request));}
}
