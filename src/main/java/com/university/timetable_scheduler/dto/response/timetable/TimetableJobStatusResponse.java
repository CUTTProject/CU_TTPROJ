package com.university.timetable_scheduler.dto.response.timetable;

import com.university.timetable_scheduler.dto.response.BaseResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;

import java.util.List;
import java.util.UUID;

/** One generation job: the body of {@code GET /api/jobs/{jobId}} and its older alias. */
@Getter @Setter @NoArgsConstructor @AllArgsConstructor
public class TimetableJobStatusResponse extends BaseResponse {
    private Data data;

    @Getter @Setter @NoArgsConstructor @AllArgsConstructor
    @Schema(name = "TimetableJobStatusResponseData")
    public static class Data {
        private UUID jobId;
        /** QUEUED, RUNNING, SUCCEEDED, FAILED, REJECTED or CANCELLED. */
        private String status;
        /** Finer than status: QUEUED, PREPARING_EVENTS, BUILDING_MODEL, INITIAL_ASSIGNMENT, SOLVING, SAVING, PUBLISHING, FINISHED. Null for a job read back after a restart. */
        private String stage;
        /** True while queued or running. */
        private boolean active;
        /** A cancel was asked for; a running job stops at its next check. */
        private boolean cancelRequested;
        /** True once this job has saved a timetable that can be downloaded: its rough one, a better one, or the final one. */
        private boolean timetableAvailable;
        private UUID academicPeriodId;
        private String submittedAt;
        private String startedAt;
        private String finishedAt;
        private boolean webhookConfigured;

        /** Populated once the run finishes. */
        private Integer totalEvents;
        private Integer scheduledEvents;
        private Boolean feasible;
        /**
         * The timetable's score, lower is better and 0 is clash-free. While running, that of the best
         * timetable so far (the one a download returns once saved); once finished, the final one.
         */
        private TimetableScoreDTO score;
        private String stopReason;
        private String failureMessage;
        /** How each split=maybe section was planned this run; empty until the run starts solving. */
        private List<SplitDecisionDTO> splitDecisions;

        private String progressUrl;
        private String cancelUrl;
        /** The period's timetable as it is now; mid-run, the job's best so far. */
        private String downloadUrl;
    }
}
