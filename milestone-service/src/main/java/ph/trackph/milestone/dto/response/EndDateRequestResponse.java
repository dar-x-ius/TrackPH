package ph.trackph.milestone.dto.response;

import ph.trackph.milestone.model.EndDateRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record EndDateRequestResponse(Long id, Long projectId, String projectName, String requestedByUsername, LocalDate oldEndDate,
                                     LocalDate newEndDate, String reason, BigDecimal amountSpent, String status, String decidedByUsername,
                                     LocalDateTime decidedAt, String decisionNote, LocalDateTime createdAt, boolean earlyFinish) {

    public static EndDateRequestResponse from(EndDateRequest r) {
        return new EndDateRequestResponse(r.getId(), r.getProject().getId(), r.getProject().getName(), r.getRequestedBy().getUsername(),
                r.getOldEndDate(), r.getNewEndDate(), r.getReason(), r.getAmountSpent(), r.getStatus().name(),
                r.getDecidedBy() == null ? null : r.getDecidedBy().getUsername(), r.getDecidedAt(), r.getDecisionNote(), r.getCreatedAt(),
                r.isEarlyFinish());
    }
}
