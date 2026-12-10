package ph.trackph.milestone.model;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import java.time.LocalDateTime;

/**
 * One entry in a proof's vote trail. Append-only: ReviewService writes one per vote or change of vote and
 * nothing updates or deletes them, so the page can show every assessment a voter ever gave, not just the last.
 */
@Entity
@Table(name = "proof_vote_events")
public class ProofVoteEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "attachment_id", nullable = false, updatable = false)
    private Long attachmentId;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "voter_id", nullable = false, updatable = false)
    private User voter;
    @Column(nullable = false, updatable = false)
    private boolean upvote;
    @Column(length = 500, updatable = false)
    private String reason;
    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    protected ProofVoteEvent() {
    }

    public ProofVoteEvent(Long attachmentId, User voter, boolean upvote, String reason) {
        this.attachmentId = attachmentId;
        this.voter = voter;
        this.upvote = upvote;
        this.reason = reason;
    }

    public Long getAttachmentId() {
        return attachmentId;
    }

    public User getVoter() {
        return voter;
    }

    public boolean isUpvote() {
        return upvote;
    }

    public String getReason() {
        return reason;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
