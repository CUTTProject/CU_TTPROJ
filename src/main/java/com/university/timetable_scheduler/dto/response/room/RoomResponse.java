package com.university.timetable_scheduler.dto.response.room;

import java.util.UUID;

import com.university.timetable_scheduler.status.RoomEnum;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class RoomResponse {
    private UUID id;
    private String roomBuilding;
    private String roomNumber;
    private Integer roomCapacity;
    private RoomEnum.RoomType roomType;
    private RoomEnum.RoomStatus roomStatus;

    /**
     * True when the record is no longer live in the base: deleted, or replaced by a newer version
     * ({@code supersededById}). Only academic-period selections list such records.
     */
    private Boolean isDeleted;
    /** The newer version that replaced this record, if one did. */
    private UUID supersededById;
}
