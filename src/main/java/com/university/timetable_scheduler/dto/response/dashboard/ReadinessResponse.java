package com.university.timetable_scheduler.dto.response.dashboard;

import com.university.timetable_scheduler.dto.response.BaseResponse;
import com.university.timetable_scheduler.dto.response.academicperiod.AcademicPeriodResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/** Everything the "ready to generate" checklist needs, in one call. */
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
public class ReadinessResponse extends BaseResponse {
    private Data data;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(name = "ReadinessResponseData")
    public static class Data {
        /** The period checked: the one asked for, or the current one. Null when the school has none. */
        private AcademicPeriodResponse academicPeriod;
        /** True when every item is ready, i.e. the timetable can be generated. */
        private boolean ready;
        private List<Item> items;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(name = "ReadinessItem")
    public static class Item {
        /** ACADEMIC_PERIOD, DEPARTMENTS, COURSES, LECTURERS, ROOMS, STUDENTS, ENROLLMENTS or SECTIONS. */
        private String key;
        private String title;
        /** Live records. Sections and enrollments are counted in the academic period only. */
        private long count;
        /** True when count is above zero. */
        private boolean ready;
    }
}
