package com.university.timetable_scheduler.selection;

import com.university.timetable_scheduler.entity.BaseEntity;
import com.university.timetable_scheduler.entity.VersionedEntity;
import com.university.timetable_scheduler.selection.SelectionTypes.BaseRef;
import com.university.timetable_scheduler.selection.SelectionTypes.Spec;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Writes to base records without rewriting what a timetable generation used.
 *
 * <p>A write takes a {@link Tracker}: {@link Tracker#track} each existing record before changing it,
 * then {@link Tracker#saveAll}. For each record that changed:
 * <ul>
 *   <li>not yet used by a generation: it is updated in place;</li>
 *   <li>used: it keeps its old values and is marked deleted, and a new row with the new values
 *       replaces it ({@code supersededById}). Periods without a generation, and the period being
 *       uploaded into, move to the new row; periods that generated keep the old one.</li>
 * </ul>
 *
 * <p>Base records that point at a replaced record (a lecturer's department, a student's programme)
 * are repointed to the new row in place. They are not themselves versioned: they still refer to the
 * same department, only to its newer version, and versioning them would ripple a single edit out to
 * every lecturer, course, programme and student under it. What a generation used is still on record
 * in its period's selection.
 */
@Service
@RequiredArgsConstructor
public class VersioningService {

    /** Bookkeeping columns, never compared or copied. */
    private static final Set<String> EXCLUDED = Set.of("id", "createdAt", "updatedAt", "isDeleted", "supersededById");

    private static final Map<Class<?>, List<Field>> FIELDS = new ConcurrentHashMap<>();

    private final EntityManager entityManager;
    private final PeriodSelectionService selectionService;

    /**
     * @param schoolId       the school whose records are written
     * @param uploadPeriodId the period being uploaded into, which moves to new versions even if it has
     *                       generated; null for writes to the base alone
     */
    public Tracker tracker(UUID schoolId, UUID uploadPeriodId) {
        return new Tracker(schoolId, uploadPeriodId);
    }

    public final class Tracker {

        private final UUID schoolId;
        private final UUID uploadPeriodId;
        private final IdentityHashMap<VersionedEntity, Map<Field, Object>> before = new IdentityHashMap<>();
        private final Map<SelectionType, Set<UUID>> used = new EnumMap<>(SelectionType.class);
        private Set<UUID> generatedPeriods;

        private Tracker(UUID schoolId, UUID uploadPeriodId) {
            this.schoolId = schoolId;
            this.uploadPeriodId = uploadPeriodId;
        }

        /** Call before changing an existing record. New records need no tracking. */
        public void track(VersionedEntity record) {
            if (record == null || record.getId() == null || before.containsKey(record)) return;
            // Read now, before this write changes any selection.
            used.computeIfAbsent(SelectionTypes.spec(record).type(), t -> selectionService.usedIds(schoolId, t));
            before.put(record, capture(record));
        }

        public <T extends VersionedEntity> T save(T record) {
            return saveAll(List.of(record)).get(0);
        }

        /**
         * Persists new records and settles tracked ones.
         *
         * @return the records as saved, in order: for a record that was versioned, its new row
         */
        public <T extends VersionedEntity> List<T> saveAll(List<T> records) {
            List<T> saved = new ArrayList<>(records.size());
            Map<SelectionType, Map<UUID, UUID>> replaced = new EnumMap<>(SelectionType.class);
            Map<UUID, VersionedEntity> newRows = new HashMap<>();
            for (T record : records) {
                if (record.getId() == null) {
                    entityManager.persist(record);
                    saved.add(record);
                    continue;
                }
                Map<Field, Object> old = before.remove(record);
                if (old == null) {
                    saved.add(record);  // not tracked: already managed, flushed as it is
                    continue;
                }
                Map<Field, Object> now = capture(record);
                SelectionType type = SelectionTypes.spec(record).type();
                if (sameValues(old, now) || !used.getOrDefault(type, Set.of()).contains(record.getId())) {
                    saved.add(record);
                    continue;
                }
                T copy = newVersion(record, old, now);
                replaced.computeIfAbsent(type, k -> new LinkedHashMap<>()).put(record.getId(), copy.getId());
                newRows.put(copy.getId(), copy);
                saved.add(copy);
            }
            replaced.forEach((type, oldToNew) -> afterReplacing(type, oldToNew, newRows));
            return saved;
        }

        /** The used record keeps its old values and is retired; a new row takes the new ones. */
        private <T extends VersionedEntity> T newVersion(T record, Map<Field, Object> old, Map<Field, Object> now) {
            T copy = instantiate(record);
            apply(copy, now);
            entityManager.persist(copy);
            apply(copy, now);  // @PrePersist resets statuses to ACTIVE; the copy keeps the record's
            restore(record, old);
            record.setIsDeleted(true);
            record.setSupersededById(copy.getId());
            return copy;
        }

        private void afterReplacing(SelectionType type, Map<UUID, UUID> oldToNew, Map<UUID, VersionedEntity> newRows) {
            Spec spec = SelectionTypes.spec(type);
            for (BaseRef ref : spec.baseReferrers()) {
                for (List<UUID> chunk : PeriodSelectionService.chunks(oldToNew.keySet())) {
                    List<?> referrers = entityManager.createQuery("SELECT e FROM " + ref.entity() + " e"
                                    + " WHERE e." + ref.field() + ".id IN :ids"
                                    + " AND (e.isDeleted IS NULL OR e.isDeleted = false)")
                            .setParameter("ids", chunk)
                            .getResultList();
                    for (Object referrer : referrers) {
                        UUID oldId = ((BaseEntity) PeriodSelectionService.readField(referrer, ref.field())).getId();
                        PeriodSelectionService.writeField(referrer, ref.field(), newRows.get(oldToNew.get(oldId)));
                    }
                }
            }
            if (generatedPeriods == null) {
                generatedPeriods = selectionService.generatedPeriodIds(schoolId);
            }
            selectionService.onNewVersions(schoolId, type, oldToNew, uploadPeriodId, generatedPeriods);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Field copying
    // ─────────────────────────────────────────────────────────────────────────────

    private static Map<Field, Object> capture(Object entity) {
        Map<Field, Object> values = new LinkedHashMap<>();
        for (Field field : fields(Hibernate.getClass(entity))) {
            try {
                values.put(field, field.get(entity));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return values;
    }

    private static void apply(Object entity, Map<Field, Object> values) {
        values.forEach((field, value) -> {
            try {
                field.set(entity, value);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static void restore(Object entity, Map<Field, Object> values) {
        apply(entity, values);
    }

    static boolean sameValues(Map<Field, Object> a, Map<Field, Object> b) {
        for (Map.Entry<Field, Object> entry : a.entrySet()) {
            if (!sameValue(entry.getValue(), b.get(entry.getKey()))) return false;
        }
        return true;
    }

    /** Records are compared by id, so a lazy proxy equals the entity it stands for. */
    private static boolean sameValue(Object a, Object b) {
        if (a instanceof BaseEntity ea && b instanceof BaseEntity eb) {
            return Objects.equals(ea.getId(), eb.getId());
        }
        return Objects.equals(a, b);
    }

    @SuppressWarnings("unchecked")
    private static <T> T instantiate(T record) {
        try {
            var constructor = Hibernate.getClass(record).getDeclaredConstructor();
            constructor.setAccessible(true);
            return (T) constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot copy " + Hibernate.getClass(record).getSimpleName(), e);
        }
    }

    private static List<Field> fields(Class<?> type) {
        return FIELDS.computeIfAbsent(type, t -> {
            List<Field> fields = new ArrayList<>();
            for (Class<?> c = t; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    int modifiers = field.getModifiers();
                    if (Modifier.isStatic(modifiers) || Modifier.isTransient(modifiers) || field.isSynthetic()
                            || EXCLUDED.contains(field.getName()) || field.getName().startsWith("$$_hibernate")) {
                        continue;
                    }
                    field.setAccessible(true);
                    fields.add(field);
                }
            }
            return fields;
        });
    }
}
