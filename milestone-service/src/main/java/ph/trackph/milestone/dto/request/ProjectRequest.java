package ph.trackph.milestone.dto.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.LocalDate;

public record ProjectRequest(
        @NotBlank(message = "Project name is required") String name,
        @NotBlank(message = "Description is required") String description,
        @NotNull(message = "Start date is required") LocalDate startDate,
        @NotNull(message = "End date is required") LocalDate endDate,
        @NotBlank(message = "Location is required") String location,
        Double latitude,
        Double longitude,
        @NotNull(message = "Budget is required") @Positive(message = "Budget must be more than zero") BigDecimal budget) {

    @AssertTrue(message = "End date must be on or after the start date")
    public boolean isDateRangeValid() {
        return startDate == null || endDate == null || !endDate.isBefore(startDate);
    }
}
