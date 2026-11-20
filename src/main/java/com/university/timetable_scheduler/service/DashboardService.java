package com.university.timetable_scheduler.service;

import com.university.timetable_scheduler.dto.response.dashboard.DashboardStatsResponse;
import com.university.timetable_scheduler.dto.response.dashboard.ReadinessResponse;

import java.util.UUID;

public interface DashboardService {

    DashboardStatsResponse readStats();

    ReadinessResponse readReadiness(UUID academicPeriodId);

}
