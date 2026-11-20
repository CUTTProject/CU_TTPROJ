package com.university.timetable_scheduler.dto.response.timetable;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * How good a timetable is, as the solver measures it. Lower is better; 0 is a timetable with every
 * event placed and nothing clashing.
 *
 * @param score                  100 per unassigned event plus 10 per clashing pair of events. An
 *                               unplaced event outweighs any number of clashes a move might fix.
 * @param clashFree              true when the score is 0
 * @param unassignedEvents       events with no time
 * @param roomClashes            pairs booked into the same room at once
 * @param lecturerStudentClashes pairs sharing a lecturer or students at once
 */
@Schema(name = "TimetableScore", description = "Lower is better: 100 per unassigned event plus 10 per "
        + "clashing pair of events. 0 means every event is placed with no clash.")
public record TimetableScoreDTO(int score,
                                boolean clashFree,
                                int unassignedEvents,
                                int roomClashes,
                                int lecturerStudentClashes) {

    public static TimetableScoreDTO of(int score, int unassignedEvents, int roomClashes, int lecturerStudentClashes) {
        return new TimetableScoreDTO(score, score == 0, unassignedEvents, roomClashes, lecturerStudentClashes);
    }
}
