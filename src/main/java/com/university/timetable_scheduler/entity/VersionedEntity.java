package com.university.timetable_scheduler.entity;

import jakarta.persistence.MappedSuperclass;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

/**
 * A school-level ("base") record that academic periods select from.
 *
 * <p>Once a record has been used by a timetable generation it is never changed in place: an edit
 * marks it deleted, points {@code supersededById} at a new row carrying the new values, and the
 * periods that already generated keep the old row. A deleted row with no successor was removed from
 * the base; one with a successor was replaced. See {@code VersioningService}.
 */
@MappedSuperclass
@Getter
@Setter
@NoArgsConstructor
public abstract class VersionedEntity extends TenantAwareEntity {

    /** The newer version of this record, when an edit replaced it. Null on the latest version. */
    private UUID supersededById;
}
