package com.university.timetable_scheduler.selection;

import com.university.timetable_scheduler.bulk.BulkValues;
import com.university.timetable_scheduler.entity.*;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import org.hibernate.Hibernate;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * What the selection and versioning code needs to know about each base record type. Entity and
 * field names here are JPQL names, so they must match the entity classes.
 */
public final class SelectionTypes {

    private SelectionTypes() {}

    /**
     * A base record of another type that points at this one, e.g. a lecturer's department. When a
     * record gets a new version, live referrers are repointed to it.
     */
    public record BaseRef(String entity, String field) {}

    /**
     * Period data that points at a base record, e.g. a section's pinned rooms.
     *
     * @param sectionPath   JPQL path from {@code e} to the section that places the row in a period
     * @param blocksRemoval whether the record must stay selected while this row points at it. Inputs
     *                      to generation block; its outputs (events' rooms and times) do not.
     */
    public record PeriodRef(String entity, String field, String sectionPath, boolean blocksRemoval) {

        /** JPQL restricting {@code e} to live rows of one period, bound to {@code :periodId}. */
        String periodFilter() {
            String live = "(e.isDeleted IS NULL OR e.isDeleted = false)";
            if (sectionPath.equals("e")) {
                return live + " AND e.sectionAcademicPeriod.id = :periodId";
            }
            return live + " AND " + sectionPath + ".sectionAcademicPeriod.id = :periodId"
                    + " AND (" + sectionPath + ".isDeleted IS NULL OR " + sectionPath + ".isDeleted = false)";
        }
    }

    public record Spec(SelectionType type, Class<? extends VersionedEntity> entityClass,
                       Function<VersionedEntity, String> naturalKey,
                       List<BaseRef> baseReferrers, List<PeriodRef> periodRefs) {

        public String entityName() {
            return entityClass.getSimpleName();
        }

        /** Null when the record has no key, so it never matches another. */
        public String keyOf(VersionedEntity record) {
            return naturalKey.apply(record);
        }
    }

    private static final Map<SelectionType, Spec> SPECS = new EnumMap<>(SelectionType.class);

    static {
        register(SelectionType.DEPARTMENT, Department.class,
                r -> key(((Department) r).getDepartmentCode()),
                List.of(new BaseRef("Lecturer", "lecturerDepartment"),
                        new BaseRef("Course", "courseDepartment"),
                        new BaseRef("Program", "programDepartment"),
                        new BaseRef("Student", "studentDepartment")),
                List.of());
        register(SelectionType.LECTURER, Lecturer.class,
                r -> key(((Lecturer) r).getLecturerStaffNumber()),
                List.of(new BaseRef("Department", "departmentHead"),
                        new BaseRef("Program", "programCoordinator")),
                List.of(new PeriodRef("SectionLecturer", "sectionLecturerLecturer", "e.sectionLecturerSection", true)));
        register(SelectionType.ROOM, Room.class,
                r -> {
                    Room room = (Room) r;
                    return room.getRoomNumber() == null ? null
                            : key(room.getRoomNumber()) + "|" + (room.getRoomBuilding() == null ? "" : key(room.getRoomBuilding()));
                },
                List.of(),
                List.of(new PeriodRef("SectionRoom", "sectionRoom", "e.sectionRoomSection", true),
                        new PeriodRef("Event", "eventRoom", "e.eventSection", false)));
        register(SelectionType.COURSE, Course.class,
                r -> key(((Course) r).getCourseCode()),
                List.of(new BaseRef("ProgramCourse", "programCourseCourse")),
                List.of(new PeriodRef("Section", "sectionCourse", "e", true)));
        register(SelectionType.PROGRAM, Program.class,
                r -> key(((Program) r).getProgramCode()),
                List.of(new BaseRef("ProgramCourse", "programCourseProgram"),
                        new BaseRef("Student", "studentProgram")),
                List.of());
        register(SelectionType.PROGRAM_COURSE, ProgramCourse.class,
                r -> {
                    ProgramCourse pc = (ProgramCourse) r;
                    if (pc.getProgramCourseProgram() == null || pc.getProgramCourseCourse() == null) return null;
                    String program = key(pc.getProgramCourseProgram().getProgramCode());
                    String course = key(pc.getProgramCourseCourse().getCourseCode());
                    return program == null || course == null ? null : program + "|" + course;
                },
                List.of(),
                List.of());
        register(SelectionType.STUDENT, Student.class,
                r -> key(((Student) r).getStudentMatriculationNumber()),
                List.of(),
                List.of(new PeriodRef("Enrollment", "enrollmentStudent", "e.enrollmentSection", true)));
        register(SelectionType.TIMESLOT, Timeslot.class,
                r -> {
                    Timeslot t = (Timeslot) r;
                    return t.getTimeslotDay() == null || t.getTimeslotStartTime() == null || t.getTimeslotEndTime() == null
                            ? null : t.getTimeslotDay() + "|" + t.getTimeslotStartTime() + "|" + t.getTimeslotEndTime();
                },
                List.of(),
                List.of(new PeriodRef("SectionTimeslot", "sectionTimeslotTimeslot", "e.sectionTimeslotSection", true),
                        new PeriodRef("Event", "eventTimeslot", "e.eventSection", false)));
        if (SPECS.size() != SelectionType.values().length) {
            throw new IllegalStateException("Every SelectionType needs a spec");
        }
    }

    private static void register(SelectionType type, Class<? extends VersionedEntity> entityClass,
                                 Function<VersionedEntity, String> naturalKey,
                                 List<BaseRef> baseReferrers, List<PeriodRef> periodRefs) {
        SPECS.put(type, new Spec(type, entityClass, naturalKey, baseReferrers, periodRefs));
    }

    private static String key(String raw) {
        return BulkValues.isBlank(raw) ? null : BulkValues.key(raw);
    }

    public static Spec spec(SelectionType type) {
        return SPECS.get(type);
    }

    public static Spec spec(VersionedEntity record) {
        Class<?> type = Hibernate.getClass(record);
        return SPECS.values().stream()
                .filter(s -> s.entityClass().equals(type))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Not a base record type: " + type.getSimpleName()));
    }

    public static List<Spec> all() {
        return Arrays.stream(SelectionType.values()).map(SPECS::get).toList();
    }
}
