package ph.trackph.milestone.dto.response;

import ph.trackph.milestone.model.Alert;
import java.time.LocalDateTime;

public record AlertResponse(Long id, Long projectId, Long milestoneId, String type, String message, String severity, boolean read, LocalDateTime triggeredAt, boolean projectArchived) {

    public static AlertResponse from(Alert a) {
        return from(a, false);
    }

    /** The project id comes off the lazy proxy, so it's there even when the project itself is archived. */
    public static AlertResponse from(Alert a, boolean projectArchived) {
        return new AlertResponse(a.getId(), a.getProject().getId(), a.getMilestone() != null ? a.getMilestone().getId() : null, a.getType().name(), a.getMessage(), a.getSeverity().name(), a.isRead(), a.getTriggeredAt(), projectArchived);
    }
}
