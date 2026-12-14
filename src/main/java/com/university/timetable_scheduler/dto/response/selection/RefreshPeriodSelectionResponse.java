package com.university.timetable_scheduler.dto.response.selection;

import com.university.timetable_scheduler.dto.response.BaseResponse;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Map;
import java.util.UUID;

/** How many selected records an academic period moved to their newest version, per type. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class RefreshPeriodSelectionResponse extends BaseResponse {
    private Data data;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(name = "RefreshPeriodSelectionResponseData")
    public static class Data {
        private UUID academicPeriodId;
        private Map<SelectionType, Integer> movedToNewestVersion;
    }
}
