package ph.trackph.milestone.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.bind.annotation.*;
import ph.trackph.milestone.dto.request.MilestoneRequest;
import ph.trackph.milestone.dto.response.MilestoneResponse;
import ph.trackph.milestone.service.MilestoneService;
import ph.trackph.milestone.util.ApiResponse;
import java.util.List;
import java.util.Map;

@RestController
@Tag(name = "Milestones", description = "Milestone tracking and progress reporting")
public class MilestoneController {
    private final MilestoneService milestoneService;

    @GetMapping("/api/v1/projects/{projectId}/milestones")
    @Operation(summary = "List milestones for a project")
    public ResponseEntity<ApiResponse<List<MilestoneResponse>>> listByProject(@PathVariable Long projectId) {
        return ResponseEntity.ok(ApiResponse.success(milestoneService.findByProject(projectId)));
    }

    @PostMapping("/api/v1/projects/{projectId}/milestones")
    @Operation(summary = "Add a milestone to a project (owning agency or ADMIN only)")
    public ResponseEntity<ApiResponse<MilestoneResponse>> create(@PathVariable Long projectId, @Valid @RequestBody MilestoneRequest request, Authentication auth) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Milestone created", milestoneService.create(projectId, request, (Long) auth.getPrincipal(), isAdmin(auth))));
    }

    @GetMapping("/api/v1/milestones/{id}")
    @Operation(summary = "Get milestone by ID")
    public ResponseEntity<ApiResponse<MilestoneResponse>> get(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(milestoneService.findById(id)));
    }

    @PutMapping("/api/v1/milestones/{id}")
    @Operation(summary = "Update milestone details (owning agency or ADMIN only)")
    public ResponseEntity<ApiResponse<MilestoneResponse>> update(@PathVariable Long id, @Valid @RequestBody MilestoneRequest request, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.success("Updated", milestoneService.update(id, request, (Long) auth.getPrincipal(), isAdmin(auth))));
    }

    @PostMapping("/api/v1/milestones/{id}/report")
    @Operation(summary = "Submit a progress report for a milestone (owning agency or ADMIN only)")
    public ResponseEntity<ApiResponse<MilestoneResponse>> submitReport(@PathVariable Long id, @Valid @RequestBody MilestoneRequest request, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.success("Report submitted", milestoneService.submitReport(id, request, (Long) auth.getPrincipal(), isAdmin(auth))));
    }

    @DeleteMapping("/api/v1/milestones/{id}")
    @Operation(summary = "Archive a milestone and its proofs (owning agency or ADMIN; agency blocked once a proof is verified)")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long id, Authentication auth) {
        milestoneService.delete(id, (Long) auth.getPrincipal(), isAdmin(auth));
        return ResponseEntity.ok(ApiResponse.success("Milestone archived", null));
    }

    @GetMapping("/api/v1/projects/{projectId}/milestones/archived")
    @Operation(summary = "List a project's archived milestones (public, like the other archived lists)")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> listArchived(@PathVariable Long projectId) {
        return ResponseEntity.ok(ApiResponse.success(milestoneService.findArchived(projectId)));
    }

    @PostMapping("/api/v1/milestones/{id}/restore")
    @Operation(summary = "Restore an archived milestone and the proofs archived with it (ADMIN only)")
    public ResponseEntity<ApiResponse<MilestoneResponse>> restore(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success("Milestone restored", milestoneService.restore(id)));
    }

    private boolean isAdmin(Authentication auth) {
        return auth.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    public MilestoneController(final MilestoneService milestoneService) {
        this.milestoneService = milestoneService;
    }
}
