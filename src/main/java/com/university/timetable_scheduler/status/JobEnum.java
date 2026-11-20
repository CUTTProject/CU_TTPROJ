package com.university.timetable_scheduler.status;

/**
 * Lifecycle of an asynchronous generation job. Held in memory only, so these answer "what is
 * happening now" — the durable record of a finished run is the assignment on the Event rows.
 */
public class JobEnum {

    public enum JobStatus {
        QUEUED,

        RUNNING,

        /** Finished and committed. Does not promise a conflict-free timetable. */
        SUCCEEDED,

        FAILED,

        /** Refused before it ran because the queue was full; nothing was attempted. */
        REJECTED,

        /**
         * Stopped on request. If it was cancelled while queued nothing changed; if while running,
         * the best timetable found so far was kept.
         */
        CANCELLED
    }

    /** Where a job is within its run. Finer than {@link JobStatus}, for progress reporting. */
    public enum JobStage {
        QUEUED,
        /** Replacing the period's events with freshly planned ones, which have no time yet. */
        PREPARING_EVENTS,
        /** Loading the problem and working out every event's possible slots and rooms. */
        BUILDING_MODEL,
        /** Building and saving the rough, unoptimised first timetable. */
        INITIAL_ASSIGNMENT,
        /** Optimising; the best timetable so far is saved periodically. */
        SOLVING,
        /** Writing the final timetable and its conflicts. */
        SAVING,
        /** Delivering webhooks. The timetable is already saved. */
        PUBLISHING,
        FINISHED
    }
}
