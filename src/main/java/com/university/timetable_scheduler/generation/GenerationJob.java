package com.university.timetable_scheduler.generation;

import com.university.timetable_scheduler.dto.response.timetable.SplitDecisionDTO;

import com.university.timetable_scheduler.status.JobEnum;
import lombok.Getter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The in-memory record of one generation job, including its live progress. The durable record is
 * the job's {@code TimetableGeneration} row; see {@link GenerationJobRegistry}.
 *
 * <p>Mutable with volatile fields rather than a record: the worker updates it while a request
 * thread reads it, and the reader renders a status page, so it needs no cross-field atomicity.
 * The one exception is the status, whose transitions are synchronized so that a cancel and the
 * worker starting cannot both win.
 */
@Getter
public class GenerationJob {

    /** Improvements kept for the progress chart; the oldest are dropped past this. */
    static final int MAX_HISTORY = 200;

    private final UUID jobId = UUID.randomUUID();
    private final UUID schoolId;
    private final UUID academicPeriodId;
    private final Instant submittedAt;

    private volatile JobEnum.JobStatus status = JobEnum.JobStatus.QUEUED;
    private volatile JobEnum.JobStage stage = JobEnum.JobStage.QUEUED;
    private volatile Instant startedAt;
    private volatile Instant finishedAt;

    /** Set by a cancel while running; the solver polls it. */
    private volatile boolean cancelRequested;

    /** Whether the caller should expect a delivery at all. */
    private volatile boolean webhookConfigured;

    private volatile Integer totalEvents;
    private volatile Integer scheduledEvents;
    private volatile Boolean feasible;
    private volatile String stopReason;
    private volatile List<SplitDecisionDTO> splitDecisions = List.of();

    /** Prose for a human, never an exception message. */
    private volatile String failureMessage;

    // ── Live progress ────────────────────────────────────────────────────────────────
    private volatile long timeLimitSeconds;
    private volatile int antsPerIteration;
    private volatile Instant solveStartedAt;
    private volatile int iteration;
    private volatile int antsFinishedInIteration;
    private volatile int iterationsSinceImprovement;
    private volatile int restarts;
    private volatile Best best;
    /** When a timetable from this job was first saved, so it can be downloaded. */
    private volatile Instant timetableAvailableAt;
    private volatile Instant lastCheckpointAt;
    private volatile int checkpoints;
    private final List<HistoryPoint> history = new ArrayList<>();

    /** The best timetable so far, as the progress endpoint shows it. */
    public record Best(int totalCost, int unassignedEvents, int roomClashes, int lecturerStudentClashes,
                       int iteration, Instant foundAt) {}

    /** One improvement, for a cost-over-time chart. {@code iteration} 0 is the rough timetable. */
    public record HistoryPoint(long elapsedMillis, int iteration, int totalCost) {}

    /** What a cancel request did. */
    public enum CancelOutcome {
        /** It was still queued and is now CANCELLED; nothing ran. */
        CANCELLED,
        /** It is running and will stop at its next check, keeping its best timetable. */
        STOPPING,
        /** It had already finished. */
        ALREADY_FINISHED
    }

    public GenerationJob(UUID schoolId, UUID academicPeriodId, Instant submittedAt) {
        this.schoolId = schoolId;
        this.academicPeriodId = academicPeriodId;
        this.submittedAt = submittedAt;
    }

    /** @return false if the job was cancelled while queued, in which case it must not run */
    public synchronized boolean tryStart(Instant now) {
        if (status != JobEnum.JobStatus.QUEUED) return false;
        this.status = JobEnum.JobStatus.RUNNING;
        this.startedAt = now;
        return true;
    }

    public synchronized CancelOutcome requestCancel(Instant now) {
        if (status == JobEnum.JobStatus.QUEUED) {
            this.status = JobEnum.JobStatus.CANCELLED;
            this.stage = JobEnum.JobStage.FINISHED;
            this.finishedAt = now;
            this.cancelRequested = true;
            return CancelOutcome.CANCELLED;
        }
        if (status == JobEnum.JobStatus.RUNNING) {
            this.cancelRequested = true;
            return CancelOutcome.STOPPING;
        }
        return CancelOutcome.ALREADY_FINISHED;
    }

    public synchronized void markSucceeded(Instant now) {
        this.status = JobEnum.JobStatus.SUCCEEDED;
        this.stage = JobEnum.JobStage.FINISHED;
        this.finishedAt = now;
    }

    /** A running job that stopped on request, its best timetable saved. */
    public synchronized void markCancelled(Instant now) {
        this.status = JobEnum.JobStatus.CANCELLED;
        this.stage = JobEnum.JobStage.FINISHED;
        this.finishedAt = now;
    }

    public synchronized void markFailed(Instant now, String message) {
        this.status = JobEnum.JobStatus.FAILED;
        this.stage = JobEnum.JobStage.FINISHED;
        this.finishedAt = now;
        this.failureMessage = message;
    }

    public synchronized void markRejected(Instant now) {
        this.status = JobEnum.JobStatus.REJECTED;
        this.stage = JobEnum.JobStage.FINISHED;
        this.finishedAt = now;
        this.failureMessage = "The generation queue was full; nothing was started. Retry shortly.";
    }

    public boolean isTerminal() {
        return status == JobEnum.JobStatus.SUCCEEDED
                || status == JobEnum.JobStatus.FAILED
                || status == JobEnum.JobStatus.REJECTED
                || status == JobEnum.JobStatus.CANCELLED;
    }

    // ── Progress updates, from the worker thread ────────────────────────────────────

    public void setStage(JobEnum.JobStage stage) { this.stage = stage; }

    public void markSolveStarted(Instant now, long timeLimitSeconds, int antsPerIteration) {
        this.solveStartedAt = now;
        this.timeLimitSeconds = timeLimitSeconds;
        this.antsPerIteration = antsPerIteration;
    }

    public void recordAntFinished(int iteration, int antsFinished) {
        this.iteration = iteration;
        this.antsFinishedInIteration = antsFinished;
    }

    public void recordIterationFinished(int iteration, int iterationsSinceImprovement, int restarts) {
        this.iteration = iteration;
        this.iterationsSinceImprovement = iterationsSinceImprovement;
        this.restarts = restarts;
    }

    public void recordBest(Best best, Instant now) {
        this.best = best;
        long elapsed = solveStartedAt == null ? 0 : now.toEpochMilli() - solveStartedAt.toEpochMilli();
        synchronized (history) {
            history.add(new HistoryPoint(Math.max(0, elapsed), best.iteration(), best.totalCost()));
            if (history.size() > MAX_HISTORY) history.remove(1);  // keep the rough timetable's point
        }
    }

    public void recordCheckpoint(Instant now) {
        if (timetableAvailableAt == null) timetableAvailableAt = now;
        lastCheckpointAt = now;
        checkpoints++;
    }

    public List<HistoryPoint> getHistory() {
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    public void setWebhookConfigured(boolean webhookConfigured) { this.webhookConfigured = webhookConfigured; }
    public void setTotalEvents(Integer totalEvents) { this.totalEvents = totalEvents; }
    public void setScheduledEvents(Integer scheduledEvents) { this.scheduledEvents = scheduledEvents; }
    public void setFeasible(Boolean feasible) { this.feasible = feasible; }
    public void setStopReason(String stopReason) { this.stopReason = stopReason; }
    public void setSplitDecisions(List<SplitDecisionDTO> splitDecisions) { this.splitDecisions = List.copyOf(splitDecisions); }
}
