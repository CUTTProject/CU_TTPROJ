package com.university.timetable_scheduler.selection;

import com.university.timetable_scheduler.dto.request.selection.PeriodSelectionRequest;
import com.university.timetable_scheduler.dto.response.selection.PeriodSelectionChangeResponse;
import com.university.timetable_scheduler.dto.response.selection.RefreshPeriodSelectionResponse;
import com.university.timetable_scheduler.entity.AcademicPeriod;
import com.university.timetable_scheduler.entity.VersionedEntity;
import com.university.timetable_scheduler.repository.AcademicPeriodRepository;
import com.university.timetable_scheduler.service.impl.AcademicPeriodGuard;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import com.university.timetable_scheduler.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** The academic-period selection endpoints: tenant checks, the open-period guard, and responses. */
@Service
@RequiredArgsConstructor
public class PeriodSelectionEndpoints {

    private final AcademicPeriodRepository academicPeriodRepository;
    private final AcademicPeriodGuard academicPeriodGuard;
    private final PeriodSelectionService selectionService;

    /** The records the period selects, including ones deleted or replaced in the base since. */
    @Transactional
    public <T extends VersionedEntity> List<T> selected(UUID academicPeriodId, SelectionType type, Class<T> entityClass) {
        AcademicPeriod period = period(academicPeriodId);
        selectionService.ensureInitialized(period);
        return sorted(selectionService.records(period.getId(), type, entityClass));
    }

    /** Live base records the period does not select. */
    @Transactional
    public <T extends VersionedEntity> List<T> available(UUID academicPeriodId, SelectionType type, Class<T> entityClass) {
        AcademicPeriod period = period(academicPeriodId);
        selectionService.ensureInitialized(period);
        return sorted(selectionService.available(period, type, entityClass));
    }

    @Transactional
    public PeriodSelectionChangeResponse add(PeriodSelectionRequest request, SelectionType type) {
        AcademicPeriod period = openPeriod(request.getAcademicPeriodId());
        PeriodSelectionService.AddResult result = selectionService.addIds(period, type, request.getIds());
        return change(period, type, result.added(), result.alreadySelected(), result.replacedOlderVersions(),
                0, 0, result.skipped());
    }

    @Transactional
    public PeriodSelectionChangeResponse remove(PeriodSelectionRequest request, SelectionType type) {
        AcademicPeriod period = openPeriod(request.getAcademicPeriodId());
        PeriodSelectionService.RemoveResult result = selectionService.remove(period, type, request.getIds());
        return change(period, type, 0, 0, 0, result.removed(), result.notSelected(), result.skipped());
    }

    @Transactional
    public RefreshPeriodSelectionResponse refresh(UUID academicPeriodId) {
        AcademicPeriod period = openPeriod(academicPeriodId);
        RefreshPeriodSelectionResponse response = new RefreshPeriodSelectionResponse();
        response.setData(new RefreshPeriodSelectionResponse.Data(period.getId(), selectionService.refresh(period)));
        return response;
    }

    private AcademicPeriod period(UUID academicPeriodId) {
        if (academicPeriodId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "academicPeriodId is required");
        }
        return academicPeriodRepository.findByIdAndSchoolId(academicPeriodId, TenantContext.getSchoolId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Academic period not found: " + academicPeriodId));
    }

    private AcademicPeriod openPeriod(UUID academicPeriodId) {
        AcademicPeriod period = period(academicPeriodId);
        academicPeriodGuard.requireOpen(period);
        selectionService.ensureInitialized(period);
        return period;
    }

    /** Oldest first, so a list is stable between calls. */
    private static <T extends VersionedEntity> List<T> sorted(List<T> records) {
        return records.stream()
                .sorted(Comparator.comparing(VersionedEntity::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(r -> r.getId().toString()))
                .toList();
    }

    private static PeriodSelectionChangeResponse change(AcademicPeriod period, SelectionType type, int added,
                                                        int alreadySelected, int replaced, int removed, int notSelected,
                                                        List<PeriodSelectionService.Skipped> skipped) {
        PeriodSelectionChangeResponse response = new PeriodSelectionChangeResponse();
        response.setData(new PeriodSelectionChangeResponse.Data(period.getId(), type, added, alreadySelected, replaced,
                removed, notSelected, skipped.stream()
                .map(s -> new PeriodSelectionChangeResponse.SkippedRecord(s.id(), s.reason()))
                .toList()));
        return response;
    }
}
