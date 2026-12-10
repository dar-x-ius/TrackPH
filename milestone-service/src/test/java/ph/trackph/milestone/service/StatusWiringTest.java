package ph.trackph.milestone.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import ph.trackph.milestone.dto.request.MilestoneRequest;
import ph.trackph.milestone.dto.request.EndDateChangeRequest;
import ph.trackph.milestone.dto.request.ProjectRequest;
import ph.trackph.milestone.dto.response.MilestoneResponse;
import ph.trackph.milestone.dto.response.ProjectResponse;
import ph.trackph.milestone.exception.UnauthorizedException;
import ph.trackph.milestone.model.Attachment;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.model.Project;
import ph.trackph.milestone.model.User;
import ph.trackph.milestone.repository.AlertRepository;
import ph.trackph.milestone.repository.AttachmentRepository;
import ph.trackph.milestone.scheduler.StatusBackfillRunner;
import ph.trackph.milestone.repository.MilestoneRepository;
import ph.trackph.milestone.repository.ProjectRepository;
import ph.trackph.milestone.repository.UserRepository;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(properties = "spring.profiles.active=dev")
@Transactional
class StatusWiringTest {
    @Autowired ObjectMapper objectMapper;
    @Autowired MilestoneService milestoneService;
    @Autowired AttachmentService attachmentService;
    @Autowired StatusService statusService;
    @Autowired ProjectService projectService;
    @Autowired EndDateRequestService endDateRequestService;
    @Autowired StatusBackfillRunner backfillRunner;
    @Autowired ph.trackph.milestone.scheduler.AlertScheduler alertScheduler;
    @Autowired AlertRepository alertRepository;
    @Autowired UserRepository userRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired MilestoneRepository milestoneRepository;
    @Autowired AttachmentRepository attachmentRepository;
    @Autowired EntityManager entityManager;
    @Autowired AlertService alertService;
    @Autowired ProofCategoryService proofCategoryService;
    @Autowired ph.trackph.milestone.repository.AuditLogRepository auditLogRepository;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @BeforeEach
    void bindRequest() {
        // AuditContext is request-scoped; services that audit-log need a request bound outside MVC.
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }

    @AfterEach
    void unbindRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private User agency() {
        User u = new User();
        String unique = UUID.randomUUID().toString().substring(0, 8);
        u.setUsername("agency-" + unique);
        u.setEmail(unique + "@example.test");
        u.setPasswordHash("not-a-real-hash");
        u.setRole(User.Role.AGENCY);
        u.setFullName("Test Agency");
        return userRepository.save(u);
    }

    private User admin() {
        User u = agency();
        u.setRole(User.Role.ADMIN);
        return userRepository.save(u);
    }

    private Project project(User agency) {
        Project p = new Project();
        p.setName("Test project");
        p.setAgency(agency);
        p.setStartDate(LocalDate.now().minusDays(100));
        p.setEndDate(LocalDate.now().plusDays(100));
        p.setOriginalEndDate(p.getEndDate());
        return projectRepository.save(p);
    }

    private Milestone milestone(Project p, int dueInDays, int order) {
        Milestone m = new Milestone();
        m.setProject(p);
        m.setTitle("Milestone " + order);
        m.setDueDate(LocalDate.now().plusDays(dueInDays));
        m.setSequenceOrder(order);
        return milestoneRepository.save(m);
    }

    private Attachment attach(Milestone m, User uploader) {
        Attachment a = new Attachment();
        a.setMilestone(m);
        a.setUploadedBy(uploader);
        a.setOriginalFilename("proof.pdf");
        a.setStoredFilename(UUID.randomUUID() + ".pdf");
        a.setContentType("application/pdf");
        a.setFileSize(10);
        return attachmentRepository.save(a);
    }

    /** Stamps the claim on the milestone's newest proof, the way an upload does, then lets StatusService work it out. */
    private void claim(Milestone m, Milestone.Claim claim) {
        Attachment newest = attachmentRepository.findByMilestoneIdOrderByCreatedAtDescIdDesc(m.getId()).get(0);
        newest.setClaim(claim);
        attachmentRepository.save(newest);
        statusService.refreshMilestone(m.getId());
    }

    @Test
    void startupBackfillAlertsForAMissedMidnightOnlyOnce() {
        User agency = agency();
        Project p = project(agency);
        Milestone late = milestone(p, -4, 1);
        long before = alertRepository.count();

        backfillRunner.run(null);
        assertEquals(before + 1, alertRepository.count());
        assertEquals("OVERDUE", MilestoneResponse.from(milestoneRepository.findById(late.getId()).orElseThrow()).status());

        backfillRunner.run(null);
        assertEquals(before + 1, alertRepository.count());
    }

    @Test
    void cancelRecordsReasonAndSticksThroughRefresh() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        attach(m, agency);

        ProjectResponse cancelled = projectService.cancel(p.getId(), "Budget reallocated", agency.getId(), false);
        statusService.refreshMilestone(m.getId());
        statusService.refreshProject(p.getId());

        assertEquals("CANCELLED", cancelled.status());
        assertEquals("Budget reallocated", cancelled.cancelReason());
        entityManager.flush();
        entityManager.clear();
        assertEquals(Project.Status.CANCELLED, projectRepository.findById(p.getId()).orElseThrow().getStatus());
    }

    @Test
    void cancelNeedsAReason() {
        User agency = agency();
        Project p = project(agency);

        assertThrows(IllegalArgumentException.class, () -> projectService.cancel(p.getId(), "  ", agency.getId(), false));
    }

    @Test
    void cancelRejectsOtherAgencies() {
        Project p = project(agency());
        User other = agency();

        assertThrows(UnauthorizedException.class, () -> projectService.cancel(p.getId(), "Not mine", other.getId(), false));
    }

    private ProjectRequest request(String name, LocalDate end) {
        return new ProjectRequest(name, null, LocalDate.now().minusDays(100), end, null, null, null, null);
    }

    @Test
    void originalEndDateIsSetOnceAndNeverMoves() {
        User agency = agency();
        LocalDate end = LocalDate.now().plusDays(100);

        ProjectResponse created = projectService.create(agency.getId(), request("P", end));
        assertEquals(end, created.originalEndDate());
        assertFalse(created.endDateExtended());

        // A set end date only moves through a request now; an admin's is applied at once.
        User admin = admin();
        endDateRequestService.request(created.id(), new EndDateChangeRequest(end.plusDays(30), "Rain delay", null), admin.getId(), true);
        ProjectResponse extended = projectService.findById(created.id());
        assertEquals(end, extended.originalEndDate());
        assertEquals(end.plusDays(30), extended.endDate());
        assertTrue(extended.endDateExtended());

        // Pulling the date in is an early finish, which needs every milestone done and an amount spent.
        Milestone done = milestone(projectRepository.findById(created.id()).orElseThrow(), 10, 1);
        done.setStatus(Milestone.Status.COMPLETED);
        done.setCompletedDate(LocalDate.now().minusDays(1));
        milestoneRepository.save(done);
        endDateRequestService.request(created.id(), new EndDateChangeRequest(LocalDate.now(), "Finished early", new java.math.BigDecimal("100")), admin.getId(), true);
        ProjectResponse shortened = projectService.findById(created.id());
        assertEquals(end, shortened.originalEndDate());
        assertFalse(shortened.endDateExtended());
    }

    @Test
    void endDateAddedLaterBecomesTheOriginal() {
        User agency = agency();
        ProjectResponse created = projectService.create(agency.getId(), request("P", null));
        LocalDate end = LocalDate.now().plusDays(50);

        ProjectResponse updated = projectService.update(created.id(), request("P", end), agency.getId(), false);

        assertEquals(end, updated.originalEndDate());
        assertFalse(updated.endDateExtended());
    }

    @Test
    void extendingTheEndDateClearsDelayed() {
        User agency = agency();
        Project p = project(agency);
        p.setEndDate(LocalDate.now().minusDays(1));
        projectRepository.save(p);
        milestone(p, 5, 1);
        statusService.refreshProject(p.getId());
        assertEquals(Project.Status.DELAYED, projectRepository.findById(p.getId()).orElseThrow().getStatus());

        endDateRequestService.request(p.getId(), new EndDateChangeRequest(LocalDate.now().plusDays(30), "Extended", null), admin().getId(), true);

        assertEquals("PLANNED", projectService.findById(p.getId()).status());
    }

    @Test
    void uploadWithoutAClaimIsRejected() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        MockMultipartFile file = new MockMultipartFile("file", "proof.pdf", "application/pdf", new byte[]{1});

        assertThrows(IllegalArgumentException.class,
                () -> attachmentService.upload(m.getId(), file, null, null, agency.getId(), false));
        assertEquals(0, attachmentRepository.countByMilestoneId(m.getId()));
    }

    @Test
    void restoringAProofBringsItsClaimBack() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        Attachment proof = attach(m, agency);
        claim(m, Milestone.Claim.COMPLETED);
        attachmentService.delete(m.getId(), proof.getId(), agency.getId(), false);

        attachmentService.restore(m.getId(), proof.getId());

        entityManager.flush();
        entityManager.clear();
        Milestone after = milestoneRepository.findById(m.getId()).orElseThrow();
        // The claim now lives on the proof, so a restored proof speaks for itself again.
        assertEquals(Milestone.Status.COMPLETED, after.getStatus());
        assertEquals(Milestone.Claim.COMPLETED, after.getClaim());
    }

    @Test
    void archivedListingShowsWhoAndWhenButNotTheFileName() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        Attachment proof = attach(m, agency);
        proof.setOriginalFilename("secret-id-scan.pdf");
        attachmentRepository.save(proof);
        attachmentService.delete(m.getId(), proof.getId(), agency.getId(), false);
        entityManager.flush();

        var rows = attachmentService.findArchivedByMilestone(m.getId());

        assertEquals(1, rows.size());
        assertTrue(rows.get(0).containsKey("uploadedByUsername"));
        assertTrue(rows.get(0).containsKey("deletedAt"));
        assertFalse(rows.get(0).containsKey("originalFilename"));
        assertFalse(rows.get(0).toString().contains("secret-id-scan"));
    }

    @Test
    void auditTrailOfADeletedProofNeverCarriesTheFileName() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        Attachment proof = attach(m, agency);
        proof.setOriginalFilename("secret-id-scan.pdf");
        attachmentRepository.save(proof);

        attachmentService.delete(m.getId(), proof.getId(), agency.getId(), false);

        Object details = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes())
                .getRequest().getAttribute("auditDetails");
        assertFalse(String.valueOf(details).contains("secret-id-scan"));
    }

    @Test
    void midnightJobRederivesAProjectOnceItsEndDatePasses() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, -20, 1);
        milestone(p, 5, 2);
        attach(m, agency);
        claim(m, Milestone.Claim.COMPLETED);
        // The project was last refreshed while its end date was still ahead, so it was stored as IN_PROGRESS.
        p.setEndDate(LocalDate.now().minusDays(1));
        p.setStatus(Project.Status.IN_PROGRESS);
        projectRepository.save(p);
        entityManager.flush();

        alertScheduler.checkOverdueMilestones();

        entityManager.flush();
        entityManager.clear();
        assertEquals(Project.Status.DELAYED, projectRepository.findById(p.getId()).orElseThrow().getStatus());
    }

    @Test
    void staleClientStatusFieldIsIgnored() {
        String json = "{\"title\":\"t\",\"dueDate\":\"2027-01-01\",\"sequenceOrder\":1,\"status\":\"COMPLETED\",\"completedDate\":\"2026-01-01\"}";
        assertDoesNotThrow(() -> objectMapper.readValue(json, MilestoneRequest.class));
    }

    @Test
    void milestoneCreateStartsPending() {
        User agency = agency();
        Project p = project(agency);

        MilestoneResponse created = milestoneService.create(p.getId(),
                new MilestoneRequest("t", null, LocalDate.now().plusDays(10), 1), agency.getId(), false);

        assertEquals("PENDING", created.status());
        assertFalse(created.needsReview());
    }

    @Test
    void milestoneCreatedPastDueIsOverdueAndProjectDelayed() {
        User agency = agency();
        Project p = project(agency);

        MilestoneResponse created = milestoneService.create(p.getId(),
                new MilestoneRequest("t", null, LocalDate.now().minusDays(1), 1), agency.getId(), false);

        assertEquals("OVERDUE", created.status());
        entityManager.flush();
        entityManager.clear();
        assertEquals(Project.Status.DELAYED, projectRepository.findById(p.getId()).orElseThrow().getStatus());
    }

    @Test
    void attachmentDeleteDropsStatusThroughTheService() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        Attachment proof = attach(m, agency);
        claim(m, Milestone.Claim.COMPLETED);

        attachmentService.delete(m.getId(), proof.getId(), agency.getId(), false);

        entityManager.flush();
        entityManager.clear();
        assertEquals(Milestone.Status.PENDING, milestoneRepository.findById(m.getId()).orElseThrow().getStatus());
    }

    @Test
    void completedMilestoneResponseCarriesAsterisk() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        attach(m, agency);
        claim(m, Milestone.Claim.COMPLETED);
        entityManager.flush();
        entityManager.clear();

        assertTrue(MilestoneResponse.from(milestoneRepository.findById(m.getId()).orElseThrow()).needsReview());
        Project reloaded = projectRepository.findById(p.getId()).orElseThrow();
        assertTrue(ProjectResponse.from(reloaded).needsReview());
    }

    @Test
    void agencyCannotArchiveAMilestoneOnceAProofIsVerifiedButAnAdminCan() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        Attachment proof = attach(m, agency);
        proof.setReviewState(Attachment.ReviewState.VERIFIED);
        attachmentRepository.save(proof);

        assertThrows(UnauthorizedException.class, () -> milestoneService.delete(m.getId(), agency.getId(), false));

        milestoneService.delete(m.getId(), admin().getId(), true);
        entityManager.flush();
        entityManager.clear();
        assertTrue(milestoneRepository.findById(m.getId()).isEmpty());
        assertTrue(attachmentRepository.findById(proof.getId()).isEmpty());
        assertEquals(1, milestoneService.findArchived(p.getId()).size());
    }

    @Test
    void otherAgenciesCannotArchiveAMilestone() {
        Milestone m = milestone(project(agency()), 30, 1);
        assertThrows(UnauthorizedException.class, () -> milestoneService.delete(m.getId(), agency().getId(), false));
    }

    @Test
    void restoringAMilestoneBringsBackOnlyTheProofsArchivedWithIt() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 30, 1);
        Attachment deletedEarlier = attach(m, agency);
        Attachment kept = attach(m, agency);
        attachmentService.delete(m.getId(), deletedEarlier.getId(), agency.getId(), false);
        entityManager.flush();
        entityManager.clear();
        milestoneService.delete(m.getId(), agency.getId(), false);
        entityManager.flush();
        entityManager.clear();

        milestoneService.restore(m.getId());
        entityManager.flush();
        entityManager.clear();

        assertTrue(milestoneRepository.findById(m.getId()).isPresent());
        assertTrue(attachmentRepository.findById(kept.getId()).isPresent());
        assertTrue(attachmentRepository.findById(deletedEarlier.getId()).isEmpty());
    }

    @Test
    void restoringAProjectLeavesAMilestoneArchivedOnItsOwnArchived() {
        User agency = agency();
        Project p = project(agency);
        Milestone archivedAlone = milestone(p, 30, 1);
        Milestone other = milestone(p, 40, 2);
        milestoneService.delete(archivedAlone.getId(), agency.getId(), false);
        entityManager.flush();
        entityManager.clear();
        projectService.delete(p.getId(), agency.getId(), false);
        entityManager.flush();
        entityManager.clear();

        projectService.restore(p.getId());
        entityManager.flush();
        entityManager.clear();

        assertTrue(milestoneRepository.findById(other.getId()).isPresent());
        assertTrue(milestoneRepository.findById(archivedAlone.getId()).isEmpty());
        // And a milestone can't be restored on its own while its project is archived.
        projectService.delete(p.getId(), agency.getId(), false);
        entityManager.flush();
        entityManager.clear();
        assertThrows(ph.trackph.milestone.exception.ResourceNotFoundException.class, () -> milestoneService.restore(archivedAlone.getId()));
    }

    @Test
    void archivingAStrayOpenMilestoneLetsTheProjectFinishAndRestoringUndoesIt() {
        User agency = agency();
        Project p = project(agency);
        Milestone last = milestone(p, 100, 2); // due on the project end date
        attach(last, agency);
        claim(last, Milestone.Claim.COMPLETED);
        Milestone stray = milestone(p, 30, 1);
        statusService.refreshMilestone(stray.getId());
        entityManager.flush();
        entityManager.clear();
        assertEquals(Project.Status.IN_PROGRESS, projectRepository.findById(p.getId()).orElseThrow().getStatus());

        milestoneService.delete(stray.getId(), agency.getId(), false);
        entityManager.flush();
        entityManager.clear();
        assertEquals(Project.Status.COMPLETED, projectRepository.findById(p.getId()).orElseThrow().getStatus());

        milestoneService.restore(stray.getId());
        entityManager.flush();
        entityManager.clear();
        assertEquals(Project.Status.IN_PROGRESS, projectRepository.findById(p.getId()).orElseThrow().getStatus());
    }

    @Test
    void milestonePinIsOptionalSurvivesAReportAndCanBeRemoved() {
        User agency = agency();
        Project p = project(agency);
        LocalDate due = LocalDate.now().plusDays(10);
        MilestoneResponse created = milestoneService.create(p.getId(),
                new MilestoneRequest("Stretch 2", null, due, 1, 14.6, 121.0, null), agency.getId(), false);
        assertEquals(14.6, created.latitude());

        // The report form doesn't send a pin, so it mustn't wipe the one that's there.
        MilestoneResponse reported = milestoneService.submitReport(created.id(), new MilestoneRequest("Stretch 2", "notes", due, 1), agency.getId(), false);
        assertEquals(121.0, reported.longitude());

        MilestoneResponse cleared = milestoneService.update(created.id(), new MilestoneRequest("Stretch 2", null, due, 1, null, null, true), agency.getId(), false);
        assertNull(cleared.latitude());
        assertThrows(IllegalArgumentException.class, () -> milestoneService.update(created.id(),
                new MilestoneRequest("Stretch 2", null, due, 1, 14.6, null, null), agency.getId(), false));
    }

    @Test
    void cancellingTwiceIsRefusedAndKeepsTheFirstReason() {
        User agency = agency();
        Project p = project(agency);
        projectService.cancel(p.getId(), "Funds pulled", agency.getId(), false);

        assertThrows(IllegalArgumentException.class, () -> projectService.cancel(p.getId(), "Another reason", agency.getId(), false));
        assertEquals("Funds pulled", projectRepository.findById(p.getId()).orElseThrow().getCancelReason());
    }

    @Test
    void quietRecalculationLeavesAnAuditRowForEachStatusItChanges() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 10, 1);
        // An old hand-typed COMPLETED with no proof behind it, the case the startup check exists for.
        m.setStatus(Milestone.Status.COMPLETED);
        m.setCompletedDate(LocalDate.now().minusDays(1));
        milestoneRepository.save(m);
        entityManager.flush();

        statusService.refreshAllQuietly();
        entityManager.flush();

        var rows = auditLogRepository.findByEntityTypeAndEntityId("Milestone", m.getId(), org.springframework.data.domain.Pageable.unpaged()).getContent();
        var row = rows.stream().filter(r -> StatusService.CATCH_UP_ACTION.equals(r.getAction())).findFirst().orElseThrow();
        assertNull(row.getUser());
        assertTrue(row.getDetails().contains("\"before\":{\"status\":\"COMPLETED\""), row.getDetails());
        assertTrue(row.getDetails().contains("\"after\":{\"status\":\"PENDING\""), row.getDetails());
    }

    @Test
    void alertsOnAnArchivedProjectSaySoInsteadOfLinkingToA404() {
        User agency = agency();
        Project p = project(agency);
        alertService.createAlert(p, null, ph.trackph.milestone.model.Alert.AlertType.STATUS_CHANGE, "test alert", ph.trackph.milestone.model.Alert.Severity.LOW);
        projectService.delete(p.getId(), agency.getId(), false);
        entityManager.flush();
        entityManager.clear();

        var mine = alertService.findAll(org.springframework.data.domain.PageRequest.of(0, 500)).getContent().stream()
                .filter(a -> a.projectId().equals(p.getId())).toList();
        assertFalse(mine.isEmpty());
        assertTrue(mine.stream().allMatch(ph.trackph.milestone.dto.response.AlertResponse::projectArchived));
    }

    /**
     * Flyway is off in the dev profile, so V14 never runs in tests. Its schema changes are plain column adds that
     * Hibernate validates on a real database anyway; the part worth checking is the data backfill, so this runs
     * V14's own UPDATE statements against rows set up the way a phase 1 database looked.
     */
    @Test
    void v14BackfillsClaimsFromLiveProofsAndTheOriginalEndDate() throws Exception {
        User agency = agency();
        Project p = project(agency);
        Milestone withProof = milestone(p, 10, 1);
        Milestone onlyDeletedProof = milestone(p, 20, 2);
        attach(withProof, agency);
        Attachment gone = attach(onlyDeletedProof, agency);
        entityManager.flush();
        jdbcTemplate.update("UPDATE milestone_attachments SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?", gone.getId());
        jdbcTemplate.update("UPDATE milestones SET claim = NULL WHERE project_id = ?", p.getId());
        jdbcTemplate.update("UPDATE projects SET original_end_date = NULL WHERE id = ?", p.getId());

        String sql = new String(new org.springframework.core.io.ClassPathResource("db/migration/V14__claimed_status_and_original_end_date.sql")
                .getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        int ran = 0;
        for (String statement : sql.replaceAll("(?m)^--.*$", "").split(";")) {
            if (statement.strip().startsWith("UPDATE")) { jdbcTemplate.update(statement.strip()); ran++; }
        }
        assertEquals(2, ran, "V14's backfill statements changed; update this test");

        assertEquals("COMPLETED", jdbcTemplate.queryForObject("SELECT claim FROM milestones WHERE id = ?", String.class, withProof.getId()));
        assertNull(jdbcTemplate.queryForObject("SELECT claim FROM milestones WHERE id = ?", String.class, onlyDeletedProof.getId()));
        assertEquals(p.getEndDate(), jdbcTemplate.queryForObject("SELECT original_end_date FROM projects WHERE id = ?", LocalDate.class, p.getId()));
    }

    @Test
    void aCancelledProjectTakesNoNewMilestonesEditsReportsOrProofs() {
        User agency = agency();
        Project p = project(agency);
        Milestone m = milestone(p, 10, 1);
        projectService.cancel(p.getId(), "Funds pulled", agency.getId(), false);
        LocalDate due = LocalDate.now().plusDays(10);
        MockMultipartFile file = new MockMultipartFile("file", "proof.pdf", "application/pdf", new byte[]{4});

        assertThrows(IllegalArgumentException.class, () -> milestoneService.create(p.getId(), new MilestoneRequest("New", null, due, 2), agency.getId(), false));
        assertThrows(IllegalArgumentException.class, () -> milestoneService.update(m.getId(), new MilestoneRequest("Renamed", null, due, 1), agency.getId(), false));
        assertThrows(IllegalArgumentException.class, () -> milestoneService.submitReport(m.getId(), new MilestoneRequest("Milestone 1", "late notes", due, 1), agency.getId(), false));
        // Admins too: cancelling closes the record, it isn't an ownership rule.
        Long category = proofCategoryService.create("Cancel test " + UUID.randomUUID().toString().substring(0, 8), null).id();
        var refused = assertThrows(IllegalArgumentException.class, () -> attachmentService.upload(m.getId(), file, Milestone.Claim.IN_PROGRESS, category, agency.getId(), true));
        assertTrue(refused.getMessage().contains("cancelled"), refused.getMessage());
        assertEquals(0, attachmentRepository.countByMilestoneId(m.getId()));
        assertDoesNotThrow(() -> milestoneService.delete(m.getId(), agency.getId(), false));
    }
}
