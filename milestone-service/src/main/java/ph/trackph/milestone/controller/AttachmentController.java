package ph.trackph.milestone.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import ph.trackph.milestone.dto.response.AttachmentResponse;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.service.AttachmentService;
import ph.trackph.milestone.service.ReviewService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import ph.trackph.milestone.util.ApiResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/milestones/{milestoneId}/attachments")
@Tag(name = "Milestone Attachments", description = "Proof-of-progress files for milestones")
public class AttachmentController {
    private final AttachmentService attachmentService;
    private final ReviewService reviewService;

    public record VoteRequest(@NotNull(message = "Say whether the proof checks out") Boolean upvote,
                              @Size(max = 500, message = "Keep the reason under 500 characters") String reason) {}

    @GetMapping
    @Operation(summary = "List attachments for a milestone, with their review state and public votes")
    public ResponseEntity<ApiResponse<List<AttachmentResponse>>> list(@PathVariable Long milestoneId, Authentication auth) {
        Long viewerId = auth != null && auth.getPrincipal() instanceof Long id ? id : null;
        return ResponseEntity.ok(ApiResponse.success(reviewService.findByMilestone(milestoneId, viewerId)));
    }

    @PutMapping("/{attachmentId}/vote")
    @Operation(summary = "Vote on a proof (REVIEWER, AGENCY or ADMIN; not on your own agency's project or your own upload). A downvote needs a reason.")
    public ResponseEntity<ApiResponse<Void>> vote(@PathVariable Long milestoneId, @PathVariable Long attachmentId, @Valid @RequestBody VoteRequest request, Authentication auth) {
        reviewService.vote(milestoneId, attachmentId, (Long) auth.getPrincipal(), request.upvote(), request.reason());
        return ResponseEntity.ok(ApiResponse.success("Vote recorded", null));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a proof with a claim (IN_PROGRESS or COMPLETED) and a visible proof category (owning agency or ADMIN only)")
    public ResponseEntity<ApiResponse<AttachmentResponse>> upload(@PathVariable Long milestoneId, @RequestParam("file") MultipartFile file, @RequestParam("claim") Milestone.Claim claim,
                                                                  @RequestParam(value = "categoryId", required = false) Long categoryId, Authentication auth) throws IOException {
        Long userId = (Long) auth.getPrincipal();
        boolean isAdmin = auth.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN"));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Attachment uploaded", attachmentService.upload(milestoneId, file, claim, categoryId, userId, isAdmin)));
    }

    @GetMapping("/{attachmentId}/download")
    @Operation(summary = "Download an attachment's file")
    public ResponseEntity<byte[]> download(@PathVariable Long milestoneId, @PathVariable Long attachmentId) throws IOException {
        AttachmentService.FileDownload download = attachmentService.download(milestoneId, attachmentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(download.filename()).build().toString())
                .body(download.content());
    }

    @DeleteMapping("/{attachmentId}")
    @Operation(summary = "Delete an attachment (uploader or ADMIN only)")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long milestoneId, @PathVariable Long attachmentId, Authentication auth) {
        Long userId = (Long) auth.getPrincipal();
        boolean isAdmin = auth.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_ADMIN"));
        attachmentService.delete(milestoneId, attachmentId, userId, isAdmin);
        return ResponseEntity.ok(ApiResponse.success("Deleted", null));
    }

    @GetMapping("/archived")
    @Operation(summary = "List who deleted a proof and when (public: a trail of deletions without file names; ADMIN only restores them)")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> archived(@PathVariable Long milestoneId) {
        return ResponseEntity.ok(ApiResponse.success(attachmentService.findArchivedByMilestone(milestoneId)));
    }

    @PostMapping("/{attachmentId}/restore")
    @Operation(summary = "Restore a soft-deleted attachment (ADMIN only)")
    public ResponseEntity<ApiResponse<Void>> restore(@PathVariable Long milestoneId, @PathVariable Long attachmentId) {
        attachmentService.restore(milestoneId, attachmentId);
        return ResponseEntity.ok(ApiResponse.success("Restored", null));
    }

    public AttachmentController(final AttachmentService attachmentService, final ReviewService reviewService) {
        this.attachmentService = attachmentService;
        this.reviewService = reviewService;
    }
}
