package com.university.timetable_scheduler.generation;

import com.university.timetable_scheduler.status.JobEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Cancel and start must not both win, and a stale release must not free a newer job's claim. */
class GenerationJobTest {

    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

    private final UUID school = UUID.randomUUID();
    private final UUID period = UUID.randomUUID();

    @Test
    @DisplayName("a queued job cancelled is CANCELLED at once and can no longer start")
    void cancelWhileQueued() {
        GenerationJob job = new GenerationJob(school, period, NOW);

        assertThat(job.requestCancel(NOW)).isEqualTo(GenerationJob.CancelOutcome.CANCELLED);
        assertThat(job.getStatus()).isEqualTo(JobEnum.JobStatus.CANCELLED);
        assertThat(job.isTerminal()).isTrue();
        assertThat(job.tryStart(NOW)).isFalse();
        assertThat(job.getStatus()).isEqualTo(JobEnum.JobStatus.CANCELLED);
    }

    @Test
    @DisplayName("a running job cancelled is asked to stop and stays RUNNING until it does")
    void cancelWhileRunning() {
        GenerationJob job = new GenerationJob(school, period, NOW);
        assertThat(job.tryStart(NOW)).isTrue();

        assertThat(job.requestCancel(NOW)).isEqualTo(GenerationJob.CancelOutcome.STOPPING);
        assertThat(job.isCancelRequested()).isTrue();
        assertThat(job.getStatus()).isEqualTo(JobEnum.JobStatus.RUNNING);

        job.markCancelled(NOW);
        assertThat(job.getStatus()).isEqualTo(JobEnum.JobStatus.CANCELLED);
        assertThat(job.getStage()).isEqualTo(JobEnum.JobStage.FINISHED);
    }

    @Test
    @DisplayName("cancelling a finished job changes nothing")
    void cancelWhenFinished() {
        GenerationJob job = new GenerationJob(school, period, NOW);
        job.tryStart(NOW);
        job.markSucceeded(NOW);

        assertThat(job.requestCancel(NOW)).isEqualTo(GenerationJob.CancelOutcome.ALREADY_FINISHED);
        assertThat(job.getStatus()).isEqualTo(JobEnum.JobStatus.SUCCEEDED);
        assertThat(job.isCancelRequested()).isFalse();
    }

    @Test
    @DisplayName("a cancelled job's late release leaves the next job's claim alone")
    void staleReleaseKeepsNewerClaim() {
        GenerationJobRegistry registry = new GenerationJobRegistry(Clock.systemUTC());
        GenerationJob first = registry.reserve(school, period).orElseThrow();
        first.requestCancel(NOW);
        registry.release(first);

        GenerationJob second = registry.reserve(school, period).orElseThrow();
        // The first job's worker gets to it late and releases again.
        registry.release(first);

        assertThat(registry.runningJobId(school, period)).isEqualTo(second.getJobId());
        assertThat(registry.reserve(school, period)).isEmpty();
        assertThat(registry.findByPeriod(school, period)).contains(second);
    }

    @Test
    @DisplayName("a job's status carries the score of its best timetable so far")
    void statusCarriesScore() {
        GenerationJob job = new GenerationJob(school, period, NOW);
        assertThat(com.university.timetable_scheduler.service.impl.GenerationJobServiceImpl.status(job)
                .getData().getScore()).isNull();

        job.markSolveStarted(NOW, 600, 10);
        job.recordBest(new GenerationJob.Best(230, 2, 1, 2, 4, NOW), NOW);

        var score = com.university.timetable_scheduler.service.impl.GenerationJobServiceImpl.status(job).getData().getScore();
        assertThat(score.score()).isEqualTo(230);
        assertThat(score.unassignedEvents()).isEqualTo(2);
        assertThat(score.roomClashes()).isEqualTo(1);
        assertThat(score.lecturerStudentClashes()).isEqualTo(2);
        assertThat(score.clashFree()).isFalse();
    }

    @Test
    @DisplayName("progress history keeps the rough timetable's point when it overflows")
    void historyIsCapped() {
        GenerationJob job = new GenerationJob(school, period, NOW);
        job.markSolveStarted(NOW, 600, 10);
        for (int i = 0; i <= GenerationJob.MAX_HISTORY + 50; i++) {
            job.recordBest(new GenerationJob.Best(10_000 - i, 0, 0, 0, i, NOW), NOW.plusSeconds(i));
        }

        assertThat(job.getHistory()).hasSize(GenerationJob.MAX_HISTORY);
        assertThat(job.getHistory().get(0).iteration()).isZero();
        assertThat(job.getHistory().get(GenerationJob.MAX_HISTORY - 1).iteration()).isEqualTo(GenerationJob.MAX_HISTORY + 50);
    }
}
