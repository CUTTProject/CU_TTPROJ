package com.university.timetable_scheduler.dto.response.course;

import java.util.UUID;

import com.university.timetable_scheduler.status.CourseEnum;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CourseResponse {
    private UUID id;
    private String courseCode;
    private String courseName;
    private String courseDescription;
    private Integer courseUnit;
    private UUID courseDepartmentId;
    private String courseDepartmentName;
    private CourseEnum.CourseLevel courseLevel;
    private CourseEnum.CourseStatus courseStatus;

    /**
     * True when the record is no longer live in the base: deleted, or replaced by a newer version
     * ({@code supersededById}). Only academic-period selections list such records.
     */
    private Boolean isDeleted;
    /** The newer version that replaced this record, if one did. */
    private UUID supersededById;
}
