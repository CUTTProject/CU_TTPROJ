package com.university.timetable_scheduler.service;

import com.university.timetable_scheduler.dto.request.room.*;
import com.university.timetable_scheduler.dto.response.bulk.BulkUploadResponse;
import com.university.timetable_scheduler.dto.response.room.*;
import java.util.UUID;
import org.springframework.web.multipart.MultipartFile;

public interface RoomService {

    CreateRoomResponse createRoom(CreateRoomRequest request);

    ReadRoomResponse readRoom(ReadRoomRequest request);

    UpdateRoomResponse updateRoom(UpdateRoomRequest request);

    DeleteRoomResponse deleteRoom(DeleteRoomRequest request);

    BulkUploadResponse bulkUploadRooms(MultipartFile file, UUID academicPeriodId, boolean replace, boolean dryRun);

    BulkUploadResponse bulkUploadRoomsArray(BulkUploadRoomArrayRequest request, UUID academicPeriodId, boolean replace, boolean dryRun);

}

