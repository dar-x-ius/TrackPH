package ph.trackph.milestone.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.trackph.milestone.dto.request.EndDateChangeRequest;
import ph.trackph.milestone.dto.response.EndDateRequestResponse;
import ph.trackph.milestone.exception.ResourceNotFoundException;
import ph.trackph.milestone.exception.UnauthorizedException;
import ph.trackph.milestone.model.Alert;
import ph.trackph.milestone.model.EndDateRequest;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.model.Project;
import ph.trackph.milestone.model.User;
import ph.trackph.milestone.repository.EndDateRequestRepository;
import ph.trackph.milestone.repository.MilestoneRepository;
import ph.trackph.milestone.repository.ProjectRepository;
import ph.trackph.milestone.repository.UserRepository;
import ph.trackph.milestone.util.AuditContext;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * The only way a set project end date moves. An agency's request waits for an ADMIN; an admin's own change is applied at once and
 * stored as approved, so the history is complete either way. Ending early is just a request for an earlier date, which is what
 * COMPLETED_EARLY is derived from (see StatusDeriver).
 */
@Service
public class EndDateRequestService {
    static final String ADMIN_DIRECT_NOTE = "Changed directly by an admin";

    private final EndDateRequestRepository requestRepository;
    private final ProjectRepository projectRepository;
    private final MilestoneRepository milestoneRepository;
    private final UserRepository userRepository;
    private final StatusService statusService;
    private final AlertService alertService;
    private final AuditContext auditContext;

    @Transactional
    public EndDateRequestResponse request(Long projectId, EndDateChangeRequest req, Long requesterId, boolean requesterIsAdmin) {
        Project project = projectRepository.findById(projectId).orElseThrow(() -> new ResourceNotFoundException("Project", projectId));
        if (!requesterIsAdmin && !project.getAgency().getId().equals(requesterId)) {
            throw new UnauthorizedException("Only the owning agency or an admin can change this project's end date");
        }
        if (requestRepository.existsByProjectIdAndStatus(projectId, EndDateRequest.Status.PENDING)) {
            throw new IllegalArgumentException("This project already has a pending end-date request");
        }
        check(project, req.newEndDate(), req.amountSpent());

        EndDateRequest r = new EndDateRequest();
        r.setProject(project);
        r.setRequestedBy(user(requesterId));
        r.setOldEndDate(project.getEndDate());
        r.setNewEndDate(req.newEndDate());
        r.setReason(req.reason().trim());
        r.setAmountSpent(r.isEarlyFinish() ? req.amountSpent() : null);
        if (requesterIsAdmin) {
            decide(r, EndDateRequest.Status.APPROVED, ADMIN_DIRECT_NOTE, requesterId);
            r = requestRepository.save(r);
            apply(r);
            alert(project, "End date of '" + project.getName() + "' changed by an admin: " + r.getOldEndDate() + " to " + r.getNewEndDate(), Alert.Severity.LOW);
        } else {
            r = requestRepository.save(r);
            alert(project, "End date change requested for '" + project.getName() + "': " + r.getOldEndDate() + " to " + r.getNewEndDate(), Alert.Severity.MEDIUM);
        }
        EndDateRequestResponse after = EndDateRequestResponse.from(r);
        auditContext.recordChange("EndDateRequest", r.getId(), null, after);
        return after;
    }

    @Transactional
    public EndDateRequestResponse approve(Long requestId, String note, Long adminId) {
        EndDateRequest r = pendingOrThrow(requestId);
        // Re-checked on purpose: milestones can be added or reopened while the request waits.
        check(r.getProject(), r.getNewEndDate(), r.getAmountSpent());
        EndDateRequestResponse before = EndDateRequestResponse.from(r);
        decide(r, EndDateRequest.Status.APPROVED, blankToNull(note), adminId);
        apply(r);
        alert(r.getProject(), "End date change for '" + r.getProject().getName() + "' approved", Alert.Severity.LOW);
        EndDateRequestResponse after = EndDateRequestResponse.from(r);
        auditContext.recordChange("EndDateRequest", r.getId(), before, after);
        return after;
    }

    @Transactional
    public EndDateRequestResponse reject(Long requestId, String note, Long adminId) {
        if (blankToNull(note) == null) throw new IllegalArgumentException("Give a reason for rejecting");
        EndDateRequest r = pendingOrThrow(requestId);
        EndDateRequestResponse before = EndDateRequestResponse.from(r);
        decide(r, EndDateRequest.Status.REJECTED, note.trim(), adminId);
        alert(r.getProject(), "End date change for '" + r.getProject().getName() + "' rejected", Alert.Severity.LOW);
        EndDateRequestResponse after = EndDateRequestResponse.from(r);
        auditContext.recordChange("EndDateRequest", r.getId(), before, after);
        return after;
    }

    public List<EndDateRequestResponse> history(Long projectId) {
        return requestRepository.findByProjectIdOrderByCreatedAtDescIdDesc(projectId).stream().map(EndDateRequestResponse::from).toList();
    }

    public List<EndDateRequestResponse> pending() {
        return requestRepository.findByStatusOrderByCreatedAtAsc(EndDateRequest.Status.PENDING).stream().map(EndDateRequestResponse::from).toList();
    }

    private void check(Project project, LocalDate newEnd, java.math.BigDecimal amountSpent) {
        if (project.getStatus() == Project.Status.CANCELLED) throw new IllegalArgumentException("Cancelled projects can't change their end date");
        if (project.getEndDate() == null) throw new IllegalArgumentException("Set the end date with Edit first");
        if (newEnd.equals(project.getEndDate())) throw new IllegalArgumentException("That is already the end date");
        if (project.getStartDate() != null && newEnd.isBefore(project.getStartDate())) {
            throw new IllegalArgumentException("The end date can't be before the start date");
        }
        if (!newEnd.isBefore(project.getEndDate())) return;

        // An earlier end date is a claim that the work is finished, so it has to hold up against the milestones.
        List<Milestone> milestones = milestoneRepository.findByProjectIdOrderBySequenceOrderAsc(project.getId());
        boolean allDone = !milestones.isEmpty() && milestones.stream()
                .allMatch(m -> m.getStatus() == Milestone.Status.COMPLETED || m.getStatus() == Milestone.Status.COMPLETED_LATE);
        if (!allDone) throw new IllegalArgumentException("Every milestone must be finished before the project can end early");
        if (newEnd.isAfter(LocalDate.now())) throw new IllegalArgumentException("An early finish can't be dated in the future");
        LocalDate lastFinished = milestones.stream().map(Milestone::getCompletedDate).filter(Objects::nonNull).max(LocalDate::compareTo).orElse(null);
        if (lastFinished != null && newEnd.isBefore(lastFinished)) {
            throw new IllegalArgumentException("The new end date can't be before the last milestone was finished");
        }
        if (amountSpent == null) throw new IllegalArgumentException("Say how much was actually spent");
    }

    private EndDateRequest pendingOrThrow(Long requestId) {
        EndDateRequest r = requestRepository.findById(requestId).orElseThrow(() -> new ResourceNotFoundException("End date request", requestId));
        if (r.getStatus() != EndDateRequest.Status.PENDING) throw new IllegalArgumentException("This request was already decided");
        return r;
    }

    private void decide(EndDateRequest r, EndDateRequest.Status status, String note, Long adminId) {
        r.setStatus(status);
        r.setDecisionNote(note);
        r.setDecidedBy(user(adminId));
        r.setDecidedAt(LocalDateTime.now());
    }

    private void apply(EndDateRequest r) {
        Project project = r.getProject();
        project.setEndDate(r.getNewEndDate());
        if (r.getAmountSpent() != null) project.setAmountSpent(r.getAmountSpent());
        projectRepository.save(project);
        statusService.refreshProject(project.getId());
    }

    private void alert(Project project, String message, Alert.Severity severity) {
        alertService.createAlert(project, null, Alert.AlertType.END_DATE_CHANGE, message, severity);
    }

    private User user(Long id) {
        return userRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("User", id));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public EndDateRequestService(final EndDateRequestRepository requestRepository, final ProjectRepository projectRepository,
                                 final MilestoneRepository milestoneRepository, final UserRepository userRepository,
                                 final StatusService statusService, final AlertService alertService, final AuditContext auditContext) {
        this.requestRepository = requestRepository;
        this.projectRepository = projectRepository;
        this.milestoneRepository = milestoneRepository;
        this.userRepository = userRepository;
        this.statusService = statusService;
        this.alertService = alertService;
        this.auditContext = auditContext;
    }
}
