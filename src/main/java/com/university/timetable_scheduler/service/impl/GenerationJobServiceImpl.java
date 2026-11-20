package com.university.timetable_scheduler.service.impl;

import com.university.timetable_scheduler.dto.response.timetable.JobProgressResponse;
import com.university.timetable_scheduler.dto.response.timetable.TimetableJobStatusResponse;
import com.university.timetable_scheduler.dto.response.timetable.TimetableScoreDTO;
import com.university.timetable_scheduler.entity.TimetableGeneration;
import com.university.timetable_scheduler.generation.GenerationJob;
import com.university.timetable_scheduler.generation.GenerationJobRegistry;
import com.university.timetable_scheduler.generation.TimetableGenerationRunner;
import com.university.timetable_scheduler.repository.AcademicPeriodRepository;
import com.university.timetable_scheduler.status.JobEnum;
import com.university.timetable_scheduler.tenant.TenantContext;
import lombok.AllArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reads, follows and cancels generation jobs. A job's live state is in memory, on the instance
 * running it; once that is gone (finished long ago, or a restart) the job is read back from its
 * {@link TimetableGeneration} row instead, without the live fields.
 */
@Service
@AllArgsConstructor
public class GenerationJobServiceImpl {

    private final GenerationJobRegistry registry;
    private final TimetableGenerationRunner runner;
    private final TimetableConflictServiceImpl conflictService;
    private final AcademicPeriodRepository academicPeriodRepository;
    private final Clock clock;

    public static String jobUrl(UUID jobId) { return "/api/jobs/" + jobId; }
    public static String progressUrl(UUID jobId) { return jobUrl(jobId) + "/progress"; }
    public static String cancelUrl(UUID jobId) { return jobUrl(jobId) + "/cancel"; }
    public static String downloadUrl(UUID academicPeriodId) {
        return "/api/time-table/download/pdf?academicPeriodId=" + academicPeriodId;
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Reading
    // ─────────────────────────────────────────────────────────────────────────────

    public TimetableJobStatusResponse read(UUID jobId) {
        UUID schoolId = TenantContext.getSchoolId();
        return registry.find(jobId, schoolId)
                .map(GenerationJobServiceImpl::status)
                .or(() -> conflictService.findByJobId(schoolId, jobId).map(GenerationJobServiceImpl::status))
                .orElseThrow(() -> unknownJob());
    }

    /** The period's job in flight, or failing that its most recent one. */
    public TimetableJobStatusResponse readByPeriod(UUID academicPeriodId) {
        UUID schoolId = TenantContext.getSchoolId();
        requirePeriod(schoolId, academicPeriodId);
        return registry.findByPeriod(schoolId, academicPeriodId)
                .map(GenerationJobServiceImpl::status)
                .or(() -> conflictService.findLatestByPeriod(schoolId, academicPeriodId)
                        .map(GenerationJobServiceImpl::status))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No timetable has been generated for this academic period yet."));
    }

    public JobProgressResponse progress(UUID jobId) {
        UUID schoolId = TenantContext.getSchoolId();
        JobProgressResponse.Data data = registry.find(jobId, schoolId)
                .map(this::progress)
                .or(() -> conflictService.findByJobId(schoolId, jobId).map(GenerationJobServiceImpl::progress))
                .orElseThrow(() -> unknownJob());
        JobProgressResponse response = new JobProgressResponse();
        response.setData(data);
        return response;
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Cancelling
    // ─────────────────────────────────────────────────────────────────────────────

    /** What a cancel did, for the controller to pick a status code. */
    public record CancelResult(GenerationJob.CancelOutcome outcome, TimetableJobStatusResponse job) {}

    public CancelResult cancel(UUID jobId) {
        UUID schoolId = TenantContext.getSchoolId();
        GenerationJob job = registry.find(jobId, schoolId).orElse(null);
        if (job == null) {
            TimetableGeneration row = conflictService.findByJobId(schoolId, jobId).orElseThrow(() -> unknownJob());
            if (row.getActivePeriodLock() != null) {
                // Only reachable with several instances: the job runs on another one.
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "This job is running on another server instance and cannot be cancelled from here.");
            }
            return new CancelResult(GenerationJob.CancelOutcome.ALREADY_FINISHED, status(row));
        }

        GenerationJob.CancelOutcome outcome = runner.cancel(job);
        TimetableJobStatusResponse response = status(job);
        response.setResponseMessage(switch (outcome) {
            case CANCELLED -> "Cancelled before it started. The timetable was not changed.";
            case STOPPING -> "Stopping. The best timetable found so far will be kept; follow the progress url "
                    + "until the status is CANCELLED.";
            case ALREADY_FINISHED -> "The job had already finished with status " + job.getStatus() + ".";
        });
        return new CancelResult(outcome, response);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Mapping
    // ─────────────────────────────────────────────────────────────────────────────

    public static TimetableJobStatusResponse status(GenerationJob job) {
        TimetableJobStatusResponse.Data data = new TimetableJobStatusResponse.Data();
        data.setJobId(job.getJobId());
        data.setStatus(job.getStatus().name());
        data.setStage(job.getStage().name());
        data.setActive(!job.isTerminal());
        data.setCancelRequested(job.isCancelRequested());
        data.setTimetableAvailable(job.getTimetableAvailableAt() != null);
        data.setAcademicPeriodId(job.getAcademicPeriodId());
        data.setSubmittedAt(text(job.getSubmittedAt()));
        data.setStartedAt(text(job.getStartedAt()));
        data.setFinishedAt(text(job.getFinishedAt()));
        data.setWebhookConfigured(job.isWebhookConfigured());
        data.setTotalEvents(job.getTotalEvents());
        data.setScheduledEvents(job.getScheduledEvents());
        data.setFeasible(job.getFeasible());
        data.setScore(score(job.getBest()));
        data.setStopReason(job.getStopReason());
        data.setFailureMessage(job.getFailureMessage());
        data.setSplitDecisions(job.getSplitDecisions());
        links(data);

        TimetableJobStatusResponse response = new TimetableJobStatusResponse();
        response.setData(data);
        return response;
    }

    /** A job read back from the database. Split decisions and live progress are not kept. */
    public static TimetableJobStatusResponse status(TimetableGeneration g) {
        TimetableJobStatusResponse.Data data = new TimetableJobStatusResponse.Data();
        data.setJobId(g.getJobId());
        data.setStatus(g.getGenerationStatus() != null ? g.getGenerationStatus().name() : null);
        data.setActive(g.getActivePeriodLock() != null);
        data.setTimetableAvailable(g.getTotalEvents() != null);
        data.setAcademicPeriodId(g.getAcademicPeriod() != null ? g.getAcademicPeriod().getId() : null);
        data.setSubmittedAt(text(g.getSubmittedAt()));
        data.setStartedAt(text(g.getStartedAt()));
        data.setFinishedAt(text(g.getFinishedAt()));
        data.setTotalEvents(g.getTotalEvents());
        data.setScheduledEvents(g.getScheduledEvents());
        data.setFeasible(g.getFeasible());
        data.setScore(TimetableConflictServiceImpl.score(g));
        data.setStopReason(g.getStopReason());
        data.setFailureMessage(g.getFailureMessage());
        data.setSplitDecisions(List.of());
        links(data);

        TimetableJobStatusResponse response = new TimetableJobStatusResponse();
        response.setData(data);
        return response;
    }

    private static void links(TimetableJobStatusResponse.Data data) {
        data.setProgressUrl(progressUrl(data.getJobId()));
        data.setCancelUrl(data.isActive() ? cancelUrl(data.getJobId()) : null);
        data.setDownloadUrl(data.getAcademicPeriodId() != null ? downloadUrl(data.getAcademicPeriodId()) : null);
    }

    private JobProgressResponse.Data progress(GenerationJob job) {
        JobProgressResponse.Data data = new JobProgressResponse.Data();
        data.setJobId(job.getJobId());
        data.setAcademicPeriodId(job.getAcademicPeriodId());
        data.setStatus(job.getStatus().name());
        data.setStage(job.getStage().name());
        data.setActive(!job.isTerminal());
        data.setCancelRequested(job.isCancelRequested());
        data.setSubmittedAt(text(job.getSubmittedAt()));
        data.setStartedAt(text(job.getStartedAt()));
        data.setFinishedAt(text(job.getFinishedAt()));
        data.setTotalEvents(job.getTotalEvents());
        data.setFailureMessage(job.getFailureMessage());

        Instant solveStart = job.getSolveStartedAt();
        if (solveStart != null) {
            Instant end = job.getFinishedAt() != null ? job.getFinishedAt() : Instant.now(clock);
            long elapsed = Math.max(0, Duration.between(solveStart, end).toSeconds());
            long limit = job.getTimeLimitSeconds();
            data.setSolveStartedAt(solveStart.toString());
            data.setElapsedSeconds(elapsed);
            data.setTimeLimitSeconds(limit);
            data.setTimeUsedPercent(limit > 0 ? (int) Math.min(100, elapsed * 100 / limit) : null);
            if (!job.isTerminal()) data.setFinishesBy(solveStart.plusSeconds(limit).toString());
            data.setIteration(job.getIteration());
            data.setAntsPerIteration(job.getAntsPerIteration());
            data.setAntsFinishedInIteration(job.getAntsFinishedInIteration());
            data.setIterationsSinceImprovement(job.getIterationsSinceImprovement());
            data.setRestarts(job.getRestarts());
        }

        GenerationJob.Best best = job.getBest();
        data.setScore(score(best));
        if (best != null) {
            data.setBest(new JobProgressResponse.Best(best.totalCost(), best.unassignedEvents(), best.roomClashes(),
                    best.lecturerStudentClashes(), best.iteration(), text(best.foundAt())));
        }
        data.setTimetableAvailable(job.getTimetableAvailableAt() != null);
        data.setLastSavedAt(text(job.getLastCheckpointAt()));
        data.setSaves(job.getCheckpoints());
        data.setHistory(job.getHistory().stream()
                .map(p -> new JobProgressResponse.Point(p.elapsedMillis(), p.iteration(), p.totalCost()))
                .toList());
        return data;
    }

    /** Only what the row kept: the outcome and the final counts, no live figures. */
    private static JobProgressResponse.Data progress(TimetableGeneration g) {
        JobProgressResponse.Data data = new JobProgressResponse.Data();
        data.setJobId(g.getJobId());
        data.setAcademicPeriodId(g.getAcademicPeriod() != null ? g.getAcademicPeriod().getId() : null);
        data.setStatus(g.getGenerationStatus() != null ? g.getGenerationStatus().name() : null);
        boolean active = g.getActivePeriodLock() != null;
        data.setActive(active);
        data.setStage(active ? null : JobEnum.JobStage.FINISHED.name());
        data.setSubmittedAt(text(g.getSubmittedAt()));
        data.setStartedAt(text(g.getStartedAt()));
        data.setFinishedAt(text(g.getFinishedAt()));
        data.setTotalEvents(g.getTotalEvents());
        data.setTimetableAvailable(g.getTotalEvents() != null);
        data.setScore(TimetableConflictServiceImpl.score(g));
        data.setFailureMessage(g.getFailureMessage());
        data.setHistory(List.of());
        return data;
    }

    private static TimetableScoreDTO score(GenerationJob.Best best) {
        return best == null ? null : TimetableScoreDTO.of(best.totalCost(), best.unassignedEvents(),
                best.roomClashes(), best.lecturerStudentClashes());
    }

    private static String text(Instant instant) {
        return instant != null ? instant.toString() : null;
    }

    private void requirePeriod(UUID schoolId, UUID academicPeriodId) {
        academicPeriodRepository.findByIdAndSchoolId(academicPeriodId, schoolId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "AcademicPeriod not found"));
    }

    private static ResponseStatusException unknownJob() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown job.");
    }
}
