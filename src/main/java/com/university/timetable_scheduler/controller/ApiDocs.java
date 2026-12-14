package com.university.timetable_scheduler.controller;

/** Swagger text shared by several endpoints. */
final class ApiDocs {

    private ApiDocs() {}

    static final String PERIOD_UPLOAD = " Optional academicPeriodId: also selects every uploaded record for that "
            + "academic period (records missing from the base are added to it; changed ones are updated, or "
            + "versioned if a timetable generation already used them). With replace=true the period then "
            + "selects only the uploaded records, apart from those its sections or enrollments still need; "
            + "replace is ignored if any row is rejected.";
}
