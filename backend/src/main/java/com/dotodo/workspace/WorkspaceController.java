package com.dotodo.workspace;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.servlet.http.HttpServletRequest;
import com.dotodo.account.application.AuthService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/workspace")
public class WorkspaceController {
    public record SaveRequest(Long revision,@NotNull JsonNode data) {}
    private final WorkspaceService service;
    private final AuthService auth;
    public WorkspaceController(WorkspaceService service, AuthService auth) { this.service=service; this.auth=auth; }
    @GetMapping public WorkspaceService.Snapshot get(HttpServletRequest request) { return service.get(auth.account(request).getId()); }
    @GetMapping(value = "/widget", headers = "X-Dotodo-Widget=1")
    public WorkspaceService.Snapshot widget(@RequestParam String day, HttpServletRequest request) { return service.widget(auth.account(request).getId(), day); }
    @PostMapping(value = "/tasks/{id}/complete", consumes = "application/json")
    public WorkspaceService.Snapshot complete(@PathVariable String id, @RequestParam String day, HttpServletRequest request) { return service.completeFromWidget(auth.account(request).getId(), id, day); }
    @PutMapping public WorkspaceService.Snapshot save(@Valid @RequestBody SaveRequest body, HttpServletRequest request) { return service.save(auth.account(request).getId(), body.revision(),body.data()); }
}
