package com.university.timetable_scheduler.entity;

import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

/**
 * One base record selected for one academic period: the period's generations use only what it
 * selects. Removing a record soft-deletes the row instead of erasing it, so a period's past
 * selections stay on record.
 *
 * <p>{@code recordId} is not a foreign key, since it points into a different table per type. Base
 * records are only ever soft-deleted, so it never dangles.
 */
@Entity
@Table(indexes = {
        @Index(name = "idx_period_selection_period_type", columnList = "academicPeriodId, selectionType"),
        @Index(name = "idx_period_selection_record", columnList = "recordId")
})
@NoArgsConstructor
@Getter
@Setter
public class AcademicPeriodSelection extends TenantAwareEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "academicPeriodId", nullable = false)
    private AcademicPeriod academicPeriod;

    /**
     * Stored as plain text: an enum mapping gets a database check constraint listing today's values,
     * which ddl-auto never widens (see StaleEnumConstraintCleanup).
     */
    @Convert(converter = SelectionTypeConverter.class)
    @Column(name = "selectionType", length = 30, nullable = false)
    private SelectionType selectionType;

    @Column(name = "recordId", nullable = false)
    private UUID recordId;

    @Converter
    public static class SelectionTypeConverter implements AttributeConverter<SelectionType, String> {
        @Override
        public String convertToDatabaseColumn(SelectionType type) {
            return type == null ? null : type.name();
        }

        @Override
        public SelectionType convertToEntityAttribute(String value) {
            return value == null ? null : SelectionType.valueOf(value);
        }
    }
}
