package com.university.timetable_scheduler.repository;

import com.university.timetable_scheduler.entity.TimetableGeneration;
import com.university.timetable_scheduler.status.JobEnum;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface TimetableGenerationRepository extends TenantAwareRepository<TimetableGeneration> {

    /** The most recent run with this outcome for one period. */
    Optional<TimetableGeneration> findFirstBySchool_IdAndAcademicPeriod_IdAndGenerationStatusAndIsDeletedFalseOrderByFinishedAtDesc(
            UUID schoolId, UUID academicPeriodId, JobEnum.JobStatus generationStatus);

    /**
     * The most recent run with one of these outcomes that wrote a timetable for the period. A job
     * cancelled while still queued never ran, so it has no event count and is passed over.
     */
    Optional<TimetableGeneration> findFirstBySchool_IdAndAcademicPeriod_IdAndGenerationStatusInAndTotalEventsIsNotNullAndIsDeletedFalseOrderByFinishedAtDesc(
            UUID schoolId, UUID academicPeriodId, Collection<JobEnum.JobStatus> generationStatuses);

    /** The period's most recently submitted job, whatever its status. */
    Optional<TimetableGeneration> findFirstBySchool_IdAndAcademicPeriod_IdAndIsDeletedFalseOrderBySubmittedAtDesc(
            UUID schoolId, UUID academicPeriodId);

    Optional<TimetableGeneration> findFirstBySchool_IdAndJobIdAndIsDeletedFalse(UUID schoolId, UUID jobId);

    /** Any job's row, whichever school; for the worker thread, which has the job id and nothing else to scope by. */
    Optional<TimetableGeneration> findFirstByJobId(UUID jobId);

    /** The job holding the period, if any. */
    Optional<TimetableGeneration> findFirstByActivePeriodLock(UUID academicPeriodId);

    /**
     * Fails every job still marked active. Only safe at startup: a job's thread does not survive a
     * restart, so an active row then is one nothing will ever finish.
     *
     * @return how many jobs were failed
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE TimetableGeneration g
        SET g.generationStatus = com.university.timetable_scheduler.status.JobEnum.JobStatus.FAILED,
            g.failureMessage = :message,
            g.finishedAt = :now,
            g.activePeriodLock = NULL
        WHERE g.activePeriodLock IS NOT NULL
           OR g.generationStatus IN (com.university.timetable_scheduler.status.JobEnum.JobStatus.QUEUED,
                                     com.university.timetable_scheduler.status.JobEnum.JobStatus.RUNNING)
    """)
    int failAllActive(@Param("message") String message, @Param("now") Instant now);
}
