package com.university.timetable_scheduler.generation;

import com.university.timetable_scheduler.repository.TimetableGenerationRepository;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/**
 * Fails, at startup, every job still marked queued or running. A job's thread does not survive a
 * restart, so such a row would otherwise hold its period's lock forever and block every new
 * generation for it.
 *
 * <p>The period keeps whatever timetable the job last saved (its rough first one at least, once it
 * got that far), so failing it loses no timetable.
 *
 * <p>Assumes one instance: with several, a starting one would fail jobs another is still running.
 */
@Slf4j
@Component
@AllArgsConstructor
public class OrphanedJobReaper implements ApplicationRunner {

    static final String MESSAGE = "The server restarted while this job was queued or running, so it was "
            + "stopped. The timetable keeps the last version it saved; start a new generation to continue.";

    private final TimetableGenerationRepository generationRepository;
    private final Clock clock;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int failed = generationRepository.failAllActive(MESSAGE, Instant.now(clock));
        if (failed > 0) {
            log.warn("Failed {} generation job(s) left queued or running by a restart", failed);
        }
    }
}
