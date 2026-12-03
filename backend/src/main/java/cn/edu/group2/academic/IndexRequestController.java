package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/index-applications")
public class IndexRequestController {
    private final AuthService auth;
    private final IndexRequestService indexes;
    private final Db db;
    IndexRequestController(AuthService auth,IndexRequestService indexes,Db db) {this.auth=auth;this.indexes=indexes;this.db=db;}
    record Version(@NotNull @Min(0) Integer version) {}
    @PostMapping Object create(HttpServletRequest request,@Valid @RequestBody IndexRequestService.Details input) {return indexes.create(input,auth.require(request));}
    @PostMapping("/{id}") Object edit(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody IndexRequestService.Edit input) {return indexes.edit(id,input,auth.require(request));}
    @PostMapping("/{id}/precheck") Object precheck(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody Version input) {return indexes.precheck(id,input.version(),auth.require(request),true);}
    @PostMapping("/{id}/actions") Object action(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody IndexRequestService.Control input) {return indexes.control(id,input,auth.require(request));}
    @GetMapping("/{id}") Object detail(HttpServletRequest request,@PathVariable String id) {authorize(id,auth.require(request));return indexes.detail(id);}
    @GetMapping("/{id}/results") Object results(HttpServletRequest request,@PathVariable String id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {authorize(id,auth.require(request));return indexes.resultPage(id,page,size);}
    private void authorize(String id,AuthService.Actor actor) {
        var claim=db.one("SELECT user_id,kind FROM claim WHERE id=?",id);
        if(!claim.get("userId").equals(actor.id())&&!actor.role().equals("ADMIN")) throw ApiException.forbidden();
        if(!claim.get("kind").equals("INDEX")) throw ApiException.bad("请选择补采申请");
    }
}
