package ph.trackph.milestone.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.trackph.milestone.dto.response.AttachmentResponse;
import ph.trackph.milestone.exception.ResourceNotFoundException;
import ph.trackph.milestone.exception.UnauthorizedException;
import ph.trackph.milestone.model.AppSetting;
import ph.trackph.milestone.model.Attachment;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.model.ProofVote;
import ph.trackph.milestone.model.ProofVoteEvent;
import ph.trackph.milestone.model.User;
import ph.trackph.milestone.repository.AppSettingRepository;
import ph.trackph.milestone.repository.AttachmentRepository;
import ph.trackph.milestone.repository.ProofVoteEventRepository;
import ph.trackph.milestone.repository.ProofVoteRepository;
import ph.trackph.milestone.repository.UserRepository;
import ph.trackph.milestone.util.AuditContext;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Proof review by vote. Votes decide a proof's review state through {@link StatusDeriver#reviewState}, and a change
 * there flows into the milestone and project status through {@link StatusService}, like any other proof event.
 */
@Service
public class ReviewService {
    public static final String MIN_VOTES_KEY = "review.min_votes";
    public static final int MAX_MIN_VOTES = 20;

    private final AttachmentRepository attachmentRepository;
    private final ProofVoteRepository voteRepository;
    private final ProofVoteEventRepository eventRepository;
    private final UserRepository userRepository;
    private final AppSettingRepository settingRepository;
    private final StatusService statusService;
    private final AuditContext auditContext;

    /** A review queue row. {@code flags} come first in the sort, so likely fraud gets looked at before routine uploads. */
    public record QueueItem(Long attachmentId, Long milestoneId, Long projectId, String projectName, String milestoneTitle, LocalDate dueDate,
                            String claim, String category, String uploadedByUsername, LocalDateTime uploadedAt, String originalFilename, String downloadUrl, List<String> flags) {}

    record VoteAudit(Long attachmentId, String voterUsername, boolean upvote, String reason) {
        static VoteAudit of(ProofVote v) {
            return new VoteAudit(v.getAttachment().getId(), v.getVoter().getUsername(), v.isUpvote(), v.getReason());
        }
    }

    public int minVotes() {
        return settingRepository.findById(MIN_VOTES_KEY).map(s -> Integer.parseInt(s.getValue())).orElse(1);
    }

    /** Changing the threshold can flip proofs that already have votes, so every proof and every status gets recomputed. */
    @Transactional
    public int setMinVotes(int minVotes) {
        if (minVotes < 1 || minVotes > MAX_MIN_VOTES) {
            throw new IllegalArgumentException("Votes needed must be between 1 and " + MAX_MIN_VOTES);
        }
        int before = minVotes();
        AppSetting setting = settingRepository.findById(MIN_VOTES_KEY).orElse(new AppSetting(MIN_VOTES_KEY, "1"));
        setting.setValue(String.valueOf(minVotes));
        settingRepository.save(setting);
        // ponytail: recomputes every live proof in one transaction; fine at this scale, batch it if proofs reach the tens of thousands
        for (Attachment a : attachmentRepository.findAll()) {
            recompute(a, minVotes);
        }
        statusService.refreshAllQuietly();
        auditContext.recordChange("ReviewSetting", null, java.util.Map.of("minVotes", before), java.util.Map.of("minVotes", minVotes));
        return minVotes;
    }

    /** Null means the account may vote on this proof. Anything else is a sentence the page shows instead of the buttons. */
    public String whyCannotVote(Attachment a, User voter) {
        if (voter.getRole() == User.Role.PUBLIC) {
            return "Only reviewer, agency and admin accounts can review proofs.";
        }
        User owner = a.getMilestone().getProject().getAgency();
        if (owner.getId().equals(voter.getId()) || sameAgency(owner, voter)) {
            return "You can't review proofs on your own agency's project.";
        }
        if (a.getUploadedBy().getId().equals(voter.getId())) {
            return "You can't review a proof you uploaded.";
        }
        return null;
    }

    /** Two accounts can share an agency name, so the owner's id alone would let an agency approve its own proofs from a second login. */
    private static boolean sameAgency(User owner, User voter) {
        String a = owner.getAgencyName(), b = voter.getAgencyName();
        return a != null && b != null && !a.isBlank() && a.trim().equalsIgnoreCase(b.trim());
    }

    public List<AttachmentResponse> findByMilestone(Long milestoneId, Long viewerId) {
        User viewer = viewerId == null ? null : userRepository.findById(viewerId).orElse(null);
        return attachmentRepository.findByMilestoneIdOrderByCreatedAtDescIdDesc(milestoneId).stream().map(a -> {
            List<ProofVote> votes = voteRepository.findByAttachmentIdOrderByUpdatedAtAsc(a.getId());
            Boolean yourVote = viewer == null ? null : votes.stream()
                    .filter(v -> v.getVoter().getId().equals(viewer.getId())).map(ProofVote::isUpvote).findFirst().orElse(null);
            String blocked = viewer == null ? null : whyCannotVote(a, viewer);
            List<AttachmentResponse.VoteView> history = eventRepository.findByAttachmentIdOrderByCreatedAtAscIdAsc(a.getId()).stream()
                    .map(AttachmentResponse.VoteView::from).toList();
            return AttachmentResponse.from(a, votes.stream().map(AttachmentResponse.VoteView::from).toList(), history, yourVote, blocked);
        }).toList();
    }

    /** One vote per account per proof; voting again replaces the earlier vote, and the audit log keeps both. */
    @Transactional
    public void vote(Long milestoneId, Long attachmentId, Long voterId, boolean upvote, String reason) {
        Attachment attachment = attachmentRepository.findById(attachmentId)
                .filter(a -> a.getMilestone().getId().equals(milestoneId))
                .orElseThrow(() -> new ResourceNotFoundException("Attachment", attachmentId));
        User voter = userRepository.findById(voterId).orElseThrow(() -> new ResourceNotFoundException("User", voterId));
        String blocked = whyCannotVote(attachment, voter);
        if (blocked != null) {
            throw new UnauthorizedException(blocked);
        }
        String trimmed = reason == null || reason.isBlank() ? null : reason.trim();
        // Rejections are public, so they have to say why. An upvote may stay silent.
        if (!upvote && trimmed == null) {
            throw new IllegalArgumentException("Say why you are rejecting this proof");
        }

        ProofVote vote = voteRepository.findByAttachmentIdAndVoterId(attachmentId, voterId).orElse(null);
        VoteAudit before = vote == null ? null : VoteAudit.of(vote);
        if (vote == null) {
            vote = new ProofVote();
            vote.setAttachment(attachment);
            vote.setVoter(voter);
        }
        vote.setUpvote(upvote);
        vote.setReason(trimmed);
        vote = voteRepository.save(vote);
        eventRepository.save(new ProofVoteEvent(attachmentId, voter, upvote, trimmed));

        recompute(attachment, minVotes());
        statusService.refreshMilestone(milestoneId);
        auditContext.recordChange("ProofVote", vote.getId(), before, VoteAudit.of(vote));
    }

    /** Called when a deleted proof comes back, since the threshold may have changed while it was gone. */
    @Transactional
    public void recompute(Attachment attachment) {
        recompute(attachment, minVotes());
    }

    private void recompute(Attachment a, int minVotes) {
        Attachment.ReviewState state = StatusDeriver.reviewState(
                voteRepository.countByAttachmentIdAndUpvote(a.getId(), true),
                voteRepository.countByAttachmentIdAndUpvote(a.getId(), false), minVotes);
        if (state != a.getReviewState()) {
            a.setReviewState(state);
            attachmentRepository.save(a);
        }
    }

    /** Unreviewed proofs this account may vote on and hasn't yet: flagged ones first, then oldest first. */
    public List<QueueItem> queue(Long viewerId) {
        User viewer = userRepository.findById(viewerId).orElseThrow(() -> new ResourceNotFoundException("User", viewerId));
        Set<Long> duplicates = new HashSet<>(attachmentRepository.findIdsWithDuplicateFile());
        List<QueueItem> items = new ArrayList<>();
        for (Attachment a : attachmentRepository.findReviewable()) {
            if (whyCannotVote(a, viewer) != null || voteRepository.existsByAttachmentIdAndVoterId(a.getId(), viewerId)) continue;
            Milestone m = a.getMilestone();
            List<String> flags = new ArrayList<>();
            if (duplicates.contains(a.getId())) flags.add("Same file is attached to another milestone");
            if (a.getCreatedAt() != null && !a.getCreatedAt().toLocalDate().isBefore(m.getDueDate().minusDays(1))) {
                flags.add("Uploaded on or after the day before the due date");
            }
            if (AttachmentResponse.categoryMismatch(a)) {
                flags.add("Labelled " + a.getCategory().getName() + ", but the file is " + (a.getContentType().startsWith("image/") ? "a photo" : "a document"));
            }
            items.add(new QueueItem(a.getId(), m.getId(), m.getProject().getId(), m.getProject().getName(), m.getTitle(), m.getDueDate(),
                    a.getClaim() == null ? null : a.getClaim().name(), AttachmentResponse.categoryName(a), a.getUploadedBy().getUsername(), a.getCreatedAt(), a.getOriginalFilename(),
                    "/api/v1/milestones/" + m.getId() + "/attachments/" + a.getId() + "/download", flags));
        }
        // Stable sort keeps the oldest-first order from the query inside each group.
        items.sort(Comparator.comparingInt((QueueItem i) -> -i.flags().size()));
        return items;
    }

    public ReviewService(final AttachmentRepository attachmentRepository, final ProofVoteRepository voteRepository, final ProofVoteEventRepository eventRepository, final UserRepository userRepository,
                         final AppSettingRepository settingRepository, final StatusService statusService, final AuditContext auditContext) {
        this.attachmentRepository = attachmentRepository;
        this.voteRepository = voteRepository;
        this.eventRepository = eventRepository;
        this.userRepository = userRepository;
        this.settingRepository = settingRepository;
        this.statusService = statusService;
        this.auditContext = auditContext;
    }
}
