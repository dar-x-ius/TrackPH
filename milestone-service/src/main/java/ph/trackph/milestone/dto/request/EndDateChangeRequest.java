package ph.trackph.milestone.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/** {@code amountSpent} only matters for an early finish, where it's required; EndDateRequestService drops it otherwise. */
public record EndDateChangeRequest(
        @NotNull(message = "New end date is required") LocalDate newEndDate,
        @NotBlank(message = "Give a reason for the change") @Size(max = 500, message = "Keep the reason under 500 characters") String reason,
        @PositiveOrZero(message = "Amount spent can't be negative") BigDecimal amountSpent) {
}
