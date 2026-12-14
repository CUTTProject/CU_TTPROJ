package com.university.timetable_scheduler.service.impl;

import com.university.timetable_scheduler.bulk.BulkRow;
import com.university.timetable_scheduler.bulk.BulkUploadOptions;
import com.university.timetable_scheduler.bulk.BulkUploadReport;
import com.university.timetable_scheduler.bulk.BulkUploadSupport;
import com.university.timetable_scheduler.bulk.BulkValues;
import com.university.timetable_scheduler.dto.request.lecturer.*;
import com.university.timetable_scheduler.dto.response.bulk.BulkUploadResponse;
import com.university.timetable_scheduler.dto.response.lecturer.*;
import com.university.timetable_scheduler.entity.AcademicPeriod;
import com.university.timetable_scheduler.entity.Department;
import com.university.timetable_scheduler.entity.Lecturer;
import com.university.timetable_scheduler.entity.School;
import com.university.timetable_scheduler.mapper.LecturerMapper;
import com.university.timetable_scheduler.repository.DepartmentRepository;
import com.university.timetable_scheduler.repository.LecturerRepository;
import com.university.timetable_scheduler.repository.SchoolRepository;
import com.university.timetable_scheduler.selection.PeriodUploadSupport;
import com.university.timetable_scheduler.selection.VersioningService;
import com.university.timetable_scheduler.service.LecturerService;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import com.university.timetable_scheduler.status.ActivityEnum;
import com.university.timetable_scheduler.status.BulkUploadEnum;
import com.university.timetable_scheduler.tenant.TenantContext;
import jakarta.transaction.Transactional;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@AllArgsConstructor
public class LecturerServiceImpl implements LecturerService {
    private final LecturerRepository lecturerRepository;
    private final DepartmentRepository departmentRepository;
    private final LecturerMapper lecturerMapper;
    private final SchoolRepository schoolRepository;
    private final ActivityServiceImpl activityService;
    private final BulkUploadSupport bulkUploadSupport;
    private final PeriodUploadSupport periodUploads;

    private School currentSchool() {
        return schoolRepository.findLiveById(TenantContext.getSchoolId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid school context"));
    }

    @Override
    public CreateLecturerResponse createLecturer(CreateLecturerRequest request) {
        Department department = departmentRepository.findByIdAndSchoolId(request.getLecturerDepartmentId(), TenantContext.getSchoolId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found"));
        Lecturer entity = new Lecturer();
        entity.setSchool(currentSchool());
        entity.setLecturerStaffNumber(request.getLecturerStaffNumber());
        entity.setLecturerFirstName(BulkValues.text(request.getLecturerFirstName()));
        entity.setLecturerLastName(BulkValues.text(request.getLecturerLastName()));
        entity.setLecturerEmail(BulkValues.text(request.getLecturerEmail()));
        entity.setLecturerDepartment(department);
        Lecturer saved = lecturerRepository.save(entity);
        activityService.record(ActivityEnum.ActivityType.LECTURER_CREATED, "New lecturer added",
                saved.displayName() + " was added");
        CreateLecturerResponse response = new CreateLecturerResponse();
        CreateLecturerResponse.Data responseData = new CreateLecturerResponse.Data();
        responseData.setLecturer(lecturerMapper.toResponse(saved));
        response.setData(responseData);
        return response;
    }

    @Override
    public ReadLecturerResponse readLecturer(ReadLecturerRequest request) {
        List<Lecturer> list = lecturerRepository.findLecturerByFilter(
                TenantContext.getSchoolId(),
                request.getId(), request.getLecturerStaffNumber(), request.getLecturerFirstName(),
                request.getLecturerLastName(), request.getLecturerEmail(),
                request.getLecturerDepartmentId(), request.getLecturerStatus());
        ReadLecturerResponse response = new ReadLecturerResponse();
        ReadLecturerResponse.Data responseData = new ReadLecturerResponse.Data();
        responseData.setLecturers(lecturerMapper.toResponseList(list));
        response.setData(responseData);
        return response;
    }

    @Override
    @Transactional
    public UpdateLecturerResponse updateLecturer(UpdateLecturerRequest request) {
        Lecturer entity = lecturerRepository.findByIdAndSchoolId(request.getId(), TenantContext.getSchoolId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Lecturer not found"));
        VersioningService.Tracker versions = periodUploads.tracker(null);
        versions.track(entity);
        if (request.getLecturerStaffNumber() != null) entity.setLecturerStaffNumber(request.getLecturerStaffNumber());
        if (request.getLecturerFirstName() != null) entity.setLecturerFirstName(request.getLecturerFirstName());
        if (request.getLecturerLastName() != null) entity.setLecturerLastName(request.getLecturerLastName());
        if (request.getLecturerEmail() != null) entity.setLecturerEmail(request.getLecturerEmail());
        if (request.getLecturerDepartmentId() != null) {
            Department department = departmentRepository.findByIdAndSchoolId(request.getLecturerDepartmentId(), TenantContext.getSchoolId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Department not found"));
            entity.setLecturerDepartment(department);
        }
        entity = versions.save(entity);

        UpdateLecturerResponse response = new UpdateLecturerResponse();
        UpdateLecturerResponse.Data responseData = new UpdateLecturerResponse.Data();
        responseData.setLecturer(lecturerMapper.toResponse(entity));
        response.setData(responseData);
        return response;
    }

    @Override
    @Transactional
    public DeleteLecturerResponse deleteLecturer(DeleteLecturerRequest request) {
        Lecturer entity = lecturerRepository.findByIdAndSchoolId(request.getId(), TenantContext.getSchoolId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Lecturer not found"));
        entity.setIsDeleted(true);
        return new DeleteLecturerResponse();
    }

    @Override
    @Transactional
    public BulkUploadResponse bulkUploadLecturers(MultipartFile file, UUID academicPeriodId, boolean replace, boolean dryRun) {
        AcademicPeriod period = periodUploads.openPeriod(academicPeriodId);
        return bulkUploadSupport.importCsv(file, BulkUploadLecturerArrayRequest.Row.class,
                new BulkUploadOptions(BulkUploadEnum.BulkDataset.LECTURERS, academicPeriodId, dryRun),
                (rows, report) -> processLecturerRows(rows, report, period, replace));
    }

    @Override
    @Transactional
    public BulkUploadResponse bulkUploadLecturersArray(BulkUploadLecturerArrayRequest request, UUID academicPeriodId, boolean replace, boolean dryRun) {
        AcademicPeriod period = periodUploads.openPeriod(academicPeriodId);
        return bulkUploadSupport.importRows(request.getRows(),
                new BulkUploadOptions(BulkUploadEnum.BulkDataset.LECTURERS, academicPeriodId, dryRun),
                (rows, report) -> processLecturerRows(rows, report, period, replace));
    }

    /** Upserts on {@code lecturerStaffNumber}. */
    private void processLecturerRows(List<BulkRow<BulkUploadLecturerArrayRequest.Row>> rows,
                                     BulkUploadReport report,
            AcademicPeriod period, boolean replace) {
        VersioningService.Tracker versions = periodUploads.tracker(period);
        School school = currentSchool();
        Map<String, Lecturer> byStaffNumber =
                BulkValues.index(lecturerRepository.findAllBySchool_Id(school.getId()), Lecturer::getLecturerStaffNumber);
        Map<String, Department> departmentsByCode =
                BulkValues.index(departmentRepository.findAllBySchool_Id(school.getId()), Department::getDepartmentCode);

        Map<String, Integer> firstRowByStaffNumber = new HashMap<>();
        List<Lecturer> toSave = new ArrayList<>();

        for (BulkRow<BulkUploadLecturerArrayRequest.Row> bulkRow : rows) {
            BulkUploadLecturerArrayRequest.Row row = bulkRow.data();
            String staffNumber = BulkValues.key(row.getLecturerStaffNumber());

            Integer earlierRow = firstRowByStaffNumber.putIfAbsent(staffNumber, bulkRow.rowNumber());
            if (earlierRow != null) {
                report.reject(bulkRow, "lecturerStaffNumber", row.getLecturerStaffNumber(),
                        "Already given on row " + earlierRow + "; each lecturer may appear once");
                continue;
            }
            Department department = departmentsByCode.get(BulkValues.key(row.getDepartmentCode()));
            if (department == null) {
                report.reject(bulkRow, "departmentCode", row.getDepartmentCode(), "No department has this code");
                continue;
            }

            Lecturer lecturer = byStaffNumber.get(staffNumber);
            boolean isNew = lecturer == null;
            if (!isNew) versions.track(lecturer);
            if (isNew) {
                lecturer = new Lecturer();
                lecturer.setSchool(school);
                lecturer.setLecturerStaffNumber(row.getLecturerStaffNumber().trim());
            }
            // A blank cell clears, so a school can strip details it uploaded earlier; a missing column keeps them.
            BulkValues.applyClearable(row.getLecturerFirstName(), lecturer::setLecturerFirstName);
            BulkValues.applyClearable(row.getLecturerLastName(), lecturer::setLecturerLastName);
            BulkValues.applyClearable(row.getLecturerEmail(), lecturer::setLecturerEmail);
            lecturer.setLecturerDepartment(department);

            toSave.add(lecturer);
            if (isNew) report.created(); else report.updated();
        }

        List<Lecturer> saved = versions.saveAll(toSave);
        periodUploads.select(period, SelectionType.LECTURER, saved, replace, report);
    }
}
