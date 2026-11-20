package com.university.timetable_scheduler.generation;

import com.university.timetable_scheduler.dto.response.timetable.TimetableResponse;
import com.university.timetable_scheduler.dto.response.timetable.TimetableScoreDTO;
import com.university.timetable_scheduler.entity.AcademicPeriod;
import com.university.timetable_scheduler.service.impl.AcademicPeriodGuard;
import com.university.timetable_scheduler.service.impl.ActivityServiceImpl;
import com.university.timetable_scheduler.service.impl.TimetableConflictServiceImpl;
import com.university.timetable_scheduler.service.impl.TimetableServiceImpl;
import com.university.timetable_scheduler.solver.ConflictCounter;
import com.university.timetable_scheduler.solver.CspModel;
import com.university.timetable_scheduler.solver.Solution;
import com.university.timetable_scheduler.solver.SolutionCost;
import com.university.timetable_scheduler.solver.SolverMonitor;
import com.university.timetable_scheduler.solver.SolverParameters;
import com.university.timetable_scheduler.solver.SolverResult;
import com.university.timetable_scheduler.status.ActivityEnum;
import com.university.timetable_scheduler.status.JobEnum;
import com.university.timetable_scheduler.status.WebhookEnum;
import com.university.timetable_scheduler.tenant.TenantContext;
import com.university.timetable_scheduler.webhook.WebhookProperties;
import com.university.timetable_scheduler.webhook.WebhookService;
import com.university.timetable_scheduler.webhook.WebhookTarget;
import com.university.timetable_scheduler.webhook.payload.ConflictMapPayload;
import com.university.timetable_scheduler.webhook.payload.GeneratedTimetablePayload;
import com.university.timetable_scheduler.webhook.payload.GenerationFailedPayload;
import com.university.timetable_scheduler.webhook.payload.GenerationStartedPayload;
import com.university.timetable_scheduler.webhook.payload.TimetableConflictsPayload;
import com.university.timetable_scheduler.webhook.payload.UnschedulableEventsPayload;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import com.university.timetable_scheduler.config.AsyncConfig;

/**
 * Orchestrates one asynchronous generation.
 *
 * <p>Deliberately <b>not</b> transactional: each phase is a separate call on
 * {@code TimetableServiceImpl}, so each gets its own short transaction and the solve holds no
 * connection. Adding {@code @Transactional} here would silently undo that.
 */
@Slf4j
@Component
public class TimetableGenerationRunner {

    private final TimetableServiceImpl timetableService;
    private final GenerationJobRegistry registry;
    private final WebhookService webhookService;
    private final WebhookProperties webhookProperties;
    private final SolverParameters solverParameters;
    private final Clock clock;
    private final ThreadPoolTaskExecutor solverExecutor;
    private final ActivityServiceImpl activityService;
    private final AcademicPeriodGuard academicPeriodGuard;
    private final TimetableConflictServiceImpl conflictService;

    // Explicit because Lombok does not copy @Qualifier onto constructor parameters, and there
    // are two ThreadPoolTaskExecutor beans.'
    public TimetableGenerationRunner(TimetableServiceImpl timetableService,
                                     GenerationJobRegistry registry,
                                     WebhookService webhookService,
                                     WebhookProperties webhookProperties,
                                     SolverParameters solverParameters,
                                     Clock clock,
                                     @Qualifier(AsyncConfig.SOLVER_EXECUTOR) ThreadPoolTaskExecutor solverExecutor,
                                     ActivityServiceImpl activityService,
                                     AcademicPeriodGuard academicPeriodGuard,
                                     TimetableConflictServiceImpl conflictService) {
        this.timetableService = timetableService;
        this.registry = registry;
        this.webhookService = webhookService;
        this.webhookProperties = webhookProperties;
        this.solverParameters = solverParameters;
        this.clock = clock;
        this.solverExecutor = solverExecutor;
        this.activityService = activityService;
        this.academicPeriodGuard = academicPeriodGuard;
        this.conflictService = conflictService;
    }

    /**
     * Validates, claims and queues a generation, on the request thread.
     *
     * <p>The period is resolved here, not in the job, so an unknown id is still an immediate 400
     * rather than a 202 followed by a failure webhook.
     *
     * <p>Two claims are taken: the in-memory one, which answers the usual repeat click cheaply, and
     * the job's database row, whose unique lock column is what holds across instances and restarts.
     */
    public GenerationJob submit(String rawAcademicPeriodId) {
        UUID schoolId = TenantContext.getSchoolId();
        AcademicPeriod period = timetableService.resolvePeriod(schoolId, rawAcademicPeriodId);
        // An ended period's timetable is a record; regenerating would overwrite it.
        academicPeriodGuard.requireOpen(period);
        UUID periodId = period.getId();

        GenerationJob job = registry.reserve(schoolId, periodId)
                .orElseThrow(() -> alreadyRunning(registry.runningJobId(schoolId, periodId)));

        try {
            conflictService.recordQueued(job);
        } catch (DataIntegrityViolationException e) {
            registry.discard(job);
            throw alreadyRunning(conflictService.activeJobId(periodId).orElse(null));
        } catch (RuntimeException e) {
            registry.discard(job);
            throw e;
        }

        // Read while a tenant context and session exist; delivery threads get only this snapshot.
        WebhookTarget target = webhookService.targetFor(schoolId);
        job.setWebhookConfigured(target != null && target.isDeliverable());

        try {
            solverExecutor.execute(() -> TenantContext.runWith(schoolId, () -> run(job, target)));
        } catch (RejectedExecutionException e) {
            job.markRejected(Instant.now(clock));
            recordFailure(job, job.getFailureMessage());
            registry.release(job);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The generation queue is full. Retry shortly.");
        }
        return job;
    }

    private static ResponseStatusException alreadyRunning(UUID jobId) {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "A generation is already queued or running for this academic period. Job id: " + jobId
                        + ". Cancel it with POST /api/jobs/" + jobId + "/cancel to start another.");
    }

    /**
     * Stops a job. A queued job is cancelled on the spot and frees its period at once; a running
     * one is asked to stop, and keeps the best timetable it has found when it does.
     */
    public GenerationJob.CancelOutcome cancel(GenerationJob job) {
        GenerationJob.CancelOutcome outcome = job.requestCancel(Instant.now(clock));
        if (outcome == GenerationJob.CancelOutcome.CANCELLED) {
            conflictService.recordCancelledBeforeStart(job);
            registry.release(job);
            recordActivity(ActivityEnum.ActivityType.TIMETABLE_GENERATION_CANCELLED, "Timetable generation cancelled",
                    "Cancelled before it started; the timetable was not changed.");
        }
        return outcome;
    }

    /**
     * The job body, on a solver thread with the tenant bound by the caller. Everything is caught:
     * nothing here can reach a client, and a failed job must still release its claim.
     */
    private void run(GenerationJob job, WebhookTarget target) {
        MDC.put("jobId", job.getJobId().toString());
        MDC.put("schoolId", job.getSchoolId().toString());
        // Set once the run is recorded, so a later failure (in building the webhook payloads, say)
        // does not also record it as FAILED.
        boolean recorded = false;

        try {
            // Cancelled while queued: already recorded and released by cancel().
            if (!job.tryStart(Instant.now(clock))) return;
            conflictService.recordRunning(job);

            // Cancelled in the moment since it started: nothing has been touched yet.
            if (job.isCancelRequested()) {
                job.markCancelled(Instant.now(clock));
                conflictService.recordCancelledBeforeStart(job);
                recorded = true;
                recordActivity(ActivityEnum.ActivityType.TIMETABLE_GENERATION_CANCELLED,
                        "Timetable generation cancelled", "Cancelled before it started; the timetable was not changed.");
                return;
            }

            // Events first: the default timeslot grid is sized from their durations. From here until
            // the rough timetable is saved, the period's events have no time. A cancel in this window
            // is honoured only once the rough timetable is saved, so a cancelled run never leaves the
            // period with nothing.
            job.setStage(JobEnum.JobStage.PREPARING_EVENTS);
            job.setSplitDecisions(timetableService.prepareEvents(job.getSchoolId(), job.getAcademicPeriodId()));
            timetableService.prepareTimeslots(job.getSchoolId(), job.getAcademicPeriodId());

            job.setStage(JobEnum.JobStage.BUILDING_MODEL);
            Optional<CspModel> model = timetableService.buildModel(job.getSchoolId(), job.getAcademicPeriodId());
            if (model.isEmpty()) {
                // Not a system error — no data for this period. Failed because nothing was produced.
                log.warn("Nothing to solve for academic period {}", job.getAcademicPeriodId());
                job.markFailed(Instant.now(clock),
                        "No events, rooms or timeslots were found for this academic period.");
                recordFailure(job, job.getFailureMessage());
                recorded = true;
                recordActivity(ActivityEnum.ActivityType.TIMETABLE_GENERATION_FAILED, "Timetable generation failed",
                        "No events, rooms or timeslots were found for this academic period.");
                webhookService.publish(target, WebhookEnum.WebhookEventType.GENERATION_FAILED,
                        new GenerationFailedPayload(job.getJobId(), job.getAcademicPeriodId(),
                                GenerationFailedPayload.NO_MODEL,
                                "No events, rooms or timeslots were found for this academic period."));
                return;
            }
            job.setTotalEvents(model.get().eventCount());

            publishStarted(job, target, model.get());

            job.setStage(JobEnum.JobStage.INITIAL_ASSIGNMENT);
            job.markSolveStarted(Instant.now(clock), solverParameters.getTimeLimitSeconds(), solverParameters.getAnts());
            TimetableServiceImpl.SolveOutcome outcome =
                    timetableService.runSolver(model.get(), new JobMonitor(job, model.get()));
            SolverResult result = outcome.result();
            boolean cancelled = result.stoppedBecause() == SolverResult.StopReason.CANCELLED;

            // Applies the assignment and records the run and its conflicts, in one transaction.
            job.setStage(JobEnum.JobStage.SAVING);
            conflictService.recordSuccess(job, outcome);
            recorded = true;

            TimetableResponse timetable =
                    timetableService.buildTimetableResponse(job.getSchoolId(), job.getAcademicPeriodId());

            job.setTotalEvents(timetable.getTotalEvents());
            job.setScheduledEvents(timetable.getScheduledEvents());
            job.setFeasible(result.isFeasible());
            job.setStopReason(result.stoppedBecause().name());
            job.recordCheckpoint(Instant.now(clock));
            recordActivity(cancelled ? ActivityEnum.ActivityType.TIMETABLE_GENERATION_CANCELLED
                            : ActivityEnum.ActivityType.TIMETABLE_GENERATED,
                    cancelled ? "Timetable generation cancelled" : "Timetable generated",
                    "%d of %d events were scheduled%s%s".formatted(
                            timetable.getScheduledEvents(), timetable.getTotalEvents(),
                            result.isFeasible() ? "" : ", with conflicts",
                            cancelled ? "; stopped early on request, keeping the best timetable found" : ""));

            job.setStage(JobEnum.JobStage.PUBLISHING);
            try {
                publishResults(job, target, result, timetable);
            } catch (Exception e) {
                // The timetable is saved; a webhook that could not be built does not undo that.
                log.warn("Could not publish the results of job {}", job.getJobId(), e);
            }

            if (cancelled) job.markCancelled(Instant.now(clock));
            else job.markSucceeded(Instant.now(clock));

        } catch (Exception e) {
            log.error("Generation job {} failed for school {}", job.getJobId(), job.getSchoolId(), e);
            job.markFailed(Instant.now(clock), "The generation failed unexpectedly.");
            if (!recorded) recordFailure(job, job.getFailureMessage());
            recordActivity(ActivityEnum.ActivityType.TIMETABLE_GENERATION_FAILED, "Timetable generation failed",
                    "The generation failed unexpectedly.");
            // Generic on purpose: the exception is in the server log, and the receiver is outside
            // the trust boundary.
            webhookService.publish(target, WebhookEnum.WebhookEventType.GENERATION_FAILED,
                    new GenerationFailedPayload(job.getJobId(), job.getAcademicPeriodId(),
                            GenerationFailedPayload.ERROR, "The generation failed unexpectedly."));
        } finally {
            registry.release(job);
            MDC.clear();
        }
    }

    /**
     * Feeds the solver's progress into the job, and saves its timetable as it goes: the rough one
     * at once, then the best so far at most every {@code checkpointIntervalSeconds}, only when it
     * has improved. Runs on the solver thread, so a save pauses the search for its duration.
     */
    private final class JobMonitor implements SolverMonitor {
        private final GenerationJob job;
        private final CspModel model;
        private final long intervalNanos;
        private long lastSaveNanos;
        /** The best timetable not yet saved. */
        private Solution pending;

        JobMonitor(GenerationJob job, CspModel model) {
            this.job = job;
            this.model = model;
            this.intervalNanos = Duration.ofSeconds(solverParameters.getCheckpointIntervalSeconds()).toNanos();
        }

        @Override
        public boolean isCancelled() {
            return job.isCancelRequested();
        }

        @Override
        public void onInitialSolution(Solution solution, SolutionCost cost, ConflictCounter.CostBreakdown breakdown) {
            job.recordBest(best(0, cost, breakdown), Instant.now(clock));
            save(solution);
            job.setStage(JobEnum.JobStage.SOLVING);
        }

        @Override
        public void onAntFinished(int iteration, int antsFinished) {
            job.recordAntFinished(iteration, antsFinished);
        }

        @Override
        public void onImprovement(int iteration, Solution best, SolutionCost cost, ConflictCounter.CostBreakdown breakdown) {
            job.recordBest(best(iteration, cost, breakdown), Instant.now(clock));
            pending = best;
        }

        @Override
        public void onIterationFinished(int iteration, int iterationsSinceImprovement, int restarts) {
            job.recordIterationFinished(iteration, iterationsSinceImprovement, restarts);
            if (pending != null && intervalNanos > 0 && System.nanoTime() - lastSaveNanos >= intervalNanos) {
                save(pending);
                pending = null;
            }
        }

        private GenerationJob.Best best(int iteration, SolutionCost cost, ConflictCounter.CostBreakdown breakdown) {
            return new GenerationJob.Best(cost.total(), breakdown.unassignedEvents(), breakdown.roomClashes(),
                    breakdown.lecturerStudentClashes(), iteration, Instant.now(clock));
        }

        /** A failed save is logged, not thrown: the run itself is fine, and the final save follows. */
        private void save(Solution solution) {
            try {
                timetableService.saveSnapshot(job.getSchoolId(), job.getAcademicPeriodId(), model, solution);
                job.recordCheckpoint(Instant.now(clock));
            } catch (Exception e) {
                log.warn("Could not save the in-progress timetable of job {}", job.getJobId(), e);
            }
            lastSaveNanos = System.nanoTime();
        }
    }

    /** Runs inside the catch-all's handling, so it must not throw. */
    private void recordFailure(GenerationJob job, String message) {
        try {
            conflictService.recordFailure(job, message);
        } catch (Exception e) {
            log.warn("Could not record the failed generation {}", job.getJobId(), e);
        }
    }

    /** The feed is a nicety: failing to write it must not fail the job, or escape the catch-all. */
    private void recordActivity(ActivityEnum.ActivityType type, String title, String description) {
        try {
            activityService.record(type, title, description);
        } catch (Exception e) {
            log.warn("Could not record {} activity", type, e);
        }
    }

    private void publishStarted(GenerationJob job, WebhookTarget target, CspModel model) {
        webhookService.publish(target, WebhookEnum.WebhookEventType.GENERATION_STARTED,
                new GenerationStartedPayload(
                        job.getJobId(),
                        job.getAcademicPeriodId(),
                        solverParameters.getTimeLimitSeconds(),
                        model.eventCount(),
                        model.roomCount(),
                        model.slotCount(),
                        model.averageDomainSize(),
                        model.structurallyUnschedulableEvents().size()));
    }

    /** The timetable always; diagnostics only when they have something to say. */
    private void publishResults(GenerationJob job, WebhookTarget target,
                                SolverResult result, TimetableResponse timetable) {

        webhookService.publish(target, WebhookEnum.WebhookEventType.GENERATED_TIMETABLE,
                new GeneratedTimetablePayload(
                        job.getJobId(),
                        job.getAcademicPeriodId(),
                        result.isFeasible(),
                        result.stoppedBecause().name(),
                        result.iterations(),
                        result.elapsed() != null ? result.elapsed().toSeconds() : 0,
                        timetable.getTotalEvents(),
                        timetable.getScheduledEvents(),
                        timetable.getEntries(),
                        timetable.getBreakStartTime(),
                        timetable.getBreakEndTime(),
                        job.getSplitDecisions(),
                        timetable.getUnassigned(),
                        result.breakdown() == null ? null : TimetableScoreDTO.of(result.cost().total(),
                                result.breakdown().unassignedEvents(), result.breakdown().roomClashes(),
                                result.breakdown().lecturerStudentClashes())));

        if (!result.isFeasible() && result.breakdown() != null) {
            webhookService.publish(target, WebhookEnum.WebhookEventType.TIMETABLE_CONFLICTS,
                    new TimetableConflictsPayload(
                            job.getJobId(),
                            job.getAcademicPeriodId(),
                            result.breakdown().unassignedEvents(),
                            result.breakdown().roomClashes(),
                            result.breakdown().lecturerStudentClashes(),
                            List.copyOf(result.breakdown().conflictingEventIds())));
        }

        if (!result.unschedulableEventIds().isEmpty()) {
            webhookService.publish(target, WebhookEnum.WebhookEventType.UNSCHEDULABLE_EVENTS,
                    new UnschedulableEventsPayload(
                            job.getJobId(),
                            job.getAcademicPeriodId(),
                            result.unschedulableEventIds().size(),
                            result.unschedulableEventIds()));
        }

        try {
            ConflictMapPayload conflictMap = timetableService.buildConflictMapPayload(
                    job.getSchoolId(), job.getAcademicPeriodId(),
                    webhookProperties.getMaxConflictMapSections());
            webhookService.publish(target, WebhookEnum.WebhookEventType.CONFLICT_MAP, conflictMap);
        } catch (Exception e) {
            // The timetable is already delivered; a missing conflict map does not fail the run.
            log.warn("Could not build the conflict map for job {}", job.getJobId(), e);
        }
    }
}
