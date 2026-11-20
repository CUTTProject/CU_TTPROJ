package com.university.timetable_scheduler.service.impl;

import com.university.timetable_scheduler.dto.response.dashboard.DashboardStatsResponse;
import com.university.timetable_scheduler.dto.response.dashboard.ReadinessResponse;
import com.university.timetable_scheduler.entity.AcademicPeriod;
import com.university.timetable_scheduler.mapper.AcademicPeriodMapper;
import com.university.timetable_scheduler.repository.*;
import com.university.timetable_scheduler.service.DashboardService;
import com.university.timetable_scheduler.status.AcademicPeriodEnum;
import com.university.timetable_scheduler.tenant.TenantContext;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@AllArgsConstructor
public class DashboardServiceImpl implements DashboardService {
    private final AcademicPeriodRepository academicPeriodRepository;
    private final CourseRepository courseRepository;
    private final LecturerRepository lecturerRepository;
    private final RoomRepository roomRepository;
    private final StudentRepository studentRepository;
    private final DepartmentRepository departmentRepository;
    private final SectionRepository sectionRepository;
    private final EnrollmentRepository enrollmentRepository;
    private final AcademicPeriodMapper academicPeriodMapper;
    private final Clock clock;

    @Override
    public DashboardStatsResponse readStats() {
        UUID schoolId = TenantContext.getSchoolId();

        DashboardStatsResponse.Data responseData = new DashboardStatsResponse.Data();
        responseData.setCurrentAcademicPeriod(academicPeriodMapper.toResponse(currentPeriod(schoolId), LocalDateTime.now(clock)));
        responseData.setCourses(courseRepository.countLiveBySchoolId(schoolId));
        responseData.setLecturers(lecturerRepository.countLiveBySchoolId(schoolId));
        responseData.setRooms(roomRepository.countLiveBySchoolId(schoolId));
        responseData.setStudents(studentRepository.countLiveBySchoolId(schoolId));

        DashboardStatsResponse response = new DashboardStatsResponse();
        response.setData(responseData);
        return response;
    }

    @Override
    public ReadinessResponse readReadiness(UUID academicPeriodId) {
        UUID schoolId = TenantContext.getSchoolId();
        AcademicPeriod period = academicPeriodId == null
                ? currentPeriod(schoolId)
                : academicPeriodRepository.findByIdAndSchoolId(academicPeriodId, schoolId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "AcademicPeriod not found"));

        // Sections and enrollments belong to a period, so with no period there are none to count.
        long sections = period == null ? 0 : sectionRepository.countLiveByAcademicPeriod(schoolId, period.getId());
        long enrollments = period == null ? 0 : enrollmentRepository.countLiveByAcademicPeriod(schoolId, period.getId());

        List<ReadinessResponse.Item> items = List.of(
                item("ACADEMIC_PERIOD", "Academic Period", period == null ? 0 : 1),
                item("DEPARTMENTS", "Departments", departmentRepository.countLiveBySchoolId(schoolId)),
                item("COURSES", "Courses", courseRepository.countLiveBySchoolId(schoolId)),
                item("LECTURERS", "Lecturers", lecturerRepository.countLiveBySchoolId(schoolId)),
                item("ROOMS", "Rooms", roomRepository.countLiveBySchoolId(schoolId)),
                item("STUDENTS", "Students", studentRepository.countLiveBySchoolId(schoolId)),
                item("ENROLLMENTS", "Enrolments", enrollments),
                item("SECTIONS", "Sections", sections));

        ReadinessResponse response = new ReadinessResponse();
        response.setData(new ReadinessResponse.Data(
                academicPeriodMapper.toResponse(period, LocalDateTime.now(clock)),
                items.stream().allMatch(ReadinessResponse.Item::isReady),
                items));
        return response;
    }

    private static ReadinessResponse.Item item(String key, String title, long count) {
        return new ReadinessResponse.Item(key, title, count, count > 0);
    }

    /**
     * The active period whose dates contain now; failing that, the active period that started
     * most recently. Every period is created ACTIVE, so status alone cannot pick one.
     */
    private AcademicPeriod currentPeriod(UUID schoolId) {
        List<AcademicPeriod> active = academicPeriodRepository.findAcademicPeriodByFilter(
                schoolId, null, null, null, null, AcademicPeriodEnum.AcademicPeriodStatus.ACTIVE);
        LocalDateTime now = LocalDateTime.now(clock);
        Comparator<AcademicPeriod> latestStart = Comparator.comparing(
                AcademicPeriod::getAcademicPeriodStartDate, Comparator.nullsFirst(Comparator.naturalOrder()));

        return active.stream()
                .filter(p -> p.getAcademicPeriodStartDate() != null && p.getAcademicPeriodEndDate() != null
                        && !now.isBefore(p.getAcademicPeriodStartDate())
                        && !now.isAfter(p.getAcademicPeriodEndDate()))
                .max(latestStart)
                .orElseGet(() -> active.stream().max(latestStart).orElse(null));
    }
}
