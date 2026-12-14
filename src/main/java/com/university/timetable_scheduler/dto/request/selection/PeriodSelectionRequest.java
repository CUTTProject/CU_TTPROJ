package com.university.timetable_scheduler.dto.request.selection;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.UUID;

/** Base records to add to, or remove from, an academic period. */
@AllArgsConstructor
@NoArgsConstructor
@Getter
@Setter
public class PeriodSelectionRequest {
    @NotNull(message = "academicPeriodId is required")
    private UUID academicPeriodId;

    @NotEmpty(message = "ids must list at least one record")
    private List<@NotNull UUID> ids;
}
