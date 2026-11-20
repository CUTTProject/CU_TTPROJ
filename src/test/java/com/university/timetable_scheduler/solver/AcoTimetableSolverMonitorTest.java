package com.university.timetable_scheduler.solver;

import com.university.timetable_scheduler.entity.Event;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/** What a {@link SolverMonitor} is told, and that cancelling stops the run but keeps its best. */
class AcoTimetableSolverMonitorTest {

    /** Records every callback, and cancels once {@code cancelAfterIterations} have finished. */
    private static final class Recorder implements SolverMonitor {
        final int cancelAfterIterations;
        final List<String> calls = new ArrayList<>();
        SolutionCost initialCost;
        int iterationsFinished;

        Recorder(int cancelAfterIterations) {
            this.cancelAfterIterations = cancelAfterIterations;
        }

        @Override public boolean isCancelled() { return iterationsFinished >= cancelAfterIterations; }

        @Override public void onInitialSolution(Solution s, SolutionCost cost, ConflictCounter.CostBreakdown b) {
            calls.add("initial");
            initialCost = cost;
        }

        @Override public void onImprovement(int iteration, Solution best, SolutionCost cost, ConflictCounter.CostBreakdown b) {
            calls.add("improved@" + iteration);
        }

        @Override public void onIterationFinished(int iteration, int sinceImprovement, int restarts) {
            calls.add("iteration@" + iteration);
            iterationsFinished = iteration;
        }
    }

    private static List<Event> events(int count) {
        List<Event> events = new ArrayList<>();
        for (int i = 0; i < count; i++) events.add(SolverFixture.event(Duration.ofHours(1)));
        return events;
    }

    /** Six mutually clashing events, one room, five slots: never feasible, so only time or a cancel ends it. */
    private static CspModel impossible() {
        return SolverFixture.model(events(6), SolverFixture.rooms(1), SolverFixture.slots(1, 5), SolverFixture.clique(6));
    }

    @Test
    @DisplayName("the rough timetable is reported before any iteration, then improvements and iterations")
    void reportsRoughTimetableFirst() {
        Recorder recorder = new Recorder(Integer.MAX_VALUE);
        CspModel model = SolverFixture.model(events(5), SolverFixture.rooms(1),
                SolverFixture.slots(1, 5), SolverFixture.clique(5));

        SolverResult result = new AcoTimetableSolver(model, SolverFixture.params(20), new Random(1L), recorder).solve();

        assertThat(result.isFeasible()).isTrue();
        assertThat(recorder.calls).first().isEqualTo("initial");
        assertThat(recorder.calls).filteredOn(c -> c.equals("initial")).hasSize(1);
        assertThat(recorder.calls).contains("improved@1", "iteration@1");
    }

    @Test
    @DisplayName("a cancel stops the run after the current iteration and keeps the best timetable found")
    void cancelKeepsBest() {
        Recorder recorder = new Recorder(2);

        long start = System.nanoTime();
        SolverResult result = new AcoTimetableSolver(impossible(), SolverFixture.params(60), new Random(3L), recorder).solve();

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(30));
        assertThat(result.stoppedBecause()).isEqualTo(SolverResult.StopReason.CANCELLED);
        assertThat(result.iterations()).isEqualTo(2);
        assertThat(result.bestSolution()).isNotNull();
        // Local search only ever improves on construction, so the kept best is no worse than the rough one.
        assertThat(result.cost().total()).isLessThanOrEqualTo(recorder.initialCost.total());
    }

    @Test
    @DisplayName("cancelled before the first iteration, the rough timetable is returned rather than nothing")
    void cancelBeforeFirstIterationReturnsRough() {
        Recorder recorder = new Recorder(0);

        SolverResult result = new AcoTimetableSolver(impossible(), SolverFixture.params(60), new Random(5L), recorder).solve();

        assertThat(result.stoppedBecause()).isEqualTo(SolverResult.StopReason.CANCELLED);
        assertThat(result.iterations()).isZero();
        assertThat(recorder.calls).containsExactly("initial");
        assertThat(result.cost()).isEqualTo(recorder.initialCost);
        // Every event is placed (with clashes); an empty timetable would cost 100 per event.
        assertThat(result.cost().unassignedEvents()).isZero();
    }
}
