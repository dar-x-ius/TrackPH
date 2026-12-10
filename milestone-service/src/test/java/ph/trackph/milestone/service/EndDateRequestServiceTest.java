package ph.trackph.milestone.service;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import ph.trackph.milestone.dto.request.EndDateChangeRequest;
import ph.trackph.milestone.dto.request.ProjectRequest;
import ph.trackph.milestone.dto.response.EndDateRequestResponse;
import ph.trackph.milestone.exception.UnauthorizedException;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.model.Project;
import ph.trackph.milestone.model.User;
import ph.trackph.milestone.repository.EndDateRequestRepository;
import ph.trackph.milestone.repository.MilestoneRepository;
import ph.trackph.milestone.repository.ProjectRepository;
import ph.trackph.milestone.repository.UserRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.profiles.active=dev")
@Transactional
class EndDateRequestServiceTest {
    private static final LocalDate TODAY = LocalDate.now();

    @Autowired EndDateRequestService endDateRequestService;
    @Autowired ProjectService projectService;
    @Autowired UserRepository userRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired MilestoneRepository milestoneRepository;
    @Autowired EndDateRequestRepository endDateRequestRepository;
    @Autowired EntityManager entityManager;

    @BeforeEach
    void bindRequest() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }

    @AfterEach
    void unbindRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private User user(User.Role role) {
        User u = new User();
        String unique = UUID.randomUUID().toString().substring(0, 8);
        u.setUsername(role.name().toLowerCase() + "-" + unique);
        u.setEmail(unique + "@example.test");
        u.setPasswordHash("not-a-real-hash");
        u.setRole(role);
        u.setAgencyName(role == User.Role.AGENCY ? "Agency " + unique : null);
        return userRepository.save(u);
    }

    private Project project(User agency, LocalDate end) {
        Project p = new Project();
        p.setName("End date test project");
        p.setAgency(agency);
        p.setStartDate(TODAY.minusDays(100));
        p.setEndDate(end);
        p.setOriginalEndDate(end);
        return projectRepository.save(p);
    }

    /** completedDaysAgo null leaves the milestone unfinished. */
    private Milestone milestone(Project p, LocalDate due, Integer completedDaysAgo) {
        Milestone m = new Milestone();
        m.setProject(p);
        m.setTitle("Milestone");
        m.setDueDate(due);
        if (completedDaysAgo != null) {
            m.setStatus(Milestone.Status.COMPLETED);
            m.setCompletedDate(TODAY.minusDays(completedDaysAgo));
        }
        return milestoneRepository.save(m);
    }

    private Project reload(Project p) {
        entityManager.flush();
        entityManager.clear();
        return projectRepository.findById(p.getId()).orElseThrow();
    }

    private static EndDateChangeRequest change(LocalDate newEnd, BigDecimal spent) {
        return new EndDateChangeRequest(newEnd, "Because of the rainy season", spent);
    }

    private static ProjectRequest edit(Project p, LocalDate end) {
        return new ProjectRequest(p.getName(), "Desc", p.getStartDate(), end, "Manila", null, null, new BigDecimal("1000"));
    }

    @Test
    void agencyRequestStaysPendingUntilAnAdminApproves() {
        User agency = user(User.Role.AGENCY), admin = user(User.Role.ADMIN);
        Project p = project(agency, TODAY.plusDays(30));

        EndDateRequestResponse req = endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), null), agency.getId(), false);
        assertEquals("PENDING", req.status());
        assertEquals(TODAY.plusDays(30), reload(p).getEndDate());

        endDateRequestService.approve(req.id(), null, admin.getId());
        assertEquals(TODAY.plusDays(60), reload(p).getEndDate());
        var history = endDateRequestService.history(p.getId());
        assertEquals(1, history.size());
        assertEquals("APPROVED", history.get(0).status());
        assertEquals(admin.getUsername(), history.get(0).decidedByUsername());
    }

    @Test
    void agencyCannotMoveASetEndDateThroughEdit() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));

        var refused = assertThrows(IllegalArgumentException.class,
                () -> projectService.update(p.getId(), edit(p, TODAY.plusDays(90)), agency.getId(), false));
        assertTrue(refused.getMessage().contains("Use an end-date change request"));
    }

    @Test
    void settingAMissingEndDateIsStillADirectEdit() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, null);

        projectService.update(p.getId(), edit(p, TODAY.plusDays(40)), agency.getId(), false);

        assertEquals(TODAY.plusDays(40), reload(p).getEndDate());
        assertTrue(endDateRequestRepository.findByProjectIdOrderByCreatedAtDescIdDesc(p.getId()).isEmpty());
    }

    @Test
    void onlyOnePendingRequestPerProject() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));
        endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), null), agency.getId(), false);

        var refused = assertThrows(IllegalArgumentException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY.plusDays(70), null), agency.getId(), false));
        assertTrue(refused.getMessage().contains("already has a pending"));
    }

    @Test
    void adminChangeIsAppliedAtOnceAndRecordedAsApproved() {
        User agency = user(User.Role.AGENCY), admin = user(User.Role.ADMIN);
        Project p = project(agency, TODAY.plusDays(30));

        EndDateRequestResponse req = endDateRequestService.request(p.getId(), change(TODAY.plusDays(45), null), admin.getId(), true);

        assertEquals("APPROVED", req.status());
        assertEquals(admin.getUsername(), req.decidedByUsername());
        assertEquals("Changed directly by an admin", req.decisionNote());
        assertEquals(TODAY.plusDays(45), reload(p).getEndDate());
    }

    @Test
    void otherAgencyCannotRequest() {
        Project p = project(user(User.Role.AGENCY), TODAY.plusDays(30));
        User other = user(User.Role.AGENCY);

        assertThrows(UnauthorizedException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), null), other.getId(), false));
    }

    @Test
    void earlyFinishNeedsEveryMilestoneDone() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));
        milestone(p, TODAY.plusDays(10), 5);
        milestone(p, TODAY.plusDays(20), null);

        var refused = assertThrows(IllegalArgumentException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY, new BigDecimal("500")), agency.getId(), false));
        assertTrue(refused.getMessage().contains("Every milestone must be finished"));
    }

    @Test
    void earlyFinishCannotPredateTheLastCompletion() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));
        milestone(p, TODAY.plusDays(10), 2);

        var refused = assertThrows(IllegalArgumentException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY.minusDays(5), new BigDecimal("500")), agency.getId(), false));
        assertTrue(refused.getMessage().contains("can't be before the last milestone was finished"));
    }

    @Test
    void earlyFinishCannotBeInTheFuture() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));
        milestone(p, TODAY.plusDays(10), 2);

        var refused = assertThrows(IllegalArgumentException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY.plusDays(3), new BigDecimal("500")), agency.getId(), false));
        assertTrue(refused.getMessage().contains("can't be dated in the future"));
    }

    @Test
    void earlyFinishNeedsAmountSpent() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));
        milestone(p, TODAY.plusDays(10), 2);

        var refused = assertThrows(IllegalArgumentException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY, null), agency.getId(), false));
        assertTrue(refused.getMessage().contains("Say how much was actually spent"));
    }

    @Test
    void approvedEarlyFinishReadsCompletedEarlyAndStoresSpent() {
        User agency = user(User.Role.AGENCY), admin = user(User.Role.ADMIN);
        Project p = project(agency, TODAY.plusDays(30));
        milestone(p, TODAY.plusDays(10), 2);

        EndDateRequestResponse req = endDateRequestService.request(p.getId(), change(TODAY.minusDays(2), new BigDecimal("750.50")), agency.getId(), false);
        assertTrue(req.earlyFinish());
        endDateRequestService.approve(req.id(), "Checked the turnover papers", admin.getId());

        Project after = reload(p);
        assertEquals(Project.Status.COMPLETED_EARLY, after.getStatus());
        assertEquals(0, new BigDecimal("750.50").compareTo(after.getAmountSpent()));
        assertEquals(TODAY.plusDays(30), after.getOriginalEndDate());
    }

    @Test
    void extensionRequestIgnoresAmountSpent() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));

        EndDateRequestResponse req = endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), new BigDecimal("10")), agency.getId(), false);

        assertNull(req.amountSpent());
    }

    @Test
    void approvalRechecksEarlyFinish() {
        User agency = user(User.Role.AGENCY), admin = user(User.Role.ADMIN);
        Project p = project(agency, TODAY.plusDays(30));
        milestone(p, TODAY.plusDays(10), 2);
        EndDateRequestResponse req = endDateRequestService.request(p.getId(), change(TODAY, new BigDecimal("500")), agency.getId(), false);
        milestone(p, TODAY.plusDays(20), null);

        var refused = assertThrows(IllegalArgumentException.class, () -> endDateRequestService.approve(req.id(), null, admin.getId()));
        assertTrue(refused.getMessage().contains("Every milestone must be finished"));
        assertEquals(TODAY.plusDays(30), reload(p).getEndDate());
    }

    @Test
    void decidedRequestCannotBeDecidedAgain() {
        User agency = user(User.Role.AGENCY), admin = user(User.Role.ADMIN);
        Project p = project(agency, TODAY.plusDays(30));
        EndDateRequestResponse req = endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), null), agency.getId(), false);
        endDateRequestService.reject(req.id(), "No weather data attached", admin.getId());

        var refused = assertThrows(IllegalArgumentException.class, () -> endDateRequestService.approve(req.id(), null, admin.getId()));
        assertTrue(refused.getMessage().contains("already decided"));
        assertEquals(1, endDateRequestService.history(p.getId()).size());
    }

    @Test
    void sameDateIsRefused() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));

        var refused = assertThrows(IllegalArgumentException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY.plusDays(30), null), agency.getId(), false));
        assertTrue(refused.getMessage().contains("already the end date"));
    }

    @Test
    void dateBeforeStartIsRefused() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));

        var refused = assertThrows(IllegalArgumentException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY.minusDays(200), new BigDecimal("1")), agency.getId(), false));
        assertTrue(refused.getMessage().contains("can't be before the start date"));
    }

    @Test
    void cancelledProjectCannotRequest() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));
        projectService.cancel(p.getId(), "Funding pulled", agency.getId(), false);

        var refused = assertThrows(IllegalArgumentException.class,
                () -> endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), null), agency.getId(), false));
        assertTrue(refused.getMessage().contains("Cancelled projects"));
    }

    @Test
    void rejectNeedsANote() {
        User agency = user(User.Role.AGENCY), admin = user(User.Role.ADMIN);
        Project p = project(agency, TODAY.plusDays(30));
        EndDateRequestResponse req = endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), null), agency.getId(), false);

        var refused = assertThrows(IllegalArgumentException.class, () -> endDateRequestService.reject(req.id(), "  ", admin.getId()));
        assertTrue(refused.getMessage().contains("Give a reason for rejecting"));
    }

    @Test
    void archivingAProjectRejectsItsPendingRequest() {
        User agency = user(User.Role.AGENCY), admin = user(User.Role.ADMIN);
        Project p = project(agency, TODAY.plusDays(30));
        EndDateRequestResponse req = endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), null), agency.getId(), false);

        projectService.delete(p.getId(), agency.getId(), false);
        entityManager.flush();
        entityManager.clear();

        // A pending request on an archived project used to break this list for every project.
        assertTrue(endDateRequestService.pending().stream().noneMatch(r -> r.id().equals(req.id())));
        assertThrows(IllegalArgumentException.class, () -> endDateRequestService.approve(req.id(), null, admin.getId()));
    }

    @Test
    void projectResponseFlagsAPendingRequest() {
        User agency = user(User.Role.AGENCY);
        Project p = project(agency, TODAY.plusDays(30));
        endDateRequestService.request(p.getId(), change(TODAY.plusDays(60), null), agency.getId(), false);

        assertTrue(projectService.findById(p.getId()).pendingEndDateRequest());
    }
}
