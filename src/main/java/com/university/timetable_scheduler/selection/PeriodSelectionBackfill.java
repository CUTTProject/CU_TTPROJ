package com.university.timetable_scheduler.selection;

import com.university.timetable_scheduler.entity.AcademicPeriod;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

/**
 * Gives every academic period created before selections existed its starting selection: every base
 * record live now, plus whatever its sections and enrollments point at. Runs on every start; once all
 * periods have one it does nothing.
 *
 * <p>It must run before anyone edits a base record: a record counts as used by a generation only
 * through a selection, so until its period has one, an edit would change it in place and rewrite
 * what that generation used.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PeriodSelectionBackfill implements ApplicationRunner {

    private final EntityManager entityManager;
    private final PeriodSelectionService selectionService;
    private final TransactionTemplate transactionTemplate;

    @Override
    public void run(ApplicationArguments args) {
        List<UUID> pending = transactionTemplate.execute(status -> entityManager.createQuery(
                        "SELECT a.id FROM AcademicPeriod a WHERE a.selectionInitialized IS NULL OR a.selectionInitialized = false",
                        UUID.class)
                .getResultList());
        if (pending == null || pending.isEmpty()) return;
        log.info("Giving {} academic period(s) their starting selection", pending.size());
        for (UUID periodId : pending) {
            try {
                Integer added = transactionTemplate.execute(status -> {
                    AcademicPeriod period = entityManager.find(AcademicPeriod.class, periodId);
                    return period == null ? 0 : selectionService.initialize(period);
                });
                log.info("Academic period {}: selected {} base record(s)", periodId, added);
            } catch (RuntimeException e) {
                // One bad period must not stop the app; it is retried on the next start.
                log.error("Could not give academic period {} its starting selection", periodId, e);
            }
        }
    }
}
