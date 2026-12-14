package com.university.timetable_scheduler.repository;

import com.university.timetable_scheduler.entity.AcademicPeriodSelection;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface AcademicPeriodSelectionRepository extends TenantAwareRepository<AcademicPeriodSelection> {

    /** Ids of the records a period currently selects. */
    @Query("""
        SELECT s.recordId FROM AcademicPeriodSelection s
        WHERE s.academicPeriod.id = :periodId
          AND s.selectionType = :type
          AND (s.isDeleted IS NULL OR s.isDeleted = false)
    """)
    List<UUID> findSelectedIds(@Param("periodId") UUID periodId, @Param("type") SelectionType type);

    /** The live rows selecting any of {@code recordIds}, in one period. */
    @Query("""
        SELECT s FROM AcademicPeriodSelection s
        WHERE s.academicPeriod.id = :periodId
          AND s.selectionType = :type
          AND s.recordId IN :recordIds
          AND (s.isDeleted IS NULL OR s.isDeleted = false)
    """)
    List<AcademicPeriodSelection> findLiveRows(@Param("periodId") UUID periodId, @Param("type") SelectionType type,
                                               @Param("recordIds") Collection<UUID> recordIds);

    /** The live rows selecting any of {@code recordIds}, in every period of the school. */
    @Query("""
        SELECT s FROM AcademicPeriodSelection s
        WHERE s.school.id = :schoolId
          AND s.selectionType = :type
          AND s.recordId IN :recordIds
          AND (s.isDeleted IS NULL OR s.isDeleted = false)
    """)
    List<AcademicPeriodSelection> findLiveRowsInSchool(@Param("schoolId") UUID schoolId, @Param("type") SelectionType type,
                                                       @Param("recordIds") Collection<UUID> recordIds);

    /**
     * Records selected, now or before, by a period that has had a timetable generation. Such a record
     * may have shaped a timetable, so it is versioned rather than edited. Removed rows count too: a
     * record removed after a run was still part of it.
     */
    @Query("""
        SELECT DISTINCT s.recordId FROM AcademicPeriodSelection s
        WHERE s.school.id = :schoolId
          AND s.selectionType = :type
          AND s.academicPeriod.id IN (
              SELECT g.academicPeriod.id FROM TimetableGeneration g
              WHERE g.school.id = :schoolId AND (g.isDeleted IS NULL OR g.isDeleted = false))
    """)
    List<UUID> findUsedRecordIds(@Param("schoolId") UUID schoolId, @Param("type") SelectionType type);

    /** Periods of the school that have had at least one timetable generation. */
    @Query("""
        SELECT DISTINCT g.academicPeriod.id FROM TimetableGeneration g
        WHERE g.school.id = :schoolId AND (g.isDeleted IS NULL OR g.isDeleted = false)
    """)
    List<UUID> findGeneratedPeriodIds(@Param("schoolId") UUID schoolId);
}
