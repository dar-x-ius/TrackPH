package ph.trackph.milestone.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.trackph.milestone.dto.request.ProjectRequest;
import ph.trackph.milestone.dto.response.HeatmapPointResponse;
import ph.trackph.milestone.dto.response.ProjectResponse;
import ph.trackph.milestone.exception.ResourceNotFoundException;
import ph.trackph.milestone.exception.UnauthorizedException;
import ph.trackph.milestone.model.Attachment;
import ph.trackph.milestone.model.EndDateRequest;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.model.Project;
import ph.trackph.milestone.model.User;
import ph.trackph.milestone.repository.AttachmentRepository;
import ph.trackph.milestone.repository.EndDateRequestRepository;
import ph.trackph.milestone.repository.MilestoneRepository;
import ph.trackph.milestone.repository.ProjectRepository;
import ph.trackph.milestone.repository.UserRepository;
import ph.trackph.milestone.util.AuditContext;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
public class ProjectService {
    private final ReviewService reviewService;
    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final AttachmentRepository attachmentRepository;
    private final MilestoneRepository milestoneRepository;
    private final AuditContext auditContext;
    private final JdbcTemplate jdbcTemplate;
    private final StatusService statusService;
    private final EndDateRequestRepository endDateRequestRepository;

    public Page<ProjectResponse> findAll(Pageable pageable) {
        return projectRepository.findAll(pageable).map(ProjectResponse::from);
    }

    public ProjectResponse findById(Long id) {
        return ProjectResponse.from(getOrThrow(id), endDateRequestRepository.existsByProjectIdAndStatus(id, EndDateRequest.Status.PENDING));
    }

    /**
     * Weighted points for the Projects map's heat layer. "density" weighs every geocoded
     * project equally; "budget" and "delays" weigh it by spend or by whether it's delayed,
     * so the same geocoded point can look very different depending on which lens is active.
     */
    public List<HeatmapPointResponse> findHeatmapPoints(String metric) {
        List<Project> geocoded = projectRepository.findByGeocodeStatusAndLatitudeIsNotNullAndLongitudeIsNotNull(Project.GeocodeStatus.DONE);
        return geocoded.stream()
                .map(p -> new HeatmapPointResponse(p.getId(), p.getLatitude(), p.getLongitude(), weightFor(p, metric), p.getBudget()))
                .filter(point -> point.weight() > 0)
                .toList();
    }

    private double weightFor(Project p, String metric) {
        return switch (metric == null ? "density" : metric) {
            case "budget" -> p.getBudget() == null ? 0 : p.getBudget().doubleValue();
            case "delays" -> p.getStatus() == Project.Status.DELAYED ? 1 : 0;
            default -> 1;
        };
    }

    @Transactional
    public ProjectResponse create(Long agencyUserId, ProjectRequest request) {
        User agency = userRepository.findById(agencyUserId).orElseThrow(() -> new ResourceNotFoundException("User", agencyUserId));
        Project project = new Project();
        applyRequest(project, request);
        project.setAgency(agency);
        ProjectResponse created = ProjectResponse.from(projectRepository.save(project));
        auditContext.recordChange("Project", created.id(), null, created);
        return created;
    }

    @Transactional
    public ProjectResponse update(Long id, ProjectRequest request, Long requesterId, boolean requesterIsAdmin) {
        Project project = getOrThrow(id);
        requireOwnerOrAdmin(project, requesterId, requesterIsAdmin);
        ProjectResponse before = ProjectResponse.from(project);
        applyRequest(project, request);
        projectRepository.save(project);
        // The end date is part of the status rules now, so an edit can change the status.
        statusService.refreshProject(id);
        ProjectResponse after = ProjectResponse.from(project);
        auditContext.recordChange("Project", id, before, after);
        return after;
    }

    /** The one status a person sets by hand. StatusService leaves CANCELLED alone from here on. */
    @Transactional
    public ProjectResponse cancel(Long id, String reason, Long requesterId, boolean requesterIsAdmin) {
        Project project = getOrThrow(id);
        requireOwnerOrAdmin(project, requesterId, requesterIsAdmin);
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("A reason is required to cancel a project");
        }
        if (project.getStatus() == Project.Status.CANCELLED) {
            // A second cancel would quietly overwrite the first reason, which is part of the public record.
            throw new IllegalArgumentException("This project is already cancelled");
        }
        ProjectResponse before = ProjectResponse.from(project);
        project.setStatus(Project.Status.CANCELLED);
        project.setCancelReason(reason.trim());
        ProjectResponse after = ProjectResponse.from(projectRepository.save(project));
        auditContext.recordChange("Project", id, before, after);
        return after;
    }

    /**
     * Soft delete, cascaded by hand to milestones/attachments (the project→milestone JPA cascade
     * would otherwise still issue a real DELETE) — so the record and any attached evidence survive
     * even if someone tries to remove it, and the public audit trail can still show what it looked
     * like right before deletion.
     */
    @Transactional
    public void delete(Long id, Long requesterId, boolean requesterIsAdmin) {
        Project project = getOrThrow(id);
        requireOwnerOrAdmin(project, requesterId, requesterIsAdmin);
        ProjectResponse snapshot = ProjectResponse.from(project);

        LocalDateTime now = LocalDateTime.now();
        int attachmentCount = 0;
        for (Milestone milestone : project.getMilestones()) {
            List<Attachment> attachments = attachmentRepository.findByMilestoneIdOrderByCreatedAtDesc(milestone.getId());
            attachments.forEach(a -> a.setDeletedAt(now));
            attachmentCount += attachments.size();
            milestone.setDeletedAt(now);
        }
        project.setDeletedAt(now);
        projectRepository.save(project);
        // Archived projects drop out of every lookup, so a request left pending would point at a project nobody can load.
        User archivedBy = userRepository.findById(requesterId).orElseThrow(() -> new ResourceNotFoundException("User", requesterId));
        endDateRequestRepository.findByProjectIdOrderByCreatedAtDescIdDesc(id).stream()
                .filter(r -> r.getStatus() == EndDateRequest.Status.PENDING)
                .forEach(r -> {
                    r.setStatus(EndDateRequest.Status.REJECTED);
                    r.setDecisionNote("Project archived");
                    r.setDecidedBy(archivedBy);
                    r.setDecidedAt(now);
                });

        auditContext.recordDeletion("Project", id, Map.of(
                "project", snapshot,
                "milestonesArchived", project.getMilestones().size(),
                "attachmentsArchived", attachmentCount));
    }

    /**
     * Raw SQL, not a repository method — @SQLRestriction would hide these rows from any
     * JPA-level query, including a hand-written JPQL/native one mapped back to the entity.
     */
    public List<Map<String, Object>> findArchived() {
        return jdbcTemplate.queryForList(
                "SELECT id, name, status, deleted_at AS deletedAt FROM projects WHERE deleted_at IS NOT NULL ORDER BY deleted_at DESC");
    }

    @Transactional
    public void restore(Long id) {
        // Children first: both match on the project's deleted_at, which is gone once the project row is restored.
        attachmentRepository.restoreArchivedByProjectId(id);
        milestoneRepository.restoreArchivedByProjectId(id);
        if (projectRepository.restoreById(id) == 0) {
            throw new ResourceNotFoundException("Project", id);
        }
        // The votes-needed number may have changed while the project was archived, so re-read each proof's votes first.
        milestoneRepository.findByProjectIdOrderBySequenceOrderAsc(id).forEach(m -> {
            attachmentRepository.findByMilestoneIdOrderByCreatedAtDesc(m.getId()).forEach(reviewService::recompute);
            statusService.refreshMilestone(m.getId());
        });
        statusService.refreshProject(id);
        auditContext.recordChange("Project", id, null, findById(id));
    }

    private void requireOwnerOrAdmin(Project project, Long requesterId, boolean requesterIsAdmin) {
        if (!requesterIsAdmin && !project.getAgency().getId().equals(requesterId)) {
            throw new UnauthorizedException("Only the owning agency or an admin can modify this project");
        }
    }

    private void applyRequest(Project project, ProjectRequest req) {
        project.setName(req.name());
        if (req.description() != null) project.setDescription(req.description());
        if (req.startDate() != null) project.setStartDate(req.startDate());
        if (req.endDate() != null && project.getEndDate() == null) {
            project.setEndDate(req.endDate());
        } else if (req.endDate() != null && !req.endDate().equals(project.getEndDate())) {
            // A set deadline only moves through EndDateRequestService, so the change gets an approval and a public record.
            throw new IllegalArgumentException("Use an end-date change request to move a set end date");
        }
        if (project.getOriginalEndDate() == null && project.getEndDate() != null) project.setOriginalEndDate(project.getEndDate());
        if (req.budget() != null) project.setBudget(req.budget());

        boolean locationChanged = req.location() != null && !req.location().equals(project.getLocation());
        if (req.location() != null) project.setLocation(req.location());

        if (req.latitude() != null && req.longitude() != null) {
            // Manual pin from the map picker takes precedence — exact and immediate, no need to wait on the geocoder.
            project.setLatitude(req.latitude());
            project.setLongitude(req.longitude());
            project.setGeocodeStatus(Project.GeocodeStatus.DONE);
        } else if (locationChanged) {
            project.setGeocodeStatus(Project.GeocodeStatus.PENDING);
        }
    }

    private Project getOrThrow(Long id) {
        return projectRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Project", id));
    }

    public ProjectService(final ProjectRepository projectRepository, final UserRepository userRepository, final AttachmentRepository attachmentRepository, final MilestoneRepository milestoneRepository, final AuditContext auditContext, final JdbcTemplate jdbcTemplate, final StatusService statusService, final EndDateRequestRepository endDateRequestRepository, final ReviewService reviewService) {
        this.reviewService = reviewService;
        this.endDateRequestRepository = endDateRequestRepository;
        this.statusService = statusService;
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
        this.attachmentRepository = attachmentRepository;
        this.milestoneRepository = milestoneRepository;
        this.auditContext = auditContext;
        this.jdbcTemplate = jdbcTemplate;
    }
}
