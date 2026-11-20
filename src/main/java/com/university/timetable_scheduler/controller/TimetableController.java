package com.university.timetable_scheduler.controller;

import com.university.timetable_scheduler.dto.request.timetable.DownloadConflictGraphRequest;
import com.university.timetable_scheduler.dto.request.timetable.DownloadTimetableRequest;
import com.university.timetable_scheduler.dto.request.timetable.GenerateTimetableRequest;
import com.university.timetable_scheduler.dto.request.timetable.ReadTimetableConflictRequest;
import com.university.timetable_scheduler.dto.response.timetable.ReadTimetableConflictResponse;
import com.university.timetable_scheduler.dto.response.timetable.GenerateTimetableAcceptedResponse;
import com.university.timetable_scheduler.dto.response.timetable.TimetableJobStatusResponse;
import com.university.timetable_scheduler.generation.GenerationJob;
import com.university.timetable_scheduler.generation.TimetableGenerationRunner;
import com.university.timetable_scheduler.service.impl.GenerationJobServiceImpl;
import com.university.timetable_scheduler.service.impl.TimetableConflictServiceImpl;
import com.university.timetable_scheduler.service.impl.TimetableServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@RestController
@RequestMapping("/api/time-table")
@AllArgsConstructor
public class TimetableController {

    private final TimetableServiceImpl timetableService;
    private final TimetableGenerationRunner generationRunner;
    private final TimetableConflictServiceImpl conflictService;
    private final GenerationJobServiceImpl jobService;

    @Operation(summary = "Queue a timetable generation. Returns a job id immediately (202). A rough, "
            + "unoptimised timetable is saved within seconds and can be downloaded from downloadUrl; it "
            + "improves until the job finishes, and the final one is also delivered to the school's webhook. "
            + "Only one job can be queued or running per academic period (409 otherwise).")
    @PostMapping("generate")
    public ResponseEntity<GenerateTimetableAcceptedResponse> generateTimetable(
            @Valid @ModelAttribute GenerateTimetableRequest generateTimetableRequest) {

        GenerationJob job = generationRunner.submit(generateTimetableRequest.getAcademicPeriodId());

        GenerateTimetableAcceptedResponse.Data data = new GenerateTimetableAcceptedResponse.Data();
        data.setJobId(job.getJobId());
        data.setStatus(job.getStatus().name());
        data.setAcademicPeriodId(job.getAcademicPeriodId());
        data.setWebhookConfigured(job.isWebhookConfigured());
        data.setStatusUrl(GenerationJobServiceImpl.jobUrl(job.getJobId()));
        data.setProgressUrl(GenerationJobServiceImpl.progressUrl(job.getJobId()));
        data.setCancelUrl(GenerationJobServiceImpl.cancelUrl(job.getJobId()));
        data.setDownloadUrl(GenerationJobServiceImpl.downloadUrl(job.getAcademicPeriodId()));

        GenerateTimetableAcceptedResponse response = new GenerateTimetableAcceptedResponse();
        response.setData(data);
        response.setResponseCode(HttpStatus.ACCEPTED.toString());
        response.setResponseMessage("Generation queued. A rough timetable will be downloadable from downloadUrl "
                + "within seconds of the job starting (progressUrl shows timetableAvailable), improving until "
                + "it finishes" + (job.isWebhookConfigured()
                        ? "; the final timetable will also be delivered to your webhook."
                        : ". No webhook is configured, so poll progressUrl for the end."));
        return ResponseEntity.accepted().body(response);
    }

    @Operation(summary = "Deprecated: use GET /api/jobs/{jobId}. Kept so existing clients keep working.",
            deprecated = true)
    @Deprecated
    @GetMapping("generate/{jobId}")
    public TimetableJobStatusResponse getGenerationStatus(@PathVariable UUID jobId) {
        return jobService.read(jobId);
    }

    @Operation(summary = "The conflicts left in the latest generated timetable for an academic period: "
            + "room, lecturer and student clashes, and events that could not be given a time.")
    @GetMapping("conflict")
    public ReadTimetableConflictResponse readConflicts(
            @Valid @ModelAttribute ReadTimetableConflictRequest readTimetableConflictRequest) {
        return conflictService.readLatestConflicts(readTimetableConflictRequest);
    }

    @Operation(summary = "Download the persisted timetable as a PDF. ")
    @GetMapping("download/pdf")
    public ResponseEntity<byte[]> downloadTimetablePdf(@Valid @ModelAttribute DownloadTimetableRequest downloadTimetableRequest) {
        byte[] pdf = timetableService.downloadTimetablePdf(downloadTimetableRequest);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"timetable.pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdf);
    }

    @Operation(summary = "Download the section conflict graph as a Graphviz DOT file. "
            + "Open at https://dreampuf.github.io/GraphvizOnline/")
    @GetMapping("conflict-graph/download")
    public ResponseEntity<byte[]> downloadConflictGraph(@Valid @ModelAttribute DownloadConflictGraphRequest downloadConflictGraphRequest) {
        String dot = timetableService.getConflictGraphDot(downloadConflictGraphRequest);
        byte[] bytes = dot.getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"conflict-graph.dot\"")
                .contentType(MediaType.TEXT_PLAIN)
                .body(bytes);
    }
}
