package cn.edu.group2.academic;

import java.util.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="app.teams.enabled",matchIfMissing=true)
@RequestMapping("/api/teams")
public class TeamController {
    private final CollaborationService service;
    private final AuthService auth;
    private final TeamInvitationStream streams;

    TeamController(CollaborationService service,AuthService auth,TeamInvitationStream streams){this.service=service;this.auth=auth;this.streams=streams;}
    @ModelAttribute void headers(HttpServletResponse response){response.setHeader("Cache-Control","private, no-store");}
    record Team(@NotBlank @Size(max=120) String title,@Size(max=600) String summary,Boolean discoverable,String dataset){}
    record Change(@NotBlank String action,@NotNull Long version,@Size(max=100) String username,String access,
                  @Size(max=100) List<String> workIds,Long revision,@Size(max=100) String section,
                  String workId,@Size(max=5000) String content,@Size(max=10) String due,String entryId) {
        public Change {section=Objects.toString(section,"").strip();}
    }
    @GetMapping Object groups(HttpServletRequest req,@RequestParam String dataset) {
        return service.groups(auth.require(req).id(),dataset);
    }
    @GetMapping("/{id}/invitees") Object invitees(@PathVariable String id,@RequestParam String q,HttpServletRequest req){
        return service.invitees(id,auth.require(req).id(),q);
    }
    @GetMapping("/invitations") Object invitations(HttpServletRequest req){
        return service.invitations(auth.require(req).id());
    }
    @GetMapping("/invitations/stream")
    SseEmitter stream(HttpServletRequest req,HttpServletResponse response) throws java.io.IOException {
        var user=auth.require(req);
        response.setHeader("X-Accel-Buffering","no");
        return streams.subscribe(user.id());
    }
    // Navigation and logout cancel the event stream. The response is already committed.
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    void disconnected() {}

    @PostMapping Object create(HttpServletRequest req,@RequestBody @Valid Team team){
        return service.create(auth.require(req).id(),team.dataset(),team.title(),Objects.toString(team.summary(),""),Boolean.TRUE.equals(team.discoverable()));
    }
    @GetMapping("/{id}") Object read(@PathVariable String id,HttpServletRequest req){
        return service.read(id,auth.require(req).id());
    }
    @PostMapping("/{id}") Object modify(@PathVariable String id,@RequestBody @Valid Change c,HttpServletRequest req){
        return service.change(id,auth.require(req).id(),c);
    }
    @DeleteMapping("/{id}")
    Object dissolve(@PathVariable String id,@RequestParam long version,HttpServletRequest req){
        return service.dissolve(id,auth.require(req).id(),version);
    }
}
