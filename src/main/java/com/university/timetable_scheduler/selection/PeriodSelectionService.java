package com.university.timetable_scheduler.selection;

import com.university.timetable_scheduler.entity.AcademicPeriod;
import com.university.timetable_scheduler.entity.AcademicPeriodSelection;
import com.university.timetable_scheduler.entity.BaseEntity;
import com.university.timetable_scheduler.entity.VersionedEntity;
import com.university.timetable_scheduler.repository.AcademicPeriodSelectionRepository;
import com.university.timetable_scheduler.selection.SelectionTypes.PeriodRef;
import com.university.timetable_scheduler.selection.SelectionTypes.Spec;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which base records each academic period selects, and the rules that keep that consistent.
 *
 * <ul>
 *   <li>A new period starts with every live base record; records are then removed from it.</li>
 *   <li>A record stays selected while the period's sections, section lecturers, section rooms,
 *       section timeslots or enrollments point at it, and is added when they start to.</li>
 *   <li>A period selects at most one version of a record. Adding a newer version, or a record with
 *       the same natural key as one deleted from the base, takes the older one's place, and the
 *       period's data is repointed to it.</li>
 *   <li>Deleting a record from the base leaves the periods that select it unchanged.</li>
 * </ul>
 *
 * <p>Every method takes the period rather than reading the tenant, so startup code can use it. All
 * writes need a surrounding transaction.
 */
@Service
@RequiredArgsConstructor
public class PeriodSelectionService {

    /** IN-list size: well under every supported database's parameter limit. */
    private static final int CHUNK = 500;

    private static final Map<String, String> BLOCK_REASONS = Map.of(
            "Section", "A section of this academic period is for this course",
            "SectionLecturer", "A section of this academic period is taught by this lecturer",
            "SectionRoom", "A section of this academic period is restricted to this room",
            "SectionTimeslot", "A section of this academic period is fixed to this timeslot",
            "Enrollment", "This student is enrolled in a section of this academic period");

    private static final Map<String, Field> FIELDS = new ConcurrentHashMap<>();

    private final EntityManager entityManager;
    private final AcademicPeriodSelectionRepository selectionRepository;

    public record AddResult(int added, int alreadySelected, int replacedOlderVersions, List<Skipped> skipped) {}

    public record RemoveResult(int removed, int notSelected, List<Skipped> skipped) {}

    /** A record that was not added or removed, and why. */
    public record Skipped(UUID id, String reason) {}

    // ─────────────────────────────────────────────────────────────────────────────
    // Reading
    // ─────────────────────────────────────────────────────────────────────────────

    public Set<UUID> selectedIds(UUID periodId, SelectionType type) {
        return new HashSet<>(selectionRepository.findSelectedIds(periodId, type));
    }

    /** The records a period selects, including ones since deleted or replaced in the base. */
    public <T extends VersionedEntity> List<T> records(UUID periodId, SelectionType type, Class<T> entityClass) {
        return entityManager.createQuery("SELECT e FROM " + SelectionTypes.spec(type).entityName() + " e"
                        + " WHERE e.id IN (" + SELECTED_IDS + ")", entityClass)
                .setParameter("periodId", periodId)
                .setParameter("type", type)
                .getResultList();
    }

    /**
     * What timetable generation may use for the period: its selection, or every live record of the
     * school for a period not yet given one (generation then behaves as it did before selections).
     */
    public <T extends VersionedEntity> List<T> generationDomain(UUID schoolId, UUID periodId, SelectionType type,
                                                                Class<T> entityClass) {
        AcademicPeriod period = periodId == null ? null : entityManager.find(AcademicPeriod.class, periodId);
        if (period != null && Boolean.TRUE.equals(period.getSelectionInitialized())) {
            return records(periodId, type, entityClass);
        }
        return entityManager.createQuery("SELECT e FROM " + SelectionTypes.spec(type).entityName() + " e"
                        + " WHERE e.school.id = :schoolId AND (e.isDeleted IS NULL OR e.isDeleted = false)", entityClass)
                .setParameter("schoolId", schoolId)
                .getResultList();
    }

    /** Every record the period has ever selected, including ones since removed from it. */
    public <T extends VersionedEntity> List<T> everSelected(UUID periodId, SelectionType type, Class<T> entityClass) {
        return entityManager.createQuery("SELECT e FROM " + SelectionTypes.spec(type).entityName() + " e"
                        + " WHERE e.id IN (SELECT s.recordId FROM AcademicPeriodSelection s"
                        + " WHERE s.academicPeriod.id = :periodId AND s.selectionType = :type)", entityClass)
                .setParameter("periodId", periodId)
                .setParameter("type", type)
                .getResultList();
    }

    /** Live base records the period does not select: what "add from base" can offer. */
    public <T extends VersionedEntity> List<T> available(AcademicPeriod period, SelectionType type, Class<T> entityClass) {
        return entityManager.createQuery("SELECT e FROM " + SelectionTypes.spec(type).entityName() + " e"
                        + " WHERE e.school.id = :schoolId AND (e.isDeleted IS NULL OR e.isDeleted = false)"
                        + " AND e.id NOT IN (" + SELECTED_IDS + ")", entityClass)
                .setParameter("schoolId", period.getSchool().getId())
                .setParameter("periodId", period.getId())
                .setParameter("type", type)
                .getResultList();
    }

    /** Ids of records selected, now or before, by a period with a timetable generation. */
    public Set<UUID> usedIds(UUID schoolId, SelectionType type) {
        return new HashSet<>(selectionRepository.findUsedRecordIds(schoolId, type));
    }

    public Set<UUID> generatedPeriodIds(UUID schoolId) {
        return new HashSet<>(selectionRepository.findGeneratedPeriodIds(schoolId));
    }

    private static final String SELECTED_IDS = "SELECT s.recordId FROM AcademicPeriodSelection s"
            + " WHERE s.academicPeriod.id = :periodId AND s.selectionType = :type"
            + " AND (s.isDeleted IS NULL OR s.isDeleted = false)";

    // ─────────────────────────────────────────────────────────────────────────────
    // Starting selection
    // ─────────────────────────────────────────────────────────────────────────────

    /** Gives a period its starting selection if it has none yet. {@code period} must be managed. */
    public void ensureInitialized(AcademicPeriod period) {
        if (!Boolean.TRUE.equals(period.getSelectionInitialized())) {
            initialize(period);
        }
    }

    /**
     * Selects every live base record, then whatever the period's data points at (on a period that
     * predates selections, that may include records since deleted).
     *
     * @return rows added
     */
    public int initialize(AcademicPeriod period) {
        int added = 0;
        for (Spec spec : SelectionTypes.all()) {
            List<UUID> live = entityManager.createQuery("SELECT e.id FROM " + spec.entityName() + " e"
                            + " WHERE e.school.id = :schoolId AND (e.isDeleted IS NULL OR e.isDeleted = false)", UUID.class)
                    .setParameter("schoolId", period.getSchool().getId())
                    .getResultList();
            Set<UUID> selected = selectedIds(period.getId(), spec.type());
            for (UUID id : live) {
                if (selected.add(id)) {
                    insertRow(period, spec.type(), id);
                    added++;
                }
            }
        }
        includeReferenced(period);
        period.setSelectionInitialized(true);
        return added;
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Adding
    // ─────────────────────────────────────────────────────────────────────────────

    /** "Add from base": only live base records of the school can be added this way. */
    public AddResult addIds(AcademicPeriod period, SelectionType type, Collection<UUID> ids) {
        Spec spec = SelectionTypes.spec(type);
        Map<UUID, VersionedEntity> found = new HashMap<>();
        for (List<UUID> chunk : chunks(new LinkedHashSet<>(ids))) {
            entityManager.createQuery("SELECT e FROM " + spec.entityName() + " e WHERE e.id IN :ids"
                            + " AND e.school.id = :schoolId AND (e.isDeleted IS NULL OR e.isDeleted = false)", VersionedEntity.class)
                    .setParameter("ids", chunk)
                    .setParameter("schoolId", period.getSchool().getId())
                    .getResultList()
                    .forEach(r -> found.put(r.getId(), r));
        }
        List<Skipped> skipped = new ArrayList<>();
        List<VersionedEntity> records = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(ids)) {
            VersionedEntity record = found.get(id);
            if (record == null) {
                skipped.add(new Skipped(id, "No live " + spec.entityName().toLowerCase(Locale.ROOT)
                        + " in the base has this id"));
            } else {
                records.add(record);
            }
        }
        AddResult result = addRecords(period, type, records);
        return new AddResult(result.added(), result.alreadySelected(), result.replacedOlderVersions(), skipped);
    }

    /**
     * Selects {@code records}. A record replaces an older version of itself the period selects, or a
     * record deleted from the base with the same natural key; the period's data moves to it.
     */
    public AddResult addRecords(AcademicPeriod period, SelectionType type, Collection<? extends VersionedEntity> records) {
        Spec spec = SelectionTypes.spec(type);
        Set<UUID> selected = selectedIds(period.getId(), type);

        // What an incoming record may replace: selected records that are no longer live.
        Map<UUID, UUID> successors = successors(period.getSchool().getId(), spec);
        Map<UUID, UUID> olderByHead = new HashMap<>();
        Map<String, UUID> deletedByKey = new HashMap<>();
        for (VersionedEntity old : selectedDeleted(period.getId(), spec)) {
            if (old.getSupersededById() != null) {
                olderByHead.putIfAbsent(head(old.getId(), successors), old.getId());
            } else {
                String key = spec.keyOf(old);
                if (key != null) deletedByKey.putIfAbsent(key, old.getId());
            }
        }

        Map<UUID, UUID> switches = new LinkedHashMap<>();
        int added = 0;
        int already = 0;
        for (VersionedEntity record : records) {
            if (selected.contains(record.getId())) {
                already++;
                continue;
            }
            UUID older = olderByHead.remove(record.getId());
            if (older == null && !Boolean.TRUE.equals(record.getIsDeleted())) {
                String key = spec.keyOf(record);
                if (key != null) older = deletedByKey.remove(key);
            }
            if (older != null) {
                switches.put(older, record.getId());
            } else {
                insertRow(period, type, record.getId());
                added++;
            }
            selected.add(record.getId());
        }
        switchVersions(period, type, switches);
        return new AddResult(added, already, switches.size(), List.of());
    }

    /** Selects whatever the period's data points at that it does not yet select. */
    public void includeReferenced(AcademicPeriod period) {
        for (Spec spec : SelectionTypes.all()) {
            Set<UUID> referenced = blockingReferences(period.getId(), spec).keySet();
            if (referenced.isEmpty()) continue;
            Set<UUID> missing = new HashSet<>(referenced);
            missing.removeAll(selectedIds(period.getId(), spec.type()));
            if (missing.isEmpty()) continue;
            List<VersionedEntity> records = new ArrayList<>();
            for (List<UUID> chunk : chunks(missing)) {
                records.addAll(entityManager.createQuery("SELECT e FROM " + spec.entityName() + " e WHERE e.id IN :ids",
                                VersionedEntity.class)
                        .setParameter("ids", chunk)
                        .getResultList());
            }
            addRecords(period, spec.type(), records);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Removing
    // ─────────────────────────────────────────────────────────────────────────────

    /** Removes records from the period, except those its sections or enrollments still point at. */
    public RemoveResult remove(AcademicPeriod period, SelectionType type, Collection<UUID> ids) {
        Spec spec = SelectionTypes.spec(type);
        Map<UUID, String> blockedBy = blockingReferences(period.getId(), spec);
        Map<UUID, List<AcademicPeriodSelection>> rows = new HashMap<>();
        for (List<UUID> chunk : chunks(new LinkedHashSet<>(ids))) {
            selectionRepository.findLiveRows(period.getId(), type, chunk)
                    .forEach(row -> rows.computeIfAbsent(row.getRecordId(), k -> new ArrayList<>()).add(row));
        }
        int removed = 0;
        int notSelected = 0;
        List<Skipped> skipped = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(ids)) {
            List<AcademicPeriodSelection> live = rows.get(id);
            if (live == null) {
                notSelected++;
            } else if (blockedBy.containsKey(id)) {
                skipped.add(new Skipped(id, BLOCK_REASONS.getOrDefault(blockedBy.get(id),
                        "This academic period's data still uses this record")));
            } else {
                live.forEach(row -> row.setIsDeleted(true));
                removed++;
            }
        }
        return new RemoveResult(removed, notSelected, skipped);
    }

    /** Removes every selected record of the type not in {@code keep}, subject to the same blocking. */
    public RemoveResult retainOnly(AcademicPeriod period, SelectionType type, Set<UUID> keep) {
        Set<UUID> toRemove = selectedIds(period.getId(), type);
        toRemove.removeAll(keep);
        return remove(period, type, toRemove);
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Versions
    // ─────────────────────────────────────────────────────────────────────────────

    /**
     * After records got new versions: periods that selected an old version and have no generation,
     * plus {@code uploadPeriodId}, move to the new one. Periods that generated keep the old version,
     * so their timetables can still be explained.
     */
    public void onNewVersions(UUID schoolId, SelectionType type, Map<UUID, UUID> oldToNew,
                              UUID uploadPeriodId, Set<UUID> generatedPeriodIds) {
        Map<UUID, AcademicPeriod> periods = new HashMap<>();
        Map<UUID, Map<UUID, UUID>> switchesByPeriod = new HashMap<>();
        for (List<UUID> chunk : chunks(oldToNew.keySet())) {
            for (AcademicPeriodSelection row : selectionRepository.findLiveRowsInSchool(schoolId, type, chunk)) {
                UUID periodId = row.getAcademicPeriod().getId();
                if (periodId.equals(uploadPeriodId) || !generatedPeriodIds.contains(periodId)) {
                    periods.put(periodId, row.getAcademicPeriod());
                    switchesByPeriod.computeIfAbsent(periodId, k -> new LinkedHashMap<>())
                            .put(row.getRecordId(), oldToNew.get(row.getRecordId()));
                }
            }
        }
        switchesByPeriod.forEach((periodId, switches) -> switchVersions(periods.get(periodId), type, switches));
    }

    /**
     * Moves the period from each old record to its newest version.
     *
     * @return records moved, per type
     */
    public Map<SelectionType, Integer> refresh(AcademicPeriod period) {
        Map<SelectionType, Integer> moved = new EnumMap<>(SelectionType.class);
        for (Spec spec : SelectionTypes.all()) {
            Map<UUID, UUID> successors = successors(period.getSchool().getId(), spec);
            Map<UUID, UUID> switches = new LinkedHashMap<>();
            for (UUID id : selectedIds(period.getId(), spec.type())) {
                UUID newest = head(id, successors);
                if (!newest.equals(id)) switches.put(id, newest);
            }
            switchVersions(period, spec.type(), switches);
            moved.put(spec.type(), switches.size());
        }
        return moved;
    }

    /**
     * Replaces each old record with its new one in the period's selection, and points the period's
     * sections, enrollments and events at the new one.
     */
    void switchVersions(AcademicPeriod period, SelectionType type, Map<UUID, UUID> oldToNew) {
        if (oldToNew.isEmpty()) return;
        Spec spec = SelectionTypes.spec(type);
        for (List<UUID> chunk : chunks(oldToNew.keySet())) {
            selectionRepository.findLiveRows(period.getId(), type, chunk).forEach(row -> row.setIsDeleted(true));
        }
        Set<UUID> selected = selectedIds(period.getId(), type);
        for (UUID newId : new LinkedHashSet<>(oldToNew.values())) {
            if (selected.add(newId)) insertRow(period, type, newId);
        }
        for (PeriodRef ref : spec.periodRefs()) {
            for (List<UUID> chunk : chunks(oldToNew.keySet())) {
                List<?> rows = entityManager.createQuery("SELECT e FROM " + ref.entity() + " e"
                                + " WHERE e." + ref.field() + ".id IN :ids AND " + ref.periodFilter())
                        .setParameter("ids", chunk)
                        .setParameter("periodId", period.getId())
                        .getResultList();
                for (Object row : rows) {
                    UUID oldId = ((BaseEntity) readField(row, ref.field())).getId();
                    writeField(row, ref.field(), entityManager.getReference(spec.entityClass(), oldToNew.get(oldId)));
                }
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────────────

    /** Record id → the reference that requires it, for records the period's inputs point at. */
    private Map<UUID, String> blockingReferences(UUID periodId, Spec spec) {
        Map<UUID, String> found = new HashMap<>();
        for (PeriodRef ref : spec.periodRefs()) {
            if (!ref.blocksRemoval()) continue;
            entityManager.createQuery("SELECT DISTINCT e." + ref.field() + ".id FROM " + ref.entity() + " e"
                            + " WHERE e." + ref.field() + " IS NOT NULL AND " + ref.periodFilter(), UUID.class)
                    .setParameter("periodId", periodId)
                    .getResultList()
                    .forEach(id -> found.putIfAbsent(id, ref.entity()));
        }
        return found;
    }

    private List<VersionedEntity> selectedDeleted(UUID periodId, Spec spec) {
        return entityManager.createQuery("SELECT e FROM " + spec.entityName() + " e"
                        + " WHERE e.isDeleted = true AND e.id IN (" + SELECTED_IDS + ")", VersionedEntity.class)
                .setParameter("periodId", periodId)
                .setParameter("type", spec.type())
                .getResultList();
    }

    /** Old id → the id that replaced it, for every replaced record of the type in the school. */
    private Map<UUID, UUID> successors(UUID schoolId, Spec spec) {
        Map<UUID, UUID> successors = new HashMap<>();
        entityManager.createQuery("SELECT e.id, e.supersededById FROM " + spec.entityName() + " e"
                        + " WHERE e.school.id = :schoolId AND e.supersededById IS NOT NULL", Object[].class)
                .setParameter("schoolId", schoolId)
                .getResultList()
                .forEach(row -> successors.put((UUID) row[0], (UUID) row[1]));
        return successors;
    }

    /** The newest version of {@code id}: follows the chain of replacements to its end. */
    static UUID head(UUID id, Map<UUID, UUID> successors) {
        UUID current = id;
        for (int i = 0; i < 10_000; i++) {  // a cycle is impossible, but must not hang a request
            UUID next = successors.get(current);
            if (next == null) return current;
            current = next;
        }
        return current;
    }

    private void insertRow(AcademicPeriod period, SelectionType type, UUID recordId) {
        AcademicPeriodSelection row = new AcademicPeriodSelection();
        row.setSchool(period.getSchool());
        row.setAcademicPeriod(period);
        row.setSelectionType(type);
        row.setRecordId(recordId);
        entityManager.persist(row);
    }

    static <T> List<List<T>> chunks(Collection<T> items) {
        List<T> list = new ArrayList<>(items);
        List<List<T>> chunks = new ArrayList<>();
        for (int i = 0; i < list.size(); i += CHUNK) {
            chunks.add(list.subList(i, Math.min(i + CHUNK, list.size())));
        }
        return chunks;
    }

    static Object readField(Object entity, String name) {
        try {
            return field(entity, name).get(entity);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    static void writeField(Object entity, String name, Object value) {
        try {
            field(entity, name).set(entity, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Field field(Object entity, String name) {
        Class<?> type = org.hibernate.Hibernate.getClass(entity);
        return FIELDS.computeIfAbsent(type.getName() + "#" + name, k -> {
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException ignored) {
                    // keep looking in the superclass
                }
            }
            throw new IllegalArgumentException(type.getSimpleName() + " has no field " + name);
        });
    }
}
