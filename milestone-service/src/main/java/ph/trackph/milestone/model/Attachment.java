package ph.trackph.milestone.model;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.SQLRestriction;
import java.time.LocalDateTime;

@Entity
@Table(name = "milestone_attachments")
@SQLRestriction("deleted_at IS NULL")
public class Attachment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "milestone_id", nullable = false)
    private Milestone milestone;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "uploaded_by", nullable = false)
    private User uploadedBy;
    @Column(name = "original_filename", nullable = false)
    private String originalFilename;
    @Column(name = "stored_filename", nullable = false, unique = true)
    private String storedFilename;
    @Column(name = "content_type", nullable = false)
    private String contentType;
    @Column(name = "file_size", nullable = false)
    private long fileSize;
    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;
    /** What the uploader said this proof shows. The milestone takes the claim of its newest proof that isn't rejected. */
    @Enumerated(EnumType.STRING)
    private Milestone.Claim claim;
    /** Worked out from the votes by StatusDeriver.reviewState and written only by ReviewService. */
    @Enumerated(EnumType.STRING)
    @Column(name = "review_state", nullable = false)
    private ReviewState reviewState = ReviewState.UNREVIEWED;
    @Column(length = 64)
    private String sha256;
    /** Null for proofs from before V19; the pages show those as "Uncategorized". */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private ProofCategory category;

    public ProofCategory getCategory() {
        return this.category;
    }

    public void setCategory(final ProofCategory category) {
        this.category = category;
    }

    public enum ReviewState {
        UNREVIEWED, VERIFIED, REJECTED
    }

    /** A rejected proof stays on the page, with its votes, but no longer backs a status. */
    public boolean counts() {
        return reviewState != ReviewState.REJECTED;
    }

    public Milestone.Claim getClaim() {
        return this.claim;
    }

    public void setClaim(final Milestone.Claim claim) {
        this.claim = claim;
    }

    public ReviewState getReviewState() {
        return this.reviewState;
    }

    public void setReviewState(final ReviewState reviewState) {
        this.reviewState = reviewState;
    }

    public String getSha256() {
        return this.sha256;
    }

    public void setSha256(final String sha256) {
        this.sha256 = sha256;
    }

    public Long getId() {
        return this.id;
    }

    public Milestone getMilestone() {
        return this.milestone;
    }

    public User getUploadedBy() {
        return this.uploadedBy;
    }

    public String getOriginalFilename() {
        return this.originalFilename;
    }

    public String getStoredFilename() {
        return this.storedFilename;
    }

    public String getContentType() {
        return this.contentType;
    }

    public long getFileSize() {
        return this.fileSize;
    }

    public LocalDateTime getCreatedAt() {
        return this.createdAt;
    }

    public LocalDateTime getDeletedAt() {
        return this.deletedAt;
    }

    public void setDeletedAt(final LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }

    public void setId(final Long id) {
        this.id = id;
    }

    public void setMilestone(final Milestone milestone) {
        this.milestone = milestone;
    }

    public void setUploadedBy(final User uploadedBy) {
        this.uploadedBy = uploadedBy;
    }

    public void setOriginalFilename(final String originalFilename) {
        this.originalFilename = originalFilename;
    }

    public void setStoredFilename(final String storedFilename) {
        this.storedFilename = storedFilename;
    }

    public void setContentType(final String contentType) {
        this.contentType = contentType;
    }

    public void setFileSize(final long fileSize) {
        this.fileSize = fileSize;
    }

    public void setCreatedAt(final LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
