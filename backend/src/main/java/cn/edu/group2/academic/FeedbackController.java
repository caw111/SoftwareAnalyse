package cn.edu.group2.academic;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class FeedbackController {
    private final FeedbackService feedback;private final AuthService auth;
    FeedbackController(FeedbackService feedback,AuthService auth) {this.feedback=feedback;this.auth=auth;}
    private AuthService.Actor optional(HttpServletRequest request) {return request.getHeader("Authorization")==null?null:auth.require(request);}
    @GetMapping("/feedback/challenge") Object challenge(HttpServletRequest request) {return feedback.challenge(FeedbackService.clientKey(request.getRemoteAddr()));}
    @PostMapping("/feedback") Object create(HttpServletRequest request,@Valid @RequestBody FeedbackService.Create input) {return feedback.create(input,optional(request),FeedbackService.clientKey(request.getRemoteAddr()));}
    @GetMapping("/me/feedback") Object mine(HttpServletRequest request,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return feedback.mine(auth.require(request),page,size);}
    @GetMapping("/feedback/{id}") Object detail(HttpServletRequest request,@PathVariable String id) {return feedback.detail(id,auth.require(request),null);}
    @PostMapping("/feedback/{id}/status") Object status(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody FeedbackService.Receipt input) {return feedback.detail(id,optional(request),input.receipt());}
    @PostMapping("/feedback/{id}/supplement") Object supplement(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody FeedbackService.Supplement input) {return feedback.supplement(id,input,optional(request));}
    @GetMapping("/admin/feedback") Object queue(HttpServletRequest request,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="") String state) {
        return feedback.queue(auth.require(request),page,size,state);
    }
    @PostMapping("/admin/feedback/{id}") Object action(HttpServletRequest request,@PathVariable String id,@Valid @RequestBody FeedbackService.Action input) {return feedback.action(id,input,auth.require(request));}
}
