package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/catalog-retention")
public class CatalogRetentionController {
    private final AuthService auth;private final CatalogReleaseService releases;
    CatalogRetentionController(AuthService auth,CatalogReleaseService releases) {this.auth=auth;this.releases=releases;}
    public record Reclaim(@NotBlank @Size(max=2000) String reason) {}
    @GetMapping Object policy(HttpServletRequest request) {return releases.policy(auth.require(request));}
    @PostMapping("/reclaim") Object reclaim(HttpServletRequest request,@Valid @RequestBody Reclaim input) {return releases.reclaim(auth.require(request),input.reason());}
}
