package ph.trackph.milestone.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.bind.annotation.*;
import ph.trackph.milestone.dto.request.DecisionRequest;
import ph.trackph.milestone.dto.request.EndDateChangeRequest;
import ph.trackph.milestone.dto.response.EndDateRequestResponse;
import ph.trackph.milestone.service.EndDateRequestService;
import ph.trackph.milestone.util.ApiResponse;
import java.util.List;

@RestController
@Tag(name = "End Date Requests", description = "Moving a set project end date, early finishes included. An ADMIN approves; the history is public.")
public class EndDateRequestController {
    private final EndDateRequestService service;

    @GetMapping("/api/v1/projects/{projectId}/end-date-requests")
    @Operation(summary = "Every end-date request for a project, newest first (public)")
    public ResponseEntity<ApiResponse<List<EndDateRequestResponse>>> history(@PathVariable Long projectId) {
        return ResponseEntity.ok(ApiResponse.success(service.history(projectId)));
    }

    @PostMapping("/api/v1/projects/{projectId}/end-date-requests")
    @Operation(summary = "Ask to move the end date (owning agency); an ADMIN's change applies at once")
    public ResponseEntity<ApiResponse<EndDateRequestResponse>> request(@PathVariable Long projectId, @Valid @RequestBody EndDateChangeRequest request,
                                                                       Authentication auth) {
        boolean isAdmin = auth.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN"));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("End date request saved", service.request(projectId, request, (Long) auth.getPrincipal(), isAdmin)));
    }

    @GetMapping("/api/v1/end-date-requests/pending")
    @Operation(summary = "Requests waiting for a decision, oldest first (ADMIN only)")
    public ResponseEntity<ApiResponse<List<EndDateRequestResponse>>> pending() {
        return ResponseEntity.ok(ApiResponse.success(service.pending()));
    }

    @PostMapping("/api/v1/end-date-requests/{requestId}/approve")
    @Operation(summary = "Approve and apply a request (ADMIN only)")
    public ResponseEntity<ApiResponse<EndDateRequestResponse>> approve(@PathVariable Long requestId, @Valid @RequestBody(required = false) DecisionRequest decision,
                                                                       Authentication auth) {
        return ResponseEntity.ok(ApiResponse.success("Approved", service.approve(requestId, decision == null ? null : decision.note(), (Long) auth.getPrincipal())));
    }

    @PostMapping("/api/v1/end-date-requests/{requestId}/reject")
    @Operation(summary = "Reject a request with a public note (ADMIN only)")
    public ResponseEntity<ApiResponse<EndDateRequestResponse>> reject(@PathVariable Long requestId, @Valid @RequestBody DecisionRequest decision, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.success("Rejected", service.reject(requestId, decision.note(), (Long) auth.getPrincipal())));
    }

    public EndDateRequestController(final EndDateRequestService service) {
        this.service = service;
    }
}
