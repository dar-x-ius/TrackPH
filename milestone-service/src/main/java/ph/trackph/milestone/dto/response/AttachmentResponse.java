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
                                 String claim, String reviewState, List<VoteView> votes, List<VoteView> history, Boolean yourVote, String voteBlockedReason) {

    public record VoteView(String voterUsername, boolean upvote, String reason, LocalDateTime votedAt) {
        public static VoteView from(ProofVote v) {
            return new VoteView(v.getVoter().getUsername(), v.isUpvote(), v.getReason(), v.getUpdatedAt());
        }

        public static VoteView from(ProofVoteEvent e) {
            return new VoteView(e.getVoter().getUsername(), e.isUpvote(), e.getReason(), e.getCreatedAt());
        }
    }

    public static AttachmentResponse from(Attachment a) {
        return from(a, List.of(), List.of(), null, null);
    }

    public static AttachmentResponse from(Attachment a, List<VoteView> votes, List<VoteView> history, Boolean yourVote, String voteBlockedReason) {
        return new AttachmentResponse(a.getId(), a.getMilestone().getId(), a.getOriginalFilename(), a.getContentType(), a.getFileSize(), a.getUploadedBy().getUsername(), a.getCreatedAt(),
                "/api/v1/milestones/" + a.getMilestone().getId() + "/attachments/" + a.getId() + "/download",
                a.getClaim() == null ? null : a.getClaim().name(), a.getReviewState().name(), votes, history, yourVote, voteBlockedReason);
    }
}
