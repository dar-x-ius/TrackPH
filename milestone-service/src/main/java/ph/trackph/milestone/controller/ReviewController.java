package ph.trackph.milestone.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import ph.trackph.milestone.service.ReviewService;
import ph.trackph.milestone.util.ApiResponse;
import java.util.List;
import java.util.Map;

@RestController
@Tag(name = "Proof Review", description = "Review queue and the votes-needed setting. Voting itself lives on the attachment endpoints.")
public class ReviewController {
    private final ReviewService reviewService;

    public record MinVotesRequest(@NotNull(message = "Votes needed is required") Integer minVotes) {}

    @GetMapping("/api/v1/reviews/queue")
    @Operation(summary = "Unreviewed proofs you may vote on, flagged ones first (REVIEWER, AGENCY or ADMIN)")
    public ResponseEntity<ApiResponse<List<ReviewService.QueueItem>>> queue(Authentication auth) {
        return ResponseEntity.ok(ApiResponse.success(reviewService.queue((Long) auth.getPrincipal())));
    }

    @GetMapping("/api/v1/reviews/settings")
    @Operation(summary = "How many votes a proof needs before it counts as reviewed (public)")
    public ResponseEntity<ApiResponse<Map<String, Integer>>> settings() {
        return ResponseEntity.ok(ApiResponse.success(Map.of("minVotes", reviewService.minVotes())));
    }

    @PutMapping("/api/v1/admin/review-settings")
    @Operation(summary = "Change the votes needed (ADMIN only). Recomputes every proof and status.")
    public ResponseEntity<ApiResponse<Map<String, Integer>>> setMinVotes(@Valid @RequestBody MinVotesRequest request) {
        return ResponseEntity.ok(ApiResponse.success(Map.of("minVotes", reviewService.setMinVotes(request.minVotes()))));
    }

    public ReviewController(final ReviewService reviewService) {
        this.reviewService = reviewService;
    }
}
