package com.university.timetable_scheduler.status;

public class AcademicPeriodSelectionEnum {

    /** The base records an academic period selects from. Each is a versioned school-level record. */
    public enum SelectionType {
        DEPARTMENT,
        LECTURER,
        ROOM,
        COURSE,
        PROGRAM,
        PROGRAM_COURSE,
        STUDENT,
        TIMESLOT
    }
}
