package com.university.timetable_scheduler.service;

import com.university.timetable_scheduler.dto.request.program.*;
import com.university.timetable_scheduler.dto.response.bulk.BulkUploadResponse;
import com.university.timetable_scheduler.dto.response.program.*;
import java.util.UUID;
import org.springframework.web.multipart.MultipartFile;

public interface ProgramService {
    CreateProgramResponse createProgram(CreateProgramRequest request);
    ReadProgramResponse readProgram(ReadProgramRequest request);
    UpdateProgramResponse updateProgram(UpdateProgramRequest request);
    DeleteProgramResponse deleteProgram(DeleteProgramRequest request);
    ProgramStatsResponse readStats();
    BulkUploadResponse bulkUploadPrograms(MultipartFile file, UUID academicPeriodId, boolean replace, boolean dryRun);
    BulkUploadResponse bulkUploadProgramsArray(BulkUploadProgramArrayRequest request, UUID academicPeriodId, boolean replace, boolean dryRun);
}
