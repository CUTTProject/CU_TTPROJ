package com.university.timetable_scheduler.service.impl;

import com.university.timetable_scheduler.entity.AcademicPeriod;
import com.university.timetable_scheduler.entity.School;
import com.university.timetable_scheduler.entity.TimetableGeneration;
import com.university.timetable_scheduler.generation.GenerationJob;
import com.university.timetable_scheduler.generation.OrphanedJobReaper;
import com.university.timetable_scheduler.repository.AcademicPeriodRepository;
import com.university.timetable_scheduler.repository.SchoolRepository;
import com.university.timetable_scheduler.repository.TimetableGenerationRepository;
import com.university.timetable_scheduler.status.JobEnum;
import com.university.timetable_scheduler.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The job row: written when queued, its unique lock column enforcing one active job per period
 * whatever the in-memory registry says, freed when the job finishes or a restart orphans it.
 */
@SpringBootTest
class GenerationJobPersistenceTest {

    @Autowired private TimetableConflictServiceImpl conflictService;
    @Autowired private TimetableGenerationRepository generationRepository;
    @Autowired private SchoolRepository schoolRepository;
    @Autowired private AcademicPeriodRepository academicPeriodRepository;
    @Autowired private OrphanedJobReaper reaper;

    private School school;
    private AcademicPeriod period;

    @BeforeEach
    void setUp() {
        School s = new School();
        String name = "school-" + UUID.randomUUID();
        s.setSchoolName(name);
        s.setSchoolAdminEmail("admin@" + name + ".test");
        s.setSchoolAdminPassword("irrelevant-hash");
        s.setSchoolAddress(name + " address");
        s.setSchoolPhone("phone-" + name);
        s.setSchoolDayStartHour(LocalTime.of(8, 0));
        s.setSchoolDayEndHour(LocalTime.of(18, 0));
        school = schoolRepository.save(s);
        TenantContext.setSchoolId(school.getId());

        AcademicPeriod p = new AcademicPeriod();
        p.setSchool(school);
        p.setAcademicPeriodName("2026 First");
        p.setAcademicPeriodStartDate(LocalDateTime.now().minusDays(10));
        p.setAcademicPeriodEndDate(LocalDateTime.now().plusDays(100));
        period = academicPeriodRepository.save(p);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private GenerationJob job() {
        return new GenerationJob(school.getId(), period.getId(), Instant.now());
    }

    private TimetableGeneration row(GenerationJob job) {
        return conflictService.findByJobId(school.getId(), job.getJobId()).orElseThrow();
    }

    @Test
    @DisplayName("the database refuses a second active job for a period, and allows one once the first finishes")
    void oneActiveJobPerPeriod() {
        GenerationJob first = job();
        conflictService.recordQueued(first);
        assertThat(conflictService.activeJobId(period.getId())).contains(first.getJobId());

        // As another instance would: its own registry knows nothing of the first job.
        assertThatThrownBy(() -> conflictService.recordQueued(job()))
                .isInstanceOf(DataIntegrityViolationException.class);

        conflictService.recordFailure(first, "boom");
        assertThat(row(first).getActivePeriodLock()).isNull();
        assertThat(row(first).getGenerationStatus()).isEqualTo(JobEnum.JobStatus.FAILED);

        GenerationJob second = job();
        conflictService.recordQueued(second);
        assertThat(conflictService.activeJobId(period.getId())).contains(second.getJobId());
    }

    @Test
    @DisplayName("one row per job: queued, then running, then finished, never a second row")
    void rowFollowsTheJob() {
        GenerationJob job = job();
        conflictService.recordQueued(job);
        job.tryStart(Instant.now());
        conflictService.recordRunning(job);
        assertThat(row(job).getGenerationStatus()).isEqualTo(JobEnum.JobStatus.RUNNING);
        assertThat(row(job).getStartedAt()).isNotNull();

        job.requestCancel(Instant.now());
        conflictService.recordCancelledBeforeStart(job);

        assertThat(row(job).getGenerationStatus()).isEqualTo(JobEnum.JobStatus.CANCELLED);
        assertThat(row(job).getFinishedAt()).isNotNull();
        assertThat(generationRepository.findAllBySchool_Id(school.getId())).hasSize(1);
    }

    @Test
    @DisplayName("at startup, jobs left queued or running are failed and their periods freed")
    void restartFailsOrphans() {
        GenerationJob orphan = job();
        conflictService.recordQueued(orphan);

        reaper.run(null);

        TimetableGeneration row = row(orphan);
        assertThat(row.getGenerationStatus()).isEqualTo(JobEnum.JobStatus.FAILED);
        assertThat(row.getActivePeriodLock()).isNull();
        assertThat(row.getFailureMessage()).contains("restarted");
        assertThat(conflictService.activeJobId(period.getId())).isEmpty();
    }

    @Test
    @DisplayName("a job cancelled before it ran does not hide the run whose timetable is on the events")
    void queuedCancelDoesNotMaskLatestTimetable() {
        TimetableGeneration done = new TimetableGeneration();
        done.setSchool(school);
        done.setAcademicPeriod(period);
        done.setJobId(UUID.randomUUID());
        done.setGenerationStatus(JobEnum.JobStatus.SUCCEEDED);
        done.setTotalEvents(5);
        done.setFinishedAt(Instant.now().minusSeconds(60));
        done = generationRepository.save(done);

        GenerationJob cancelled = job();
        conflictService.recordQueued(cancelled);
        cancelled.requestCancel(Instant.now());
        conflictService.recordCancelledBeforeStart(cancelled);

        assertThat(conflictService.latestSuccessful(school.getId(), period.getId()))
                .map(TimetableGeneration::getId).contains(done.getId());
        assertThat(conflictService.findLatestByPeriod(school.getId(), period.getId()))
                .map(TimetableGeneration::getJobId).contains(cancelled.getJobId());
    }
}
