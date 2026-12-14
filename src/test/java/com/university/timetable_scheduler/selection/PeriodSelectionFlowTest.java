package com.university.timetable_scheduler.selection;

import com.university.timetable_scheduler.dto.request.academicperiod.CreateAcademicPeriodRequest;
import com.university.timetable_scheduler.dto.request.academicperiod.UpdateAcademicPeriodRequest;
import com.university.timetable_scheduler.dto.request.room.DeleteRoomRequest;
import com.university.timetable_scheduler.dto.request.room.UpdateRoomRequest;
import com.university.timetable_scheduler.dto.request.selection.PeriodSelectionRequest;
import com.university.timetable_scheduler.dto.response.bulk.BulkUploadResponse;
import com.university.timetable_scheduler.dto.response.selection.PeriodSelectionChangeResponse;
import com.university.timetable_scheduler.entity.*;
import com.university.timetable_scheduler.repository.*;
import com.university.timetable_scheduler.service.impl.*;
import com.university.timetable_scheduler.solver.CspModel;
import com.university.timetable_scheduler.status.AcademicPeriodEnum;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import com.university.timetable_scheduler.status.EventEnum;
import com.university.timetable_scheduler.status.JobEnum;
import com.university.timetable_scheduler.status.TimeslotEnum;
import com.university.timetable_scheduler.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Academic-period selections and base versioning, end to end against H2. Not {@code @Transactional},
 * for the same reason as BulkUploadFlowTest: services commit (and dry runs roll back) on their own.
 */
@SpringBootTest
class PeriodSelectionFlowTest {

    @Autowired private AcademicPeriodServiceImpl academicPeriodService;
    @Autowired private DepartmentServiceImpl departmentService;
    @Autowired private LecturerServiceImpl lecturerService;
    @Autowired private RoomServiceImpl roomService;
    @Autowired private CourseServiceImpl courseService;
    @Autowired private SectionServiceImpl sectionService;
    @Autowired private TimetableServiceImpl timetableService;
    @Autowired private PeriodSelectionEndpoints endpoints;
    @Autowired private PeriodSelectionService selectionService;
    @Autowired private PeriodSelectionBackfill backfill;

    @Autowired private SchoolRepository schoolRepository;
    @Autowired private AcademicPeriodRepository academicPeriodRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private LecturerRepository lecturerRepository;
    @Autowired private DepartmentRepository departmentRepository;
    @Autowired private SectionRepository sectionRepository;
    @Autowired private EventRepository eventRepository;
    @Autowired private TimetableGenerationRepository generationRepository;
    @Autowired private TransactionTemplate transactionTemplate;

    private School school;

    private static MockMultipartFile csv(String content) {
        return new MockMultipartFile("file", "upload.csv", "text/csv", content.getBytes(StandardCharsets.UTF_8));
    }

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
        s.setSchoolDayEndHour(LocalTime.of(12, 0));
        school = schoolRepository.save(s);
        TenantContext.setSchoolId(school.getId());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Fixtures
    // ─────────────────────────────────────────────────────────────────────────────

    private UUID createPeriod(String name) {
        CreateAcademicPeriodRequest request = new CreateAcademicPeriodRequest(name, "2026/2027", "First",
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(120));
        return academicPeriodService.createAcademicPeriod(request).getData().getAcademicPeriod().getId();
    }

    private void uploadRooms(String rows) {
        BulkUploadResponse response = roomService.bulkUploadRooms(
                csv("roomNumber,roomBuilding,roomCapacity,roomType\n" + rows), null, false, false);
        assertThat(response.getData().getErrors()).isEmpty();
    }

    private Room room(String number) {
        return roomRepository.findAllBySchool_Id(school.getId()).stream()
                .filter(r -> r.getRoomNumber().equals(number))
                .findFirst().orElseThrow();
    }

    private List<String> selectedRoomNumbers(UUID periodId) {
        return endpoints.selected(periodId, SelectionType.ROOM, Room.class).stream()
                .map(r -> r.getRoomNumber() + (Boolean.TRUE.equals(r.getIsDeleted()) ? "(old)" : "")
                        + ":" + r.getRoomCapacity())
                .sorted().toList();
    }

    /** Marks the period as having generated, which makes what it selects "used". */
    private void recordGeneration(UUID periodId) {
        transactionTemplate.executeWithoutResult(tx -> {
            TimetableGeneration generation = new TimetableGeneration();
            generation.setSchool(school);
            generation.setAcademicPeriod(academicPeriodRepository.findById(periodId).orElseThrow());
            generation.setJobId(UUID.randomUUID());
            generation.setGenerationStatus(JobEnum.JobStatus.SUCCEEDED);
            generation.setSubmittedAt(Instant.now());
            generation.setFinishedAt(Instant.now());
            generationRepository.save(generation);
        });
    }

    private void uploadMasterData() {
        departmentService.bulkUploadDepartments(csv("departmentCode,departmentName\nCSC,Computer Science\n"),
                null, false, false);
        lecturerService.bulkUploadLecturers(csv("""
                lecturerStaffNumber,lecturerFirstName,lecturerLastName,lecturerEmail,departmentCode
                STF1,Ada,Obi,ada@uni.test,CSC
                """), null, false, false);
        courseService.bulkUploadCourses(csv("""
                courseCode,courseName,courseUnit,courseLevel,departmentCode
                CSC101,Intro to Computing,3,100,CSC
                """), null, false, false);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Selection
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a new period starts with every base record; removing one leaves the base and generation without it")
    void newPeriodStartsWithTheBase() {
        uploadRooms("R1,Main,50,CLASS\nR2,Main,60,CLASS\nR3,Main,70,CLASS\n");
        UUID periodId = createPeriod("First");

        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:50", "R2:60", "R3:70");
        assertThat(endpoints.available(periodId, SelectionType.ROOM, Room.class)).isEmpty();

        PeriodSelectionChangeResponse removed = endpoints.remove(
                new PeriodSelectionRequest(periodId, List.of(room("R2").getId())), SelectionType.ROOM);
        assertThat(removed.getData().getRemoved()).isEqualTo(1);

        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:50", "R3:70");
        assertThat(endpoints.available(periodId, SelectionType.ROOM, Room.class))
                .extracting(Room::getRoomNumber).containsExactly("R2");
        assertThat(roomRepository.findAllBySchool_Id(school.getId())).hasSize(3);
        List<Room> domain = transactionTemplate.execute(tx ->
                selectionService.generationDomain(school.getId(), periodId, SelectionType.ROOM, Room.class));
        assertThat(domain).extracting(Room::getRoomNumber).containsExactlyInAnyOrder("R1", "R3");

        // Added back from the base.
        PeriodSelectionChangeResponse added = endpoints.add(
                new PeriodSelectionRequest(periodId, List.of(room("R2").getId(), UUID.randomUUID())), SelectionType.ROOM);
        assertThat(added.getData().getAdded()).isEqualTo(1);
        assertThat(added.getData().getSkipped()).hasSize(1);
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:50", "R2:60", "R3:70");
    }

    @Test
    @DisplayName("uploading into a period adds missing rooms to the base (union) and selects them; replace narrows the period")
    void uploadIntoPeriod() {
        uploadRooms("R1,Main,50,CLASS\nR2,Main,60,CLASS\n");
        UUID periodId = createPeriod("First");

        BulkUploadResponse upload = roomService.bulkUploadRooms(csv("""
                roomNumber,roomBuilding,roomCapacity,roomType
                R2,Main,60,CLASS
                R9,Annex,30,LAB
                """), periodId, false, false);
        assertThat(upload.getData().getCreated()).isEqualTo(1);
        assertThat(upload.getData().getPeriodSelection().getAdded()).isEqualTo(1);
        assertThat(upload.getData().getPeriodSelection().getAlreadySelected()).isEqualTo(1);
        assertThat(roomRepository.findAllBySchool_Id(school.getId())).hasSize(3);
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:50", "R2:60", "R9:30");

        // A rejected row means the file is not a full list: replace is refused, nothing removed.
        BulkUploadResponse partial = roomService.bulkUploadRooms(csv("""
                roomNumber,roomBuilding,roomCapacity,roomType
                R9,Annex,30,LAB
                R5,Annex,30,NOT_A_TYPE
                """), periodId, true, false);
        assertThat(partial.getData().getSkipped()).isEqualTo(1);
        assertThat(partial.getData().getPeriodSelection().getRemoved()).isZero();
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:50", "R2:60", "R9:30");

        BulkUploadResponse replace = roomService.bulkUploadRooms(csv("""
                roomNumber,roomBuilding,roomCapacity,roomType
                R9,Annex,30,LAB
                """), periodId, true, false);
        assertThat(replace.getData().getPeriodSelection().getRemoved()).isEqualTo(2);
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R9:30");
        assertThat(roomRepository.findAllBySchool_Id(school.getId())).hasSize(3);

        // A dry run changes neither the base nor the period.
        roomService.bulkUploadRooms(csv("roomNumber,roomBuilding,roomCapacity,roomType\nR7,Annex,10,LAB\n"),
                periodId, true, true);
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R9:30");
        assertThat(roomRepository.findAllBySchool_Id(school.getId())).hasSize(3);
    }

    @Test
    @DisplayName("a section's rooms, lecturers and course are selected automatically and cannot be removed while in use")
    void sectionsKeepWhatTheyUseSelected() {
        uploadMasterData();
        uploadRooms("R1,Main,50,CLASS\nR2,Main,60,CLASS\n");
        UUID periodId = createPeriod("First");
        endpoints.remove(new PeriodSelectionRequest(periodId, List.of(room("R2").getId())), SelectionType.ROOM);
        UUID lecturerId = lecturerRepository.findAllBySchool_Id(school.getId()).get(0).getId();
        endpoints.remove(new PeriodSelectionRequest(periodId, List.of(lecturerId)), SelectionType.LECTURER);

        BulkUploadResponse sections = sectionService.bulkUploadSections(csv("""
                courseCode,sectionName,sectionEnrollmentSize,lecturerStaffNumbers,sectionDurationMinutes,eventType,rooms
                CSC101,A,40,STF1,60,CLASS,R2
                """), periodId, false);
        assertThat(sections.getData().getErrors()).isEmpty();

        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:50", "R2:60");
        assertThat(selectionService.selectedIds(periodId, SelectionType.LECTURER)).containsExactly(lecturerId);

        PeriodSelectionChangeResponse blocked = endpoints.remove(
                new PeriodSelectionRequest(periodId, List.of(room("R2").getId(), room("R1").getId())), SelectionType.ROOM);
        assertThat(blocked.getData().getRemoved()).isEqualTo(1);
        assertThat(blocked.getData().getSkipped()).singleElement()
                .satisfies(s -> assertThat(s.getReason()).contains("restricted to this room"));
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R2:60");
    }

    @Test
    @DisplayName("deleting a record from the base leaves periods selecting it; re-uploading the same key replaces it")
    void deletingFromBaseKeepsPeriods() {
        uploadRooms("R1,Main,50,CLASS\n");
        UUID periodId = createPeriod("First");
        roomService.deleteRoom(new DeleteRoomRequest(room("R1").getId()));

        assertThat(roomRepository.findAllBySchool_Id(school.getId())).isEmpty();
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1(old):50");

        roomService.bulkUploadRooms(csv("roomNumber,roomBuilding,roomCapacity,roomType\nR1,Main,55,CLASS\n"),
                periodId, false, false);
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:55");
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Versioning
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a record no generation has used is updated in place")
    void unusedRecordUpdatesInPlace() {
        uploadRooms("R1,Main,50,CLASS\n");
        UUID periodId = createPeriod("First");
        UUID id = room("R1").getId();

        uploadRooms("R1,Main,80,CLASS\n");

        assertThat(room("R1").getId()).isEqualTo(id);
        assertThat(room("R1").getRoomCapacity()).isEqualTo(80);
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:80");
    }

    @Test
    @DisplayName("a used record is versioned: the generated period keeps it, others move to the new one, refresh catches up")
    void usedRecordIsVersioned() {
        uploadRooms("R1,Main,50,CLASS\n");
        UUID generated = createPeriod("Generated");
        UUID upcoming = createPeriod("Upcoming");
        UUID oldId = room("R1").getId();
        recordGeneration(generated);

        UpdateRoomRequest update = new UpdateRoomRequest();
        update.setId(oldId);
        update.setRoomCapacity(90);
        roomService.updateRoom(update);

        Room current = room("R1");
        assertThat(current.getId()).isNotEqualTo(oldId);
        assertThat(current.getRoomCapacity()).isEqualTo(90);
        assertThat(roomRepository.findAllBySchool_Id(school.getId())).hasSize(1);
        Room old = roomRepository.findById(oldId).orElseThrow();
        assertThat(old.getIsDeleted()).isTrue();
        assertThat(old.getSupersededById()).isEqualTo(current.getId());
        assertThat(old.getRoomCapacity()).isEqualTo(50);

        assertThat(selectedRoomNumbers(generated)).containsExactly("R1(old):50");
        assertThat(selectedRoomNumbers(upcoming)).containsExactly("R1:90");

        // An unchanged re-upload versions nothing.
        uploadRooms("R1,Main,90,CLASS\n");
        assertThat(room("R1").getId()).isEqualTo(current.getId());

        // Creating "Upcoming" archived "Generated", which is read-only until reopened.
        UpdateAcademicPeriodRequest reopen = new UpdateAcademicPeriodRequest();
        reopen.setId(generated);
        reopen.setAcademicPeriodStatus(AcademicPeriodEnum.AcademicPeriodStatus.ACTIVE);
        academicPeriodService.updateAcademicPeriod(reopen);
        assertThat(endpoints.refresh(generated).getData().getMovedToNewestVersion()).containsEntry(SelectionType.ROOM, 1);
        assertThat(selectedRoomNumbers(generated)).containsExactly("R1:90");
    }

    @Test
    @DisplayName("uploading into a generated period moves that period to the new version")
    void uploadIntoGeneratedPeriodMovesIt() {
        uploadRooms("R1,Main,50,CLASS\n");
        UUID first = createPeriod("First");
        UUID second = createPeriod("Second");
        recordGeneration(first);
        recordGeneration(second);

        roomService.bulkUploadRooms(csv("roomNumber,roomBuilding,roomCapacity,roomType\nR1,Main,75,CLASS\n"),
                second, false, false);

        assertThat(selectedRoomNumbers(second)).containsExactly("R1:75");
        assertThat(selectedRoomNumbers(first)).containsExactly("R1(old):50");
    }

    @Test
    @DisplayName("versioning a used department repoints its lecturers in place rather than versioning them too")
    void referrersAreRepointedNotVersioned() {
        uploadMasterData();
        UUID periodId = createPeriod("First");
        recordGeneration(periodId);
        UUID lecturerId = lecturerRepository.findAllBySchool_Id(school.getId()).get(0).getId();
        UUID oldDepartment = departmentRepository.findAllBySchool_Id(school.getId()).get(0).getId();

        departmentService.bulkUploadDepartments(csv("departmentCode,departmentName\nCSC,Computing\n"),
                null, false, false);

        Department current = departmentRepository.findAllBySchool_Id(school.getId()).get(0);
        assertThat(current.getId()).isNotEqualTo(oldDepartment);
        transactionTemplate.executeWithoutResult(tx -> {
            Lecturer lecturer = lecturerRepository.findById(lecturerId).orElseThrow();
            assertThat(lecturer.getIsDeleted()).isFalse();
            assertThat(lecturer.getLecturerDepartment().getId()).isEqualTo(current.getId());
        });
        assertThat(selectionService.selectedIds(periodId, SelectionType.DEPARTMENT)).containsExactly(oldDepartment);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Timeslots
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("a removed default timeslot stays free when the next run changes the slot length")
    void removedTimesSurviveGridChanges() {
        uploadMasterData();
        uploadRooms("R1,Main,50,CLASS\n");
        UUID periodId = createPeriod("First");

        // First run: hour-long default slots, all selected.
        transactionTemplate.executeWithoutResult(tx -> timetableService.prepareTimeslots(school.getId(), periodId));
        List<Timeslot> hourSlots = endpoints.selected(periodId, SelectionType.TIMESLOT, Timeslot.class);
        assertThat(hourSlots).hasSize(5 * 4);
        Timeslot mondayEight = hourSlots.stream()
                .filter(t -> t.getTimeslotDay() == TimeslotEnum.TimeslotDay.MONDAY
                        && t.getTimeslotStartTime().equals(LocalTime.of(8, 0)))
                .findFirst().orElseThrow();
        endpoints.remove(new PeriodSelectionRequest(periodId, List.of(mondayEight.getId())), SelectionType.TIMESLOT);

        // A 30-minute event halves the grid on the next run.
        transactionTemplate.executeWithoutResult(tx -> {
            Section section = new Section();
            section.setSchool(school);
            section.setSectionName("A");
            section.setSectionAcademicPeriod(academicPeriodRepository.findById(periodId).orElseThrow());
            section = sectionRepository.save(section);
            Event event = new Event();
            event.setSchool(school);
            event.setEventSection(section);
            event.setEventType(EventEnum.EventType.CLASS);
            event.setEventDuration(Duration.ofMinutes(30));
            eventRepository.save(event);
        });
        transactionTemplate.executeWithoutResult(tx -> timetableService.prepareTimeslots(school.getId(), periodId));

        List<Timeslot> halfHours = endpoints.selected(periodId, SelectionType.TIMESLOT, Timeslot.class);
        assertThat(halfHours).allSatisfy(t -> assertThat(t.getTimeslotDuration()).isEqualTo(Duration.ofMinutes(30)));
        assertThat(halfHours).hasSize(5 * 8 - 2);
        assertThat(halfHours).noneMatch(t -> t.getTimeslotDay() == TimeslotEnum.TimeslotDay.MONDAY
                && t.getTimeslotStartTime().isBefore(LocalTime.of(9, 0)));
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Generation and existing periods
    // ─────────────────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the solver model holds only the rooms and timeslots the period selects")
    void generationUsesOnlyTheSelection() {
        uploadMasterData();
        uploadRooms("R1,Main,50,CLASS\nR2,Main,60,CLASS\nR3,Main,70,CLASS\n");
        UUID periodId = createPeriod("First");
        endpoints.remove(new PeriodSelectionRequest(periodId, List.of(room("R3").getId())), SelectionType.ROOM);
        sectionService.bulkUploadSections(csv("""
                courseCode,sectionName,sectionEnrollmentSize,lecturerStaffNumbers,sectionDurationMinutes,eventType
                CSC101,A,40,STF1,60,CLASS
                """), periodId, false);

        transactionTemplate.executeWithoutResult(tx -> timetableService.prepareEvents(school.getId(), periodId));
        transactionTemplate.executeWithoutResult(tx -> timetableService.prepareTimeslots(school.getId(), periodId));
        CspModel model = timetableService.buildModel(school.getId(), periodId).orElseThrow();

        assertThat(model.rooms()).extracting(Room::getRoomNumber).containsExactlyInAnyOrder("R1", "R2");
        assertThat(model.slots()).hasSize(5 * 4);
    }

    @Test
    @DisplayName("at startup, a period from before selections gets every live record and whatever its data uses")
    void backfillGivesExistingPeriodsASelection() {
        uploadRooms("R1,Main,50,CLASS\nR2,Main,60,CLASS\n");
        AcademicPeriod legacy = new AcademicPeriod();
        legacy.setSchool(school);
        legacy.setAcademicPeriodName("Legacy");
        UUID periodId = academicPeriodRepository.save(legacy).getId();
        roomService.deleteRoom(new DeleteRoomRequest(room("R2").getId()));
        assertThat(selectionService.selectedIds(periodId, SelectionType.ROOM)).isEmpty();

        backfill.run(null);

        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:50");
        assertThat(academicPeriodRepository.findById(periodId).orElseThrow().getSelectionInitialized()).isTrue();
        backfill.run(null);  // idempotent
        assertThat(selectedRoomNumbers(periodId)).containsExactly("R1:50");
    }
}
