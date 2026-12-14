package com.university.timetable_scheduler.dto.response.programcourse;

import com.university.timetable_scheduler.status.CourseEnum;
import com.university.timetable_scheduler.status.ProgramCourseEnum;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Carries the programme and course codes and names so the curriculum table needs no lookups. */
@Getter
@Setter
public class ProgramCourseResponse {
    private UUID id;
    private UUID programId;
    private String programCode;
    private String programName;
    private UUID courseId;
    private String courseCode;
    private String courseName;
    private CourseEnum.CourseLevel level;
    private ProgramCourseEnum.Semester semester;
    private Boolean isCore;

    /**
     * True when the record is no longer live in the base: deleted, or replaced by a newer version
     * ({@code supersededById}). Only academic-period selections list such records.
     */
    private Boolean isDeleted;
    /** The newer version that replaced this record, if one did. */
    private UUID supersededById;
}
