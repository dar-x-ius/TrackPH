package ph.trackph.milestone.service;

import ph.trackph.milestone.model.Attachment;
import ph.trackph.milestone.model.Milestone;
import ph.trackph.milestone.model.Project;

import java.time.LocalDate;
import java.util.List;

/**
 * Every rule that turns facts (proofs, claims, due dates, milestones) into a status lives here, and
 * nowhere else. Pure and static on purpose: no database, no clock, so each rule is easy to test.
 * {@link StatusService} loads the facts and is the only code that writes the result.
 */
public final class StatusDeriver {
    /** What the project rules need to know about one milestone. */
    public record MilestoneFacts(Milestone.Status status, LocalDate dueDate, LocalDate completedDate) {}

    private StatusDeriver() {}

    public static boolean isDone(Milestone.Status status) {
        return status == Milestone.Status.COMPLETED || status == Milestone.Status.COMPLETED_LATE;
    }

    /** A claim only counts while a live proof backs it; without one the milestone is just waiting or late. */
    public static Milestone.Status deriveMilestone(LocalDate dueDate, LocalDate today, boolean hasProof,
                                                   Milestone.Claim claim, LocalDate completedDate) {
        boolean pastDue = dueDate.isBefore(today);
        if (!hasProof || claim == null) return pastDue ? Milestone.Status.OVERDUE : Milestone.Status.PENDING;
        if (claim == Milestone.Claim.COMPLETED) {
            return completedDate != null && completedDate.isAfter(dueDate)
                    ? Milestone.Status.COMPLETED_LATE : Milestone.Status.COMPLETED;
        }
        return pastDue ? Milestone.Status.OVERDUE : Milestone.Status.IN_PROGRESS;
    }

    /**
     * The one rule that turns votes into a review outcome. With {@code minVotes} at 1 a single reviewer decides;
     * at 3 or more it takes a consensus. A tie leaves the proof unreviewed so one more vote can settle it.
     */
    public static Attachment.ReviewState reviewState(long upVotes, long downVotes, int minVotes) {
        if (upVotes + downVotes < minVotes || upVotes == downVotes) return Attachment.ReviewState.UNREVIEWED;
        return upVotes > downVotes ? Attachment.ReviewState.VERIFIED : Attachment.ReviewState.REJECTED;
    }

    public static boolean milestoneNeedsReview(Milestone.Status status, int unreviewedProofs) {
        return (status == Milestone.Status.IN_PROGRESS || isDone(status)) && unreviewedProofs > 0;
    }

    /**
     * {@code current} only matters for CANCELLED, the one status a person sets by hand. A null {@code endDate} skips the end-date rules.
     * Against the end date, an unfinished milestone counts by its due date (the plan) and a finished one by its completion date (what
     * happened): a milestone due after the end date but finished before it was on time. COMPLETED_EARLY needs an approved end date
     * that was pulled in before {@code originalEndDate}.
     */
    public static Project.Status deriveProject(Project.Status current, LocalDate endDate, LocalDate originalEndDate, LocalDate today,
                                               List<MilestoneFacts> milestones) {
        if (current == Project.Status.CANCELLED) return Project.Status.CANCELLED;
        // The empty check must come first: allMatch on an empty list is true, which would mark a project with no milestones COMPLETED.
        if (milestones.isEmpty()) return Project.Status.PLANNED;

        LocalDate lastDue = milestones.stream().map(MilestoneFacts::dueDate).max(LocalDate::compareTo).orElseThrow();
        LocalDate latestCompleted = milestones.stream().map(MilestoneFacts::completedDate)
                .filter(java.util.Objects::nonNull).max(LocalDate::compareTo).orElse(null);
        boolean planPastEnd = endDate != null && milestones.stream().anyMatch(m -> !isDone(m.status()) && m.dueDate().isAfter(endDate));

        // While the project is running, the plan must reach the end date, or a project with one early milestone
        // finished would count as finished. Once the end date has passed no milestone can still be added in time,
        // so finishing every milestone you have is finishing the project.
        boolean allDone = milestones.stream().allMatch(m -> isDone(m.status()));
        // An end date pulled in before the original only gets approved once every milestone is done, so it ends the plan too.
        boolean pulledIn = endDate != null && originalEndDate != null && endDate.isBefore(originalEndDate);
        boolean planReachesEnd = endDate == null || !lastDue.isBefore(endDate) || today.isAfter(endDate) || pulledIn;
        if (allDone && planReachesEnd) {
            if (endDate != null && latestCompleted != null && latestCompleted.isAfter(endDate)) return Project.Status.COMPLETED_LATE;
            boolean early = endDate != null && originalEndDate != null && endDate.isBefore(originalEndDate);
            return early ? Project.Status.COMPLETED_EARLY : Project.Status.COMPLETED;
        }
        boolean anyOverdue = milestones.stream().anyMatch(m -> m.status() == Milestone.Status.OVERDUE);
        if (anyOverdue || planPastEnd || (endDate != null && today.isAfter(endDate))) return Project.Status.DELAYED;
        if (milestones.stream().anyMatch(m -> m.status() == Milestone.Status.IN_PROGRESS || isDone(m.status()))) {
            return Project.Status.IN_PROGRESS;
        }
        return Project.Status.PLANNED;
    }

    public static boolean projectNeedsReview(Project.Status status, boolean anyMilestoneNeedsReview) {
        return (status == Project.Status.COMPLETED || status == Project.Status.COMPLETED_EARLY || status == Project.Status.COMPLETED_LATE
                || status == Project.Status.IN_PROGRESS)
                && anyMilestoneNeedsReview;
    }
}
