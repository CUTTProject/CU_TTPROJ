package com.university.timetable_scheduler.dto.response.selection;

import com.university.timetable_scheduler.dto.response.BaseResponse;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.UUID;

/** What adding records to, or removing them from, an academic period did. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class PeriodSelectionChangeResponse extends BaseResponse {
    private Data data;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(name = "PeriodSelectionChangeResponseData")
    public static class Data {
        private UUID academicPeriodId;
        private SelectionType selectionType;
        /** Records newly selected. */
        private int added;
        /** Records that were selected already. */
        private int alreadySelected;
        /** Records that took the place of an older version of themselves, or of a deleted record with the same key. */
        private int replacedOlderVersions;
        /** Records no longer selected. */
        private int removed;
        /** Records that were not selected in the first place. */
        private int notSelected;
        /** Records that were neither added nor removed, and why. */
        private List<SkippedRecord> skipped;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(name = "PeriodSelectionSkippedRecord")
    public static class SkippedRecord {
        private UUID id;
        private String reason;
    }
}
