package com.university.timetable_scheduler.controller;

import com.university.timetable_scheduler.dto.response.dashboard.DashboardStatsResponse;
import com.university.timetable_scheduler.dto.response.dashboard.ReadinessResponse;
import com.university.timetable_scheduler.service.impl.DashboardServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import lombok.AllArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/dashboard")
@AllArgsConstructor
public class DashboardController {
    private final DashboardServiceImpl dashboardService;

    @Operation(summary = "Headline figures for the dashboard: the current academic period "
            + "and live counts of courses, lecturers, rooms and students for the caller's school.")
    @GetMapping("/stats")
    public DashboardStatsResponse readStats() {
        return dashboardService.readStats();
    }

    @Operation(summary = "The readiness checklist for generating a timetable, in one call: the academic period "
            + "and live counts of departments, courses, lecturers, rooms and students, plus the sections and "
            + "enrollments of that period, each with a ready flag. academicPeriodId is optional and defaults "
            + "to the current period; data.ready is true when every item is ready.")
    @GetMapping("/readiness")
    public ReadinessResponse readReadiness(@RequestParam(required = false) UUID academicPeriodId) {
        return dashboardService.readReadiness(academicPeriodId);
    }
}
