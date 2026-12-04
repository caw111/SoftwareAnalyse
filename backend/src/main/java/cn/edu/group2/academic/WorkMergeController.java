package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class WorkMergeController {
    private final WorkMergeService merges;private final AuthService auth;
    WorkMergeController(WorkMergeService merges,AuthService auth) {this.merges=merges;this.auth=auth;}
    @GetMapping("/admin/work-merges/preview") Object preview(HttpServletRequest r,@RequestParam String source,@RequestParam String target) {return merges.preview(source,target,auth.require(r));}
    @PostMapping("/admin/work-merges") Object merge(HttpServletRequest r,@Valid @RequestBody WorkMergeService.Merge input) {return merges.merge(input,auth.require(r));}
    @GetMapping("/admin/works/{id}/merges") Object history(HttpServletRequest r,@PathVariable String id) {return merges.history(id,auth.require(r));}
    @GetMapping("/me/outcome-merge-archives") Object archive(HttpServletRequest r) {return merges.archive(auth.require(r));}
}
