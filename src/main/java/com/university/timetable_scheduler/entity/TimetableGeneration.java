package com.university.timetable_scheduler.entity;

import com.university.timetable_scheduler.status.JobEnum;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * One generation job, from the moment it is queued. Kept for every run, so the latest is a lookup
 * and earlier runs stay comparable; its conflicts are {@link TimetableConflict} rows.
 *
 * <p>A run that wrote a timetable ({@code SUCCEEDED}, or {@code CANCELLED} after it started) is
 * finished in the same transaction as the assignment, so the latest such row always describes the
 * timetable on the Event rows.
 */
@Entity
@Table(indexes = {
        @Index(name = "idx_timetable_generation_period", columnList = "schoolId, academicPeriodId, finishedAt"),
        @Index(name = "idx_timetable_generation_job", columnList = "jobId")
})
@NoArgsConstructor
@Getter
@Setter
public class TimetableGeneration extends TenantAwareEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "academicPeriodId", nullable = false)
    private AcademicPeriod academicPeriod;

    private UUID jobId;

    /** QUEUED and RUNNING while active; then SUCCEEDED, FAILED or CANCELLED. */
    @Enumerated(EnumType.STRING)
    private JobEnum.JobStatus generationStatus;

    /**
     * The academic period's id while the job is queued or running, null once it finishes. Unique,
     * so the database itself refuses a second active job for a period, whichever instance or
     * request tries; finished jobs all hold null, which a unique column allows any number of.
     */
    @Column(unique = true)
    private UUID activePeriodLock;

    private Instant submittedAt;
    private Instant startedAt;
    private Instant finishedAt;

    private Boolean feasible;

    /** The final timetable's score: 100 per unassigned event plus 10 per clashing pair; 0 is clash-free. */
    private Integer score;
    private String stopReason;
    private String failureMessage;

    private Integer totalEvents;
    private Integer scheduledEvents;

    private Integer roomClashes;
    private Integer lecturerClashes;
    private Integer studentClashes;
    private Integer unassignedEvents;
    private Integer unschedulableEvents;
}
