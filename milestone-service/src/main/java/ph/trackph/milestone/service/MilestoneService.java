package ph.trackph.milestone.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.trackph.milestone.dto.request.MilestoneRequest;
import ph.trackph.milestone.dto.response.MilestoneResponse;
import ph.trackph.milestone.exception.ResourceNotFoundException;
import ph.trackph.milestone.exception.UnauthorizedException;
import ph.trackph.milestone.model.Alert;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.model.Project;
import ph.trackph.milestone.repository.MilestoneRepository;
import ph.trackph.milestone.repository.ProjectRepository;
import ph.trackph.milestone.model.Attachment;
import ph.trackph.milestone.repository.AttachmentRepository;
import ph.trackph.milestone.util.AuditContext;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
public class MilestoneService {
    private final MilestoneRepository milestoneRepository;
    private final ProjectRepository projectRepository;
    private final AlertService alertService;
    private final AuditContext auditContext;
    private final StatusService statusService;
    private final AttachmentRepository attachmentRepository;
    private final ReviewService reviewService;
    private final JdbcTemplate jdbcTemplate;

    public List<MilestoneResponse> findByProject(Long projectId) {
        return milestoneRepository.findByProjectIdOrderBySequenceOrderAsc(projectId).stream().map(MilestoneResponse::from).toList();
    }

    public MilestoneResponse findById(Long id) {
        return MilestoneResponse.from(getOrThrow(id));
    }

    @Transactional
    public MilestoneResponse create(Long projectId, MilestoneRequest request, Long requesterId, boolean requesterIsAdmin) {
        Project project = projectRepository.findById(projectId).orElseThrow(() -> new ResourceNotFoundException("Project", projectId));
        requireOwnerOrAdmin(project, requesterId, requesterIsAdmin);
        requireNotCancelled(project);
        Milestone milestone = new Milestone();
        milestone.setProject(project);
        applyRequest(milestone, request);
        Milestone saved = milestoneRepository.save(milestone);
        statusService.refreshMilestone(saved.getId());
        MilestoneResponse created = MilestoneResponse.from(saved);
        auditContext.recordChange("Milestone", created.id(), null, created);
        return created;
    }

    @Transactional
    public MilestoneResponse update(Long id, MilestoneRequest request, Long requesterId, boolean requesterIsAdmin) {
        Milestone milestone = getOrThrow(id);
        requireOwnerOrAdmin(milestone.getProject(), requesterId, requesterIsAdmin);
        requireNotCancelled(milestone.getProject());
        MilestoneResponse before = MilestoneResponse.from(milestone);
        applyRequest(milestone, request);
        Milestone saved = milestoneRepository.save(milestone);
        statusService.refreshMilestone(saved.getId());
        MilestoneResponse after = MilestoneResponse.from(saved);
        auditContext.recordChange("Milestone", id, before, after);
        return after;
    }

    /**
     * Called from the "Submit Report" flow — marks progress and flags delays.
     */
    @Transactional
    public MilestoneResponse submitReport(Long id, MilestoneRequest request, Long requesterId, boolean requesterIsAdmin) {
        Milestone milestone = getOrThrow(id);
        requireOwnerOrAdmin(milestone.getProject(), requesterId, requesterIsAdmin);
        requireNotCancelled(milestone.getProject());
        MilestoneResponse before = MilestoneResponse.from(milestone);
        applyRequest(milestone, request);
        alertService.createAlert(milestone.getProject(), milestone, Alert.AlertType.REPORT_SUBMITTED, "Progress report submitted for milestone \'" + milestone.getTitle() + "\'", Alert.Severity.LOW);
        Milestone saved = milestoneRepository.save(milestone);
        statusService.refreshMilestone(saved.getId());
        MilestoneResponse after = MilestoneResponse.from(saved);
        auditContext.recordChange("Milestone", id, before, after);
        return after;
    }

    /**
     * Soft delete, same idea as ProjectService.delete: the milestone and its proofs get one shared deleted_at, so a
     * restore can bring back exactly those proofs and not ones deleted on their own before.
     */
    @Transactional
    public void delete(Long id, Long requesterId, boolean requesterIsAdmin) {
        Milestone milestone = getOrThrow(id);
        requireOwnerOrAdmin(milestone.getProject(), requesterId, requesterIsAdmin);
        List<Attachment> proofs = attachmentRepository.findByMilestoneIdOrderByCreatedAtDesc(id);
        // Same rule as deleting a verified proof: the agency can't undo a check reviewers already made.
        if (!requesterIsAdmin && proofs.stream().anyMatch(a -> a.getReviewState() == Attachment.ReviewState.VERIFIED)) {
            throw new UnauthorizedException("This milestone has a proof verified by reviewers. Only an admin can delete it now.");
        }
        MilestoneResponse snapshot = MilestoneResponse.from(milestone);
        LocalDateTime now = LocalDateTime.now();
        proofs.forEach(a -> a.setDeletedAt(now));
        milestone.setDeletedAt(now);
        milestoneRepository.save(milestone);
        statusService.refreshProject(milestone.getProject().getId());
        auditContext.recordDeletion("Milestone", id, Map.of("milestone", snapshot, "attachmentsArchived", proofs.size()));
    }

    /** Raw SQL for the same reason as ProjectService.findArchived: @SQLRestriction hides these rows from JPA. */
    public List<Map<String, Object>> findArchived(Long projectId) {
        return jdbcTemplate.queryForList(
                "SELECT id, title, due_date AS dueDate, deleted_at AS deletedAt FROM milestones " +
                        "WHERE project_id = ? AND deleted_at IS NOT NULL ORDER BY deleted_at DESC", projectId);
    }

    @Transactional
    public MilestoneResponse restore(Long id) {
        attachmentRepository.restoreArchivedByMilestoneId(id);
        if (milestoneRepository.restoreById(id) == 0) {
            throw new ResourceNotFoundException("No archived milestone " + id + " on a live project");
        }
        // The votes-needed setting may have changed while these proofs were hidden.
        attachmentRepository.findByMilestoneIdOrderByCreatedAtDesc(id).forEach(reviewService::recompute);
        statusService.refreshMilestone(id);
        MilestoneResponse restored = findById(id);
        auditContext.recordChange("Milestone", id, null, restored);
        return restored;
    }

    private void applyRequest(Milestone milestone, MilestoneRequest req) {
        milestone.setTitle(req.title());
        if (req.description() != null) milestone.setDescription(req.description());
        milestone.setDueDate(req.dueDate());
        milestone.setSequenceOrder(req.sequenceOrder());
        if (Boolean.TRUE.equals(req.clearPin())) {
            milestone.setLatitude(null);
            milestone.setLongitude(null);
        } else if (req.latitude() != null || req.longitude() != null) {
            if (req.latitude() == null || req.longitude() == null
                    || Math.abs(req.latitude()) > 90 || Math.abs(req.longitude()) > 180) {
                throw new IllegalArgumentException("A milestone pin needs a valid latitude and longitude");
            }
            milestone.setLatitude(req.latitude());
            milestone.setLongitude(req.longitude());
        }
    }

    /**
     * A cancelled project is a closed record: its cancel reason explains why the work stopped, so new milestones,
     * edits and reports after the fact would only blur it. Archiving still works, through delete.
     */
    static void requireNotCancelled(Project project) {
        if (project.getStatus() == Project.Status.CANCELLED) {
            throw new IllegalArgumentException("This project is cancelled, so its milestones can't change any more");
        }
    }

    private void requireOwnerOrAdmin(Project project, Long requesterId, boolean requesterIsAdmin) {
        if (!requesterIsAdmin && !project.getAgency().getId().equals(requesterId)) {
            throw new UnauthorizedException("Only the owning agency or an admin can modify this project's milestones");
        }
    }

    private Milestone getOrThrow(Long id) {
        return milestoneRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Milestone", id));
    }

    public MilestoneService(final MilestoneRepository milestoneRepository, final ProjectRepository projectRepository, final AlertService alertService, final AuditContext auditContext, final StatusService statusService, final AttachmentRepository attachmentRepository, final ReviewService reviewService, final JdbcTemplate jdbcTemplate) {
        this.milestoneRepository = milestoneRepository;
        this.projectRepository = projectRepository;
        this.alertService = alertService;
        this.auditContext = auditContext;
        this.statusService = statusService;
        this.attachmentRepository = attachmentRepository;
        this.reviewService = reviewService;
        this.jdbcTemplate = jdbcTemplate;
    }
}
