package ph.trackph.milestone.service;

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
import ph.trackph.milestone.dto.response.MilestoneResponse;
import ph.trackph.milestone.exception.UnauthorizedException;
import ph.trackph.milestone.model.Attachment;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.model.Project;
import ph.trackph.milestone.model.User;
import ph.trackph.milestone.repository.AttachmentRepository;
import ph.trackph.milestone.repository.MilestoneRepository;
import ph.trackph.milestone.repository.ProjectRepository;
import ph.trackph.milestone.repository.UserRepository;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.profiles.active=dev")
@Transactional
class ReviewServiceTest {
    @Autowired ReviewService reviewService;
    @Autowired AttachmentService attachmentService;
    @Autowired UserRepository userRepository;
    @Autowired ProjectRepository projectRepository;
    @Autowired MilestoneRepository milestoneRepository;
    @Autowired AttachmentRepository attachmentRepository;
    @Autowired EntityManager entityManager;
    @Autowired ProjectService projectService;
    @Autowired ProofCategoryService proofCategoryService;
    @Autowired ph.trackph.milestone.repository.ProofCategoryRepository proofCategoryRepository;

    /** The dev profile has no Flyway, so no seeded categories: each test makes what it needs. */
    private Long category(ph.trackph.milestone.model.ProofCategory.Kind kind) {
        return proofCategoryService.create("Test category " + UUID.randomUUID().toString().substring(0, 8), kind).id();
    }

    @BeforeEach
    void bindRequest() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
    }

    @AfterEach
    void unbindRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private User user(User.Role role, String agencyName) {
        User u = new User();
        String unique = UUID.randomUUID().toString().substring(0, 8);
        u.setUsername(role.name().toLowerCase() + "-" + unique);
        u.setEmail(unique + "@example.test");
        u.setPasswordHash("not-a-real-hash");
        u.setRole(role);
        u.setAgencyName(agencyName);
        return userRepository.save(u);
    }

    private Milestone milestone(User agency, int dueInDays) {
        Project p = new Project();
        p.setName("Review test project");
        p.setAgency(agency);
        p.setStartDate(LocalDate.now().minusDays(100));
        p.setEndDate(LocalDate.now().plusDays(100));
        p.setOriginalEndDate(p.getEndDate());
        projectRepository.save(p);
        Milestone m = new Milestone();
        m.setProject(p);
        m.setTitle("Milestone");
        m.setDueDate(LocalDate.now().plusDays(dueInDays));
        return milestoneRepository.save(m);
    }

    private Long upload(Milestone m, User agency, Milestone.Claim claim, byte[] content) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "proof.pdf", "application/pdf", content);
        return attachmentService.upload(m.getId(), file, claim, category(ph.trackph.milestone.model.ProofCategory.Kind.ANY), agency.getId(), false).id();
    }

    private Milestone reload(Milestone m) {
        entityManager.flush();
        entityManager.clear();
        return milestoneRepository.findById(m.getId()).orElseThrow();
    }

    @Test
    void rejectingTheCompletedProofFallsBackToTheEarlierClaim() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        User reviewer = user(User.Role.REVIEWER, null);
        Milestone m = milestone(agency, 30);
        upload(m, agency, Milestone.Claim.IN_PROGRESS, new byte[]{1});
        Long fake = upload(m, agency, Milestone.Claim.COMPLETED, new byte[]{2});
        assertEquals(Milestone.Status.COMPLETED, reload(m).getStatus());

        reviewService.vote(m.getId(), fake, reviewer.getId(), false, "Photo is from another site");

        Milestone after = reload(m);
        assertEquals(Milestone.Status.IN_PROGRESS, after.getStatus());
        assertNull(after.getCompletedDate());
        assertEquals(Attachment.ReviewState.REJECTED, attachmentRepository.findById(fake).orElseThrow().getReviewState());
    }

    @Test
    void verifyingEveryProofClearsTheAsterisk() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        User admin = user(User.Role.ADMIN, null);
        Milestone m = milestone(agency, 30);
        Long proof = upload(m, agency, Milestone.Claim.COMPLETED, new byte[]{1});
        assertTrue(MilestoneResponse.from(reload(m)).needsReview());

        reviewService.vote(m.getId(), proof, admin.getId(), true, null);

        assertFalse(MilestoneResponse.from(reload(m)).needsReview());
    }

    @Test
    void whoMayNotVote() throws Exception {
        User owner = user(User.Role.AGENCY, "Agency A");
        User sameAgencyOtherLogin = user(User.Role.AGENCY, " agency a ");
        User citizen = user(User.Role.PUBLIC, null);
        User otherAgency = user(User.Role.AGENCY, "Agency B");
        Milestone m = milestone(owner, 30);
        Long proof = upload(m, owner, Milestone.Claim.COMPLETED, new byte[]{1});

        assertThrows(UnauthorizedException.class, () -> reviewService.vote(m.getId(), proof, owner.getId(), true, null));
        assertThrows(UnauthorizedException.class, () -> reviewService.vote(m.getId(), proof, sameAgencyOtherLogin.getId(), true, null));
        assertThrows(UnauthorizedException.class, () -> reviewService.vote(m.getId(), proof, citizen.getId(), true, null));
        // Rejections are public, so they need a reason.
        assertThrows(IllegalArgumentException.class, () -> reviewService.vote(m.getId(), proof, otherAgency.getId(), false, "  "));
        assertDoesNotThrow(() -> reviewService.vote(m.getId(), proof, otherAgency.getId(), true, null));
    }

    @Test
    void anAdminWhoUploadedCannotReviewTheirOwnProof() throws Exception {
        User owner = user(User.Role.AGENCY, "Agency A");
        User admin = user(User.Role.ADMIN, null);
        Milestone m = milestone(owner, 30);
        MockMultipartFile file = new MockMultipartFile("file", "proof.pdf", "application/pdf", new byte[]{1});
        Long proof = attachmentService.upload(m.getId(), file, Milestone.Claim.COMPLETED, category(ph.trackph.milestone.model.ProofCategory.Kind.ANY), admin.getId(), true).id();

        assertThrows(UnauthorizedException.class, () -> reviewService.vote(m.getId(), proof, admin.getId(), true, null));
    }

    @Test
    void consensusNeedsEnoughVotesAndATieWaits() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        User r1 = user(User.Role.REVIEWER, null), r2 = user(User.Role.REVIEWER, null);
        Milestone m = milestone(agency, 30);
        Long proof = upload(m, agency, Milestone.Claim.COMPLETED, new byte[]{1});
        reviewService.setMinVotes(2);

        reviewService.vote(m.getId(), proof, r1.getId(), true, null);
        assertEquals(Attachment.ReviewState.UNREVIEWED, attachmentRepository.findById(proof).orElseThrow().getReviewState());
        reviewService.vote(m.getId(), proof, r2.getId(), false, "Blurry, can't tell");
        assertEquals(Attachment.ReviewState.UNREVIEWED, attachmentRepository.findById(proof).orElseThrow().getReviewState());

        // Changing your vote replaces it rather than adding a second one.
        reviewService.vote(m.getId(), proof, r2.getId(), true, null);
        assertEquals(Attachment.ReviewState.VERIFIED, attachmentRepository.findById(proof).orElseThrow().getReviewState());

        // Raising the bar later re-opens proofs that no longer have enough votes.
        reviewService.setMinVotes(3);
        assertEquals(Attachment.ReviewState.UNREVIEWED, attachmentRepository.findById(proof).orElseThrow().getReviewState());
    }

    @Test
    void queueFlagsReusedFilesAndLastMinuteUploadsAndHidesWhatYouCantReview() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        User reviewer = user(User.Role.REVIEWER, null);
        Milestone early = milestone(agency, 30);
        Milestone late = milestone(agency, 0);
        Long plain = upload(early, agency, Milestone.Claim.IN_PROGRESS, new byte[]{1});
        Long reused = upload(late, agency, Milestone.Claim.COMPLETED, new byte[]{9, 9});
        upload(early, agency, Milestone.Claim.COMPLETED, new byte[]{9, 9});
        entityManager.flush();

        var queue = reviewService.queue(reviewer.getId());
        var first = queue.stream().filter(i -> i.attachmentId().equals(reused)).findFirst().orElseThrow();
        assertEquals(2, first.flags().size());
        assertTrue(queue.stream().anyMatch(i -> i.attachmentId().equals(plain) && i.flags().isEmpty()));
        assertTrue(queue.indexOf(first) < queue.indexOf(queue.stream().filter(i -> i.attachmentId().equals(plain)).findFirst().orElseThrow()));

        assertTrue(reviewService.queue(agency.getId()).stream().noneMatch(i -> i.attachmentId().equals(plain)));
    }

    @Test
    void changingYourVoteKeepsTheEarlierOneInTheHistory() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        User reviewer = user(User.Role.REVIEWER, null);
        Milestone m = milestone(agency, 30);
        Long proof = upload(m, agency, Milestone.Claim.COMPLETED, new byte[]{1});

        reviewService.vote(m.getId(), proof, reviewer.getId(), true, "Looks fine");
        reviewService.vote(m.getId(), proof, reviewer.getId(), false, "Second look: wrong site");

        var shown = reviewService.findByMilestone(m.getId(), null).get(0);
        assertEquals(1, shown.votes().size());
        assertEquals(2, shown.history().size());
        assertTrue(shown.history().get(0).upvote());
        assertEquals("Second look: wrong site", shown.history().get(1).reason());
    }

    @Test
    void theOwnerCantDeleteAProofOnceItIsVerified() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        User reviewer = user(User.Role.REVIEWER, null);
        User admin = user(User.Role.ADMIN, null);
        Milestone m = milestone(agency, 30);
        Long proof = upload(m, agency, Milestone.Claim.COMPLETED, new byte[]{7});
        reviewService.vote(m.getId(), proof, reviewer.getId(), true, null);

        var refused = assertThrows(UnauthorizedException.class, () -> attachmentService.delete(m.getId(), proof, agency.getId(), false));
        assertTrue(refused.getMessage().contains("verified"));
        attachmentService.delete(m.getId(), proof, admin.getId(), true);
    }

    @Test
    void uploadNeedsACategoryThatIsntHidden() {
        User agency = user(User.Role.AGENCY, "Agency A");
        Milestone m = milestone(agency, 30);
        MockMultipartFile file = new MockMultipartFile("file", "proof.pdf", "application/pdf", new byte[]{1});
        Long hidden = category(ph.trackph.milestone.model.ProofCategory.Kind.ANY);
        proofCategoryService.update(hidden, null, null, true);

        assertThrows(IllegalArgumentException.class, () -> attachmentService.upload(m.getId(), file, Milestone.Claim.COMPLETED, null, agency.getId(), false));
        assertThrows(IllegalArgumentException.class, () -> attachmentService.upload(m.getId(), file, Milestone.Claim.COMPLETED, hidden, agency.getId(), false));
        assertThrows(IllegalArgumentException.class, () -> attachmentService.upload(m.getId(), file, Milestone.Claim.COMPLETED, 999_999L, agency.getId(), false));
        assertEquals(0, attachmentRepository.countByMilestoneId(m.getId()));
    }

    @Test
    void queueFlagsAPhotoCategoryHoldingAPdf() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        User reviewer = user(User.Role.REVIEWER, null);
        Milestone m = milestone(agency, 30);
        MockMultipartFile pdf = new MockMultipartFile("file", "proof.pdf", "application/pdf", new byte[]{7});
        Long proof = attachmentService.upload(m.getId(), pdf, Milestone.Claim.IN_PROGRESS, category(ph.trackph.milestone.model.ProofCategory.Kind.IMAGE), agency.getId(), false).id();
        entityManager.flush();

        var row = reviewService.queue(reviewer.getId()).stream().filter(i -> i.attachmentId().equals(proof)).findFirst().orElseThrow();
        assertTrue(row.flags().stream().anyMatch(f -> f.contains("but the file is a document")), row.flags().toString());
    }

    @Test
    void hidingACategoryKeepsTheLabelOnProofsThatUseIt() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        Milestone m = milestone(agency, 30);
        Long cat = category(ph.trackph.milestone.model.ProofCategory.Kind.ANY);
        String name = proofCategoryRepository.findById(cat).orElseThrow().getName();
        MockMultipartFile file = new MockMultipartFile("file", "proof.pdf", "application/pdf", new byte[]{3});
        Long proof = attachmentService.upload(m.getId(), file, Milestone.Claim.IN_PROGRESS, cat, agency.getId(), false).id();

        proofCategoryService.update(cat, null, null, true);
        entityManager.flush();
        entityManager.clear();

        var view = reviewService.findByMilestone(m.getId(), null).stream().filter(a -> a.id().equals(proof)).findFirst().orElseThrow();
        assertEquals(name, view.category());
        assertTrue(proofCategoryService.findVisible().stream().noneMatch(c -> c.id().equals(cat)));
    }

    @Test
    void renamingACategoryIsAuditedWithBeforeAndAfter() {
        Long cat = category(ph.trackph.milestone.model.ProofCategory.Kind.ANY);
        String oldName = proofCategoryRepository.findById(cat).orElseThrow().getName();

        proofCategoryService.update(cat, "Renamed label", null, null);

        Object details = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest().getAttribute("auditDetails");
        assertTrue(String.valueOf(details).contains(oldName), String.valueOf(details));
        assertTrue(String.valueOf(details).contains("Renamed label"), String.valueOf(details));
    }

    @Test
    void uncategorizedIsReservedAndProofsWithoutACategoryShowIt() {
        assertThrows(IllegalArgumentException.class, () -> proofCategoryService.create("uncategorized", null));
        User agency = user(User.Role.AGENCY, "Agency A");
        Milestone m = milestone(agency, 30);
        Attachment old = new Attachment();
        old.setMilestone(m);
        old.setUploadedBy(agency);
        old.setOriginalFilename("old.pdf");
        old.setStoredFilename(UUID.randomUUID() + ".pdf");
        old.setContentType("application/pdf");
        old.setFileSize(1);
        attachmentRepository.save(old);

        assertEquals("Uncategorized", ph.trackph.milestone.dto.response.AttachmentResponse.from(old).category());
    }

    @Test
    void restoringAProjectRechecksVotesAgainstTheCurrentThreshold() throws Exception {
        User agency = user(User.Role.AGENCY, "Agency A");
        User reviewer = user(User.Role.REVIEWER, null);
        Milestone m = milestone(agency, 30);
        Long proof = upload(m, agency, Milestone.Claim.IN_PROGRESS, new byte[]{9});
        reviewService.setMinVotes(1);
        reviewService.vote(m.getId(), proof, reviewer.getId(), true, null);
        assertEquals(Attachment.ReviewState.VERIFIED, attachmentRepository.findById(proof).orElseThrow().getReviewState());

        Long projectId = m.getProject().getId();
        entityManager.flush();
        entityManager.clear(); // each step is its own request in real use; a stale milestone would archive no proofs
        projectService.delete(projectId, agency.getId(), false);
        entityManager.flush();
        entityManager.clear();
        reviewService.setMinVotes(2); // skips the archived proof
        entityManager.flush();
        entityManager.clear();
        projectService.restore(projectId);
        entityManager.flush();
        entityManager.clear();

        assertEquals(Attachment.ReviewState.UNREVIEWED, attachmentRepository.findById(proof).orElseThrow().getReviewState());
    }
}
