package ph.trackph.milestone.dto.response;

import ph.trackph.milestone.model.Attachment;
import ph.trackph.milestone.model.ProofVote;
import ph.trackph.milestone.model.ProofVoteEvent;
import java.time.LocalDateTime;
import java.util.List;

/**
 * {@code votes} is public: who voted, which way, and why. {@code history} is every vote ever cast on the proof,
 * oldest first, so a changed assessment stays visible. {@code yourVote} and {@code voteBlockedReason} describe the
 * signed-in reader and are null for anonymous readers; a null reason for a signed-in reader means they may vote.
 */
public record AttachmentResponse(Long id, Long milestoneId, String originalFilename, String contentType, long fileSize, String uploadedByUsername, LocalDateTime createdAt, String downloadUrl,
                                 String claim, String category, boolean categoryMismatch, String reviewState, List<VoteView> votes, List<VoteView> history, Boolean yourVote, String voteBlockedReason) {

    public record VoteView(String voterUsername, boolean upvote, String reason, LocalDateTime votedAt) {
        public static VoteView from(ProofVote v) {
            return new VoteView(v.getVoter().getUsername(), v.isUpvote(), v.getReason(), v.getUpdatedAt());
        }

        public static VoteView from(ProofVoteEvent e) {
            return new VoteView(e.getVoter().getUsername(), e.isUpvote(), e.getReason(), e.getCreatedAt());
        }
    }

    /** Proofs from before categories existed have none; every page shows them this way. */
    public static final String UNCATEGORIZED = "Uncategorized";

    public static String categoryName(Attachment a) {
        return a.getCategory() == null ? UNCATEGORIZED : a.getCategory().getName();
    }

    /** The label says photo but the file is a document, or the other way round. A hint for reviewers, never a block. */
    public static boolean categoryMismatch(Attachment a) {
        return a.getCategory() != null && a.getCategory().getExpectedKind().mismatches(a.getContentType());
    }

    public static AttachmentResponse from(Attachment a) {
        return from(a, List.of(), List.of(), null, null);
    }

    public static AttachmentResponse from(Attachment a, List<VoteView> votes, List<VoteView> history, Boolean yourVote, String voteBlockedReason) {
        return new AttachmentResponse(a.getId(), a.getMilestone().getId(), a.getOriginalFilename(), a.getContentType(), a.getFileSize(), a.getUploadedBy().getUsername(), a.getCreatedAt(),
                "/api/v1/milestones/" + a.getMilestone().getId() + "/attachments/" + a.getId() + "/download",
                a.getClaim() == null ? null : a.getClaim().name(), categoryName(a), categoryMismatch(a), a.getReviewState().name(), votes, history, yourVote, voteBlockedReason);
    }
}
