package com.university.timetable_scheduler.generation;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks generation jobs in memory and allows one running generation per academic period.
 *
 * <p>Live progress is only here, in memory. Each job also has a {@code TimetableGeneration} row,
 * written when it is queued, whose {@code activePeriodLock} column is unique: that is what keeps
 * the one-job-per-period rule across instances and restarts. This in-memory guard just answers the
 * common case without a database round trip.
 */
@Slf4j
@Component
public class GenerationJobRegistry {

    /** How long a finished job stays readable. */
    private static final Duration TERMINAL_TTL = Duration.ofHours(1);

    /** Hard ceiling so the map cannot grow without bound. */
    private static final int MAX_ENTRIES = 500;

    private final ConcurrentHashMap<UUID, GenerationJob> jobs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<GenerationKey, UUID> inFlight = new ConcurrentHashMap<>();
    private final Clock clock;

    /** Injected so the TTL is testable without sleeping. */
    public GenerationJobRegistry(Clock clock) {
        this.clock = clock;
    }

    private record GenerationKey(UUID schoolId, UUID academicPeriodId) {}

    /**
     * Claims the right to generate for this school and period.
     *
     * @return the new job, or empty if one is already running — the caller turns that into a 409
     *         naming {@link #runningJobId}
     */
    public Optional<GenerationJob> reserve(UUID schoolId, UUID academicPeriodId) {
        sweep();
        GenerationKey key = new GenerationKey(schoolId, academicPeriodId);
        GenerationJob job = new GenerationJob(schoolId, academicPeriodId, Instant.now(clock));

        if (inFlight.putIfAbsent(key, job.getJobId()) != null) {
            return Optional.empty();
        }
        jobs.put(job.getJobId(), job);
        return Optional.of(job);
    }

    /** The job already generating for this period, if there is one. */
    public UUID runningJobId(UUID schoolId, UUID academicPeriodId) {
        return inFlight.get(new GenerationKey(schoolId, academicPeriodId));
    }

    /**
     * Frees the period, if this job still holds it. Must run in a {@code finally}, or the period
     * stays locked until restart. Conditional because a job cancelled while queued releases at once,
     * and its worker's later release must not free a newer job's claim.
     */
    public void release(GenerationJob job) {
        inFlight.remove(new GenerationKey(job.getSchoolId(), job.getAcademicPeriodId()), job.getJobId());
    }

    /** Forgets a job that was never queued, e.g. because the database refused its lock. */
    public void discard(GenerationJob job) {
        release(job);
        jobs.remove(job.getJobId());
    }

    /**
     * The period's job: the one in flight if there is one, otherwise the most recently submitted
     * that is still remembered.
     */
    public Optional<GenerationJob> findByPeriod(UUID schoolId, UUID academicPeriodId) {
        UUID running = runningJobId(schoolId, academicPeriodId);
        if (running != null && jobs.containsKey(running)) return Optional.of(jobs.get(running));
        return jobs.values().stream()
                .filter(job -> job.getSchoolId().equals(schoolId) && job.getAcademicPeriodId().equals(academicPeriodId))
                .max(Comparator.comparing(GenerationJob::getSubmittedAt));
    }

    /** Another school's job reads as absent, not forbidden — a 403 would confirm it exists. */
    public Optional<GenerationJob> find(UUID jobId, UUID schoolId) {
        return Optional.ofNullable(jobs.get(jobId))
                .filter(job -> job.getSchoolId().equals(schoolId));
    }

    /**
     * Evicts expired jobs, lazily on submission. The map holds single digits in practice, so the
     * walk is free and no {@code @EnableScheduling} janitor thread is needed.
     */
    private void sweep() {
        Instant now = Instant.now(clock);
        jobs.values().removeIf(job ->
                job.isTerminal()
                        && job.getFinishedAt() != null
                        && job.getFinishedAt().plus(TERMINAL_TTL).isBefore(now));

        if (jobs.size() <= MAX_ENTRIES) {
            return;
        }
        List<GenerationJob> oldestTerminalFirst = jobs.values().stream()
                .filter(GenerationJob::isTerminal)
                .sorted(Comparator.comparing(GenerationJob::getSubmittedAt))
                .toList();
        for (GenerationJob job : oldestTerminalFirst) {
            if (jobs.size() <= MAX_ENTRIES) break;
            jobs.remove(job.getJobId());
        }
    }
}
