package ph.trackph.milestone.dto.request;

import jakarta.validation.constraints.Size;

/** The admin's note on an end-date decision. Shown publicly; required when rejecting (checked in the service). */
public record DecisionRequest(@Size(max = 500, message = "Keep the note under 500 characters") String note) {
}
