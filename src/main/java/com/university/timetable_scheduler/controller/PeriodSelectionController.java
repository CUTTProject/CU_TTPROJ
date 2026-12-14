package com.university.timetable_scheduler.controller;

import com.university.timetable_scheduler.dto.request.selection.PeriodSelectionRequest;
import com.university.timetable_scheduler.dto.response.course.ReadCourseResponse;
import com.university.timetable_scheduler.dto.response.department.ReadDepartmentResponse;
import com.university.timetable_scheduler.dto.response.lecturer.ReadLecturerResponse;
import com.university.timetable_scheduler.dto.response.program.ReadProgramResponse;
import com.university.timetable_scheduler.dto.response.programcourse.ReadProgramCourseResponse;
import com.university.timetable_scheduler.dto.response.room.ReadRoomResponse;
import com.university.timetable_scheduler.dto.response.selection.PeriodSelectionChangeResponse;
import com.university.timetable_scheduler.dto.response.selection.RefreshPeriodSelectionResponse;
import com.university.timetable_scheduler.dto.response.student.ReadStudentResponse;
import com.university.timetable_scheduler.dto.response.timeslot.ReadTimeslotResponse;
import com.university.timetable_scheduler.entity.Course;
import com.university.timetable_scheduler.entity.Department;
import com.university.timetable_scheduler.entity.Lecturer;
import com.university.timetable_scheduler.entity.Program;
import com.university.timetable_scheduler.entity.ProgramCourse;
import com.university.timetable_scheduler.entity.Room;
import com.university.timetable_scheduler.entity.Student;
import com.university.timetable_scheduler.entity.Timeslot;
import com.university.timetable_scheduler.mapper.CourseMapper;
import com.university.timetable_scheduler.mapper.DepartmentMapper;
import com.university.timetable_scheduler.mapper.LecturerMapper;
import com.university.timetable_scheduler.mapper.ProgramCourseMapper;
import com.university.timetable_scheduler.mapper.ProgramMapper;
import com.university.timetable_scheduler.mapper.RoomMapper;
import com.university.timetable_scheduler.mapper.StudentMapper;
import com.university.timetable_scheduler.mapper.TimeslotMapper;
import com.university.timetable_scheduler.selection.PeriodSelectionEndpoints;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Which base records each academic period uses. A new period starts with every live record in the
 * base; records are added back from the base or removed here, or selected by uploading into the
 * period (the bulk-upload endpoints' academicPeriodId). Timetable generation uses only what the
 * period selects.
 */
@RestController
@RequestMapping("/api")
@AllArgsConstructor
@Tag(name = "academic-period-selection", description = "Which base records (departments, lecturers, rooms, "
        + "courses, programmes, curriculum, students, timeslots) each academic period uses.")
public class PeriodSelectionController {

    private static final String ADD_NOTE = " A record that is a newer version of one the period selects, or has "
            + "the same key as one deleted from the base, takes its place, and the period's sections and enrollments "
            + "move to it.";
    private static final String REMOVE_NOTE = " A record stays selected while the period's sections, section "
            + "lecturers, rooms or timeslots, or enrollments use it; it is listed in skipped with the reason.";

    private final PeriodSelectionEndpoints endpoints;
    private final DepartmentMapper departmentMapper;
    private final LecturerMapper lecturerMapper;
    private final RoomMapper roomMapper;
    private final CourseMapper courseMapper;
    private final ProgramMapper programMapper;
    private final ProgramCourseMapper programCourseMapper;
    private final StudentMapper studentMapper;
    private final TimeslotMapper timeslotMapper;

    @Operation(summary = "Move an academic period to the newest version of every record it selects. Records are "
            + "versioned when edited after a generation used them; a period that generated keeps the old versions "
            + "until refreshed.")
    @PostMapping("/academic-periods/refresh-selection")
    public RefreshPeriodSelectionResponse refreshSelection(@RequestParam UUID academicPeriodId) {
        return endpoints.refresh(academicPeriodId);
    }

    // ── departments ──

    @Operation(summary = "The departments an academic period selects. Records deleted or replaced in the base since are "
            + "still listed while the period selects them, with isDeleted (and supersededById when replaced).")
    @GetMapping("/departments/period")
    public ReadDepartmentResponse selectedDepartments(@RequestParam UUID academicPeriodId) {
        return readDepartment(endpoints.selected(academicPeriodId, SelectionType.DEPARTMENT, Department.class));
    }

    @Operation(summary = "Live departments in the base that the academic period does not select: what can be added.")
    @GetMapping("/departments/period/available")
    public ReadDepartmentResponse availableDepartments(@RequestParam UUID academicPeriodId) {
        return readDepartment(endpoints.available(academicPeriodId, SelectionType.DEPARTMENT, Department.class));
    }

    @Operation(summary = "Add departments from the base to an academic period, by id." + ADD_NOTE)
    @PostMapping("/departments/period/add")
    public PeriodSelectionChangeResponse addDepartments(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.add(request, SelectionType.DEPARTMENT);
    }

    @Operation(summary = "Remove departments from an academic period, by id. The base is not changed." + REMOVE_NOTE)
    @PostMapping("/departments/period/remove")
    public PeriodSelectionChangeResponse removeDepartments(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.remove(request, SelectionType.DEPARTMENT);
    }

    private ReadDepartmentResponse readDepartment(List<Department> records) {
        ReadDepartmentResponse.Data data = new ReadDepartmentResponse.Data();
        data.setDepartments(departmentMapper.toResponseList(records));
        ReadDepartmentResponse response = new ReadDepartmentResponse();
        response.setData(data);
        return response;
    }
    // ── lecturers ──

    @Operation(summary = "The lecturers an academic period selects. Records deleted or replaced in the base since are "
            + "still listed while the period selects them, with isDeleted (and supersededById when replaced).")
    @GetMapping("/lecturers/period")
    public ReadLecturerResponse selectedLecturers(@RequestParam UUID academicPeriodId) {
        return readLecturer(endpoints.selected(academicPeriodId, SelectionType.LECTURER, Lecturer.class));
    }

    @Operation(summary = "Live lecturers in the base that the academic period does not select: what can be added.")
    @GetMapping("/lecturers/period/available")
    public ReadLecturerResponse availableLecturers(@RequestParam UUID academicPeriodId) {
        return readLecturer(endpoints.available(academicPeriodId, SelectionType.LECTURER, Lecturer.class));
    }

    @Operation(summary = "Add lecturers from the base to an academic period, by id." + ADD_NOTE)
    @PostMapping("/lecturers/period/add")
    public PeriodSelectionChangeResponse addLecturers(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.add(request, SelectionType.LECTURER);
    }

    @Operation(summary = "Remove lecturers from an academic period, by id. The base is not changed." + REMOVE_NOTE)
    @PostMapping("/lecturers/period/remove")
    public PeriodSelectionChangeResponse removeLecturers(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.remove(request, SelectionType.LECTURER);
    }

    private ReadLecturerResponse readLecturer(List<Lecturer> records) {
        ReadLecturerResponse.Data data = new ReadLecturerResponse.Data();
        data.setLecturers(lecturerMapper.toResponseList(records));
        ReadLecturerResponse response = new ReadLecturerResponse();
        response.setData(data);
        return response;
    }
    // ── rooms ──

    @Operation(summary = "The rooms an academic period selects. Records deleted or replaced in the base since are "
            + "still listed while the period selects them, with isDeleted (and supersededById when replaced).")
    @GetMapping("/rooms/period")
    public ReadRoomResponse selectedRooms(@RequestParam UUID academicPeriodId) {
        return readRoom(endpoints.selected(academicPeriodId, SelectionType.ROOM, Room.class));
    }

    @Operation(summary = "Live rooms in the base that the academic period does not select: what can be added.")
    @GetMapping("/rooms/period/available")
    public ReadRoomResponse availableRooms(@RequestParam UUID academicPeriodId) {
        return readRoom(endpoints.available(academicPeriodId, SelectionType.ROOM, Room.class));
    }

    @Operation(summary = "Add rooms from the base to an academic period, by id." + ADD_NOTE)
    @PostMapping("/rooms/period/add")
    public PeriodSelectionChangeResponse addRooms(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.add(request, SelectionType.ROOM);
    }

    @Operation(summary = "Remove rooms from an academic period, by id. The base is not changed." + REMOVE_NOTE)
    @PostMapping("/rooms/period/remove")
    public PeriodSelectionChangeResponse removeRooms(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.remove(request, SelectionType.ROOM);
    }

    private ReadRoomResponse readRoom(List<Room> records) {
        ReadRoomResponse.Data data = new ReadRoomResponse.Data();
        data.setRooms(roomMapper.toResponseList(records));
        ReadRoomResponse response = new ReadRoomResponse();
        response.setData(data);
        return response;
    }
    // ── courses ──

    @Operation(summary = "The courses an academic period selects. Records deleted or replaced in the base since are "
            + "still listed while the period selects them, with isDeleted (and supersededById when replaced).")
    @GetMapping("/courses/period")
    public ReadCourseResponse selectedCourses(@RequestParam UUID academicPeriodId) {
        return readCourse(endpoints.selected(academicPeriodId, SelectionType.COURSE, Course.class));
    }

    @Operation(summary = "Live courses in the base that the academic period does not select: what can be added.")
    @GetMapping("/courses/period/available")
    public ReadCourseResponse availableCourses(@RequestParam UUID academicPeriodId) {
        return readCourse(endpoints.available(academicPeriodId, SelectionType.COURSE, Course.class));
    }

    @Operation(summary = "Add courses from the base to an academic period, by id." + ADD_NOTE)
    @PostMapping("/courses/period/add")
    public PeriodSelectionChangeResponse addCourses(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.add(request, SelectionType.COURSE);
    }

    @Operation(summary = "Remove courses from an academic period, by id. The base is not changed." + REMOVE_NOTE)
    @PostMapping("/courses/period/remove")
    public PeriodSelectionChangeResponse removeCourses(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.remove(request, SelectionType.COURSE);
    }

    private ReadCourseResponse readCourse(List<Course> records) {
        ReadCourseResponse.Data data = new ReadCourseResponse.Data();
        data.setCourses(courseMapper.toResponseList(records));
        ReadCourseResponse response = new ReadCourseResponse();
        response.setData(data);
        return response;
    }
    // ── programmes ──

    @Operation(summary = "The programmes an academic period selects. Records deleted or replaced in the base since are "
            + "still listed while the period selects them, with isDeleted (and supersededById when replaced).")
    @GetMapping("/programs/period")
    public ReadProgramResponse selectedPrograms(@RequestParam UUID academicPeriodId) {
        return readProgram(endpoints.selected(academicPeriodId, SelectionType.PROGRAM, Program.class));
    }

    @Operation(summary = "Live programmes in the base that the academic period does not select: what can be added.")
    @GetMapping("/programs/period/available")
    public ReadProgramResponse availablePrograms(@RequestParam UUID academicPeriodId) {
        return readProgram(endpoints.available(academicPeriodId, SelectionType.PROGRAM, Program.class));
    }

    @Operation(summary = "Add programmes from the base to an academic period, by id." + ADD_NOTE)
    @PostMapping("/programs/period/add")
    public PeriodSelectionChangeResponse addPrograms(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.add(request, SelectionType.PROGRAM);
    }

    @Operation(summary = "Remove programmes from an academic period, by id. The base is not changed." + REMOVE_NOTE)
    @PostMapping("/programs/period/remove")
    public PeriodSelectionChangeResponse removePrograms(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.remove(request, SelectionType.PROGRAM);
    }

    private ReadProgramResponse readProgram(List<Program> records) {
        ReadProgramResponse.Data data = new ReadProgramResponse.Data();
        data.setPrograms(programMapper.toResponseList(records));
        ReadProgramResponse response = new ReadProgramResponse();
        response.setData(data);
        return response;
    }
    // ── curriculum entries ──

    @Operation(summary = "The curriculum entries an academic period selects. Records deleted or replaced in the base since are "
            + "still listed while the period selects them, with isDeleted (and supersededById when replaced).")
    @GetMapping("/program-courses/period")
    public ReadProgramCourseResponse selectedProgramCourses(@RequestParam UUID academicPeriodId) {
        return readProgramCourse(endpoints.selected(academicPeriodId, SelectionType.PROGRAM_COURSE, ProgramCourse.class));
    }

    @Operation(summary = "Live curriculum entries in the base that the academic period does not select: what can be added.")
    @GetMapping("/program-courses/period/available")
    public ReadProgramCourseResponse availableProgramCourses(@RequestParam UUID academicPeriodId) {
        return readProgramCourse(endpoints.available(academicPeriodId, SelectionType.PROGRAM_COURSE, ProgramCourse.class));
    }

    @Operation(summary = "Add curriculum entries from the base to an academic period, by id." + ADD_NOTE)
    @PostMapping("/program-courses/period/add")
    public PeriodSelectionChangeResponse addProgramCourses(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.add(request, SelectionType.PROGRAM_COURSE);
    }

    @Operation(summary = "Remove curriculum entries from an academic period, by id. The base is not changed." + REMOVE_NOTE)
    @PostMapping("/program-courses/period/remove")
    public PeriodSelectionChangeResponse removeProgramCourses(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.remove(request, SelectionType.PROGRAM_COURSE);
    }

    private ReadProgramCourseResponse readProgramCourse(List<ProgramCourse> records) {
        ReadProgramCourseResponse.Data data = new ReadProgramCourseResponse.Data();
        data.setProgramCourses(programCourseMapper.toResponseList(records));
        ReadProgramCourseResponse response = new ReadProgramCourseResponse();
        response.setData(data);
        return response;
    }
    // ── students ──

    @Operation(summary = "The students an academic period selects. Records deleted or replaced in the base since are "
            + "still listed while the period selects them, with isDeleted (and supersededById when replaced).")
    @GetMapping("/students/period")
    public ReadStudentResponse selectedStudents(@RequestParam UUID academicPeriodId) {
        return readStudent(endpoints.selected(academicPeriodId, SelectionType.STUDENT, Student.class));
    }

    @Operation(summary = "Live students in the base that the academic period does not select: what can be added.")
    @GetMapping("/students/period/available")
    public ReadStudentResponse availableStudents(@RequestParam UUID academicPeriodId) {
        return readStudent(endpoints.available(academicPeriodId, SelectionType.STUDENT, Student.class));
    }

    @Operation(summary = "Add students from the base to an academic period, by id." + ADD_NOTE)
    @PostMapping("/students/period/add")
    public PeriodSelectionChangeResponse addStudents(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.add(request, SelectionType.STUDENT);
    }

    @Operation(summary = "Remove students from an academic period, by id. The base is not changed." + REMOVE_NOTE)
    @PostMapping("/students/period/remove")
    public PeriodSelectionChangeResponse removeStudents(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.remove(request, SelectionType.STUDENT);
    }

    private ReadStudentResponse readStudent(List<Student> records) {
        ReadStudentResponse.Data data = new ReadStudentResponse.Data();
        data.setStudents(studentMapper.toResponseList(records));
        ReadStudentResponse response = new ReadStudentResponse();
        response.setData(data);
        return response;
    }
    // ── timeslots ──

    @Operation(summary = "The timeslots an academic period selects. Records deleted or replaced in the base since are "
            + "still listed while the period selects them, with isDeleted (and supersededById when replaced).")
    @GetMapping("/timeslots/period")
    public ReadTimeslotResponse selectedTimeslots(@RequestParam UUID academicPeriodId) {
        return readTimeslot(endpoints.selected(academicPeriodId, SelectionType.TIMESLOT, Timeslot.class));
    }

    @Operation(summary = "Live timeslots in the base that the academic period does not select: what can be added.")
    @GetMapping("/timeslots/period/available")
    public ReadTimeslotResponse availableTimeslots(@RequestParam UUID academicPeriodId) {
        return readTimeslot(endpoints.available(academicPeriodId, SelectionType.TIMESLOT, Timeslot.class));
    }

    @Operation(summary = "Add timeslots from the base to an academic period, by id." + ADD_NOTE)
    @PostMapping("/timeslots/period/add")
    public PeriodSelectionChangeResponse addTimeslots(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.add(request, SelectionType.TIMESLOT);
    }

    @Operation(summary = "Remove timeslots from an academic period, by id. The base is not changed." + REMOVE_NOTE)
    @PostMapping("/timeslots/period/remove")
    public PeriodSelectionChangeResponse removeTimeslots(@Valid @RequestBody PeriodSelectionRequest request) {
        return endpoints.remove(request, SelectionType.TIMESLOT);
    }

    private ReadTimeslotResponse readTimeslot(List<Timeslot> records) {
        ReadTimeslotResponse.Data data = new ReadTimeslotResponse.Data();
        data.setTimeslots(timeslotMapper.toResponseList(records));
        ReadTimeslotResponse response = new ReadTimeslotResponse();
        response.setData(data);
        return response;
    }
}
