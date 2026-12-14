package com.university.timetable_scheduler.dto.response.department;

import java.util.UUID;

import com.university.timetable_scheduler.status.DepartmentEnum;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DepartmentResponse {
    private UUID id;
    private String departmentName;
    private String departmentCode;
    private UUID departmentHeadId;
    private DepartmentEnum.DepartmentStatus departmentStatus;

    /**
     * True when the record is no longer live in the base: deleted, or replaced by a newer version
     * ({@code supersededById}). Only academic-period selections list such records.
     */
    private Boolean isDeleted;
    /** The newer version that replaced this record, if one did. */
    private UUID supersededById;
}
