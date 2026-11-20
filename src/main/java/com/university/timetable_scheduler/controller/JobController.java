package com.university.timetable_scheduler.controller;

import com.university.timetable_scheduler.dto.response.timetable.JobProgressResponse;
import com.university.timetable_scheduler.dto.response.timetable.TimetableJobStatusResponse;
import com.university.timetable_scheduler.service.impl.GenerationJobServiceImpl;
import io.swagger.v3.oas.annotations.Operation;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Timetable generation jobs: read one, follow its progress, or stop it. */
@RestController
@RequestMapping("/api/jobs")
@AllArgsConstructor
public class JobController {
    private final GenerationJobServiceImpl jobService;

    @Operation(summary = "A generation job by its id: status, stage, whether a timetable can be downloaded "
            + "yet, and the final counts once it finishes.")
    @GetMapping("/{jobId}")
    public TimetableJobStatusResponse read(@PathVariable UUID jobId) {
        return jobService.read(jobId);
    }

    @Operation(summary = "An academic period's generation job: the one queued or running, or failing that "
            + "the most recent. A period has at most one active job at a time.")
    @GetMapping
    public TimetableJobStatusResponse readByPeriod(@RequestParam UUID academicPeriodId) {
        return jobService.readByPeriod(academicPeriodId);
    }

    @Operation(summary = "Live progress of a job: stage, iteration and ants done, time used against the limit, "
            + "the best timetable so far (unassigned events and clashes), when it was last saved, and the "
            + "history of improvements for a chart.")
    @GetMapping("/{jobId}/progress")
    public JobProgressResponse progress(@PathVariable UUID jobId) {
        return jobService.progress(jobId);
    }

    @Operation(summary = "Stop a job. A queued job is cancelled at once and the timetable is untouched (200). "
            + "A running job stops within moments and keeps the best timetable it found (202; follow progress "
            + "until the status is CANCELLED). A job that already finished is left as it is (409).")
    @PostMapping("/{jobId}/cancel")
    public ResponseEntity<TimetableJobStatusResponse> cancel(@PathVariable UUID jobId) {
        GenerationJobServiceImpl.CancelResult result = jobService.cancel(jobId);
        HttpStatus status = switch (result.outcome()) {
            case CANCELLED -> HttpStatus.OK;
            case STOPPING -> HttpStatus.ACCEPTED;
            case ALREADY_FINISHED -> HttpStatus.CONFLICT;
        };
        TimetableJobStatusResponse body = result.job();
        body.setResponseCode(status.toString());
        if (status == HttpStatus.CONFLICT) body.setError(true);
        return ResponseEntity.status(status).body(body);
    }
}
