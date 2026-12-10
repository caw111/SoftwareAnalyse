package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

@RestController
class OpenAlexQuotaController {
    private final AuthService auth;
    private final OpenAlexQuotaService quotas;
    OpenAlexQuotaController(AuthService auth, OpenAlexQuotaService quotas) {
        this.auth = auth;
        this.quotas = quotas;
    }
    record Binding(String apiKey, boolean consent) {
        @Override public String toString() { return "OpenAlex quota binding"; }
    }
    @ModelAttribute void privateResponse(HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
    }
    @GetMapping("/api/me/openalex-quota")
    Object mine(HttpServletRequest request) { return quotas.mine(auth.require(request).id()); }

    @PutMapping("/api/me/openalex-quota")
    Object bind(HttpServletRequest request, @RequestBody Binding body) {
        return quotas.bind(auth.require(request).id(),body);
    }
    @DeleteMapping("/api/me/openalex-quota")
    Object revoke(HttpServletRequest request) { return quotas.revoke(auth.require(request).id()); }
    @PostMapping("/api/me/openalex-quota/refresh")
    Object refreshMine(HttpServletRequest request) { return quotas.refreshMine(auth.require(request).id()); }

    @GetMapping("/api/admin/crawl/openalex-quotas")
    Object accounts(HttpServletRequest request) {
        auth.require(request).admin();
        return quotas.accounts();
    }
    @PostMapping("/api/admin/crawl/openalex-quotas/{id}/refresh")
    Object refresh(HttpServletRequest request, @PathVariable String id) {
        auth.require(request).admin();
        return quotas.refresh(id);
    }
}
