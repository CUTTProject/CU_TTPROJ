package com.university.timetable_scheduler.selection;

import com.university.timetable_scheduler.bulk.BulkUploadReport;
import com.university.timetable_scheduler.dto.response.bulk.BulkUploadResponse;
import com.university.timetable_scheduler.entity.AcademicPeriod;
import com.university.timetable_scheduler.entity.VersionedEntity;
import com.university.timetable_scheduler.repository.AcademicPeriodRepository;
import com.university.timetable_scheduler.service.impl.AcademicPeriodGuard;
import com.university.timetable_scheduler.status.AcademicPeriodSelectionEnum.SelectionType;
import com.university.timetable_scheduler.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The academic-period half of a base upload: an upload given an {@code academicPeriodId} writes the
 * base as usual (adding missing records, updating or versioning existing ones), then selects every
 * uploaded record for the period.
 */
@Component
@RequiredArgsConstructor
public class PeriodUploadSupport {

    private final AcademicPeriodRepository academicPeriodRepository;
    private final AcademicPeriodGuard academicPeriodGuard;
    private final PeriodSelectionService selectionService;
    private final VersioningService versioningService;

    /**
     * The open period of the caller's school, given its starting selection if it lacks one.
     *
     * @return null when {@code academicPeriodId} is null
     * @throws ResponseStatusException 404 when not found, 409 when ended or archived
     */
    public AcademicPeriod openPeriod(UUID academicPeriodId) {
        if (academicPeriodId == null) return null;
        AcademicPeriod period = academicPeriodRepository.findByIdAndSchoolId(academicPeriodId, TenantContext.getSchoolId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Academic period not found: " + academicPeriodId));
        academicPeriodGuard.requireOpen(period);
        selectionService.ensureInitialized(period);
        return period;
    }

    /** A tracker for a write that may be uploading into {@code period}. */
    public VersioningService.Tracker tracker(AcademicPeriod period) {
        return versioningService.tracker(TenantContext.getSchoolId(), period == null ? null : period.getId());
    }

    /**
     * Selects the saved records for the period and reports it. With {@code replace}, the period then
     * selects only these, apart from records its sections or enrollments still need.
     */
    public void select(AcademicPeriod period, SelectionType type, List<? extends VersionedEntity> saved,
                       boolean replace, BulkUploadReport report) {
        if (period == null) return;
        PeriodSelectionService.AddResult added = selectionService.addRecords(period, type, saved);
        int removed = 0;
        List<BulkUploadResponse.KeptRecord> kept = List.of();
        if (replace && report.skipped() > 0) {
            // A rejected row's record would be removed for a typo. Better to change nothing.
            report.warn(1, "replace", true, "Not applied: " + report.skipped() + " row(s) were rejected, so the "
                    + "file is not a complete list. Records were added, none removed. Fix the rows and upload again");
        } else if (replace) {
            Set<UUID> keep = new HashSet<>();
            saved.forEach(r -> keep.add(r.getId()));
            PeriodSelectionService.RemoveResult result = selectionService.retainOnly(period, type, keep);
            removed = result.removed();
            kept = result.skipped().stream()
                    .map(s -> new BulkUploadResponse.KeptRecord(s.id(), s.reason()))
                    .toList();
        }
        report.setPeriodSelection(new BulkUploadResponse.PeriodSelection(period.getId(), added.added(),
                added.alreadySelected(), added.replacedOlderVersions(), removed, kept));
    }
}
