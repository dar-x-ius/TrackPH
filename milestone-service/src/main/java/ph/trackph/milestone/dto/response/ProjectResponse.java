package ph.trackph.milestone.dto.response;

import ph.trackph.milestone.model.Project;
import ph.trackph.milestone.service.StatusDeriver;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record ProjectResponse(Long id, String name, String description, Long agencyId, String agencyName, String status, LocalDate startDate, LocalDate endDate, String location, Double latitude, Double longitude, String geocodeStatus, BigDecimal budget, int milestoneCount, LocalDateTime createdAt, boolean needsReview, String cancelReason, LocalDate originalEndDate, boolean endDateExtended,
                              BigDecimal amountSpent, boolean pendingEndDateRequest) {

    public static ProjectResponse from(Project p) {
        return from(p, false);
    }

    /** {@code pendingEndDateRequest} comes from the request table, which a static factory can't reach; ProjectService.findById passes it. */
    public static ProjectResponse from(Project p, boolean pendingEndDateRequest) {
        return new ProjectResponse(p.getId(), p.getName(), p.getDescription(), p.getAgency().getId(), responsibleEntity(p), p.getStatus().name(), p.getStartDate(), p.getEndDate(), p.getLocation(), p.getLatitude(), p.getLongitude(), p.getGeocodeStatus().name(), p.getBudget(), p.getMilestones().size(), p.getCreatedAt(), needsReview(p), p.getCancelReason(), p.getOriginalEndDate(), extended(p),
                p.getAmountSpent(), pendingEndDateRequest);
    }

    /** The original end date is kept so a later, pushed-out date shows as extended. */
    private static boolean extended(Project p) {
        return p.getOriginalEndDate() != null && p.getEndDate() != null && p.getEndDate().isAfter(p.getOriginalEndDate());
    }

    /** Older agency accounts were created without an agency name, so fall back to the person, then the login, rather than show nothing. */
    private static String responsibleEntity(Project p) {
        var agency = p.getAgency();
        if (agency.getAgencyName() != null && !agency.getAgencyName().isBlank()) return agency.getAgencyName();
        if (agency.getFullName() != null && !agency.getFullName().isBlank()) return agency.getFullName();
        return agency.getUsername();
    }

    private static boolean needsReview(Project p) {
        return StatusDeriver.projectNeedsReview(p.getStatus(), p.getMilestones().stream().anyMatch(MilestoneResponse::needsReview));
    }
}
