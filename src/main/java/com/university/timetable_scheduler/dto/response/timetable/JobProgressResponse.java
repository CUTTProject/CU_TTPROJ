package com.university.timetable_scheduler.dto.response.timetable;

import com.university.timetable_scheduler.dto.response.BaseResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;

import java.util.List;
import java.util.UUID;

/**
 * The body of {@code GET /api/jobs/{jobId}/progress}: what a running generation is doing, for a
 * progress bar or a cost chart. Live fields are null for a job read back after a restart.
 */
@Getter @Setter @NoArgsConstructor @AllArgsConstructor
public class JobProgressResponse extends BaseResponse {
    private Data data;

    @Getter @Setter @NoArgsConstructor @AllArgsConstructor
    @Schema(name = "JobProgressResponseData")
    public static class Data {
        private UUID jobId;
        private UUID academicPeriodId;
        private String status;
        /** QUEUED, PREPARING_EVENTS, BUILDING_MODEL, INITIAL_ASSIGNMENT, SOLVING, SAVING, PUBLISHING or FINISHED. */
        private String stage;
        /** True while queued or running. */
        private boolean active;
        private boolean cancelRequested;

        private String submittedAt;
        private String startedAt;
        private String finishedAt;

        /** Events being scheduled. */
        private Integer totalEvents;

        /** When optimising began. */
        private String solveStartedAt;
        /** Seconds spent optimising so far (or in all, once finished). */
        private Long elapsedSeconds;
        private Long timeLimitSeconds;
        /**
         * Share of the time limit used, 0–100. The honest progress figure: the solver runs until the
         * limit unless it proves a clash-free timetable first, so there is no "work done" percentage.
         */
        private Integer timeUsedPercent;
        /** The latest the job will finish optimising. It may stop sooner. */
        private String finishesBy;

        /** Colony iterations started. */
        private Integer iteration;
        private Integer antsPerIteration;
        /** Ants finished in the current iteration, out of antsPerIteration. */
        private Integer antsFinishedInIteration;
        /** Iterations since the best timetable last improved. */
        private Integer iterationsSinceImprovement;
        /** Times the search was restarted after stagnating; the best timetable is kept across them. */
        private Integer restarts;

        /** The best timetable's score so far, lower is better and 0 is clash-free; null until the rough one is built. */
        private TimetableScoreDTO score;

        /** The best timetable found so far; null until the rough one is built. */
        private Best best;

        /** True once a timetable from this job can be downloaded. */
        private boolean timetableAvailable;
        /** When the timetable was last saved: the download reflects the best as of then. */
        private String lastSavedAt;
        private Integer saves;

        /** Every improvement, oldest first; iteration 0 is the rough timetable. At most 200 points. */
        private List<Point> history;

        private String failureMessage;
    }

    /**
     * @param totalCost              100 per unassigned event plus 10 per clashing pair; 0 means clash-free
     * @param unassignedEvents       events with no time
     * @param roomClashes            pairs booked into the same room at once
     * @param lecturerStudentClashes pairs sharing a lecturer or students at once
     * @param iteration              when it was found; 0 is the rough timetable
     */
    @Schema(name = "JobProgressBest")
    public record Best(int totalCost, int unassignedEvents, int roomClashes, int lecturerStudentClashes,
                       int iteration, String foundAt) {}

    @Schema(name = "JobProgressPoint")
    public record Point(long elapsedMillis, int iteration, int totalCost) {}
}
