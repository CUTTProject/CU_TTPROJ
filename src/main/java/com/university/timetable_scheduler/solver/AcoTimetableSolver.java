package com.university.timetable_scheduler.solver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Random;

/**
 * MAX-MIN Ant System with a min-conflicts daemon. Pure constructive ACO underperforms on university
 * timetabling; hybridising with local search is the standard remedy.
 *
 * <p>One iteration:
 * <pre>
 *   for each ant:
 *       construct a full timetable, guided by τ^α · η^β     (AntSolutionBuilder — explore)
 *       polish it with min-conflicts                        (MinConflictsLocalSearch — exploit)
 *       keep it if it is the iteration's best
 *   update the global best                                  (elitism)
 *   evaporate τ, then let the global best deposit           (PheromoneMatrix — learn)
 *   if stagnating, flatten τ and start exploring again      (MMAS restart)
 * </pre>
 *
 * <p>Before the first iteration one ant builds an unpolished timetable and hands it to the
 * {@link SolverMonitor}, so a usable (if clash-heavy) timetable exists within seconds.
 *
 * <p>Stops at cost 0 (provably feasible), Time_Limit, or when the monitor cancels, and always
 * returns the best solution ever seen — {@code globalBest} is only replaced by something strictly
 * better.
 *
 * <p>Single-threaded by design: deterministic under a fixed seed, which is worth more than the
 * speedup for debugging and demos.
 */
public final class AcoTimetableSolver {

    private static final Logger log = LoggerFactory.getLogger(AcoTimetableSolver.class);

    private final CspModel model;
    private final SolverParameters params;
    private final Random random;
    private final SolverMonitor monitor;

    public AcoTimetableSolver(CspModel model, SolverParameters params, Random random) {
        this(model, params, random, SolverMonitor.NONE);
    }

    public AcoTimetableSolver(CspModel model, SolverParameters params, Random random, SolverMonitor monitor) {
        this.model = model;
        this.params = params;
        this.random = random;
        this.monitor = monitor;
    }

    public SolverResult solve() {
        long startNanos = System.nanoTime();
        List<Integer> unschedulable = model.structurallyUnschedulableEvents();

        if (model.eventCount() == 0) {
            return new SolverResult(Solution.empty(0), new SolutionCost(0, 0),
                    ConflictCounter.CostBreakdown.none(),
                    0, Duration.ZERO, SolverResult.StopReason.NOTHING_TO_SOLVE, List.of());
        }

        if (!unschedulable.isEmpty()) {
            log.warn("{} event(s) have an empty domain and cannot be scheduled by any algorithm — "
                    + "no contiguous timeslot block matches their duration. Excluded from the search.",
                    unschedulable.size());
        }

        // Monotonic, so an NTP correction mid-solve cannot make the budget jump.
        long deadlineNanos = startNanos + Duration.ofSeconds(params.getTimeLimitSeconds()).toNanos();
        PheromoneMatrix pheromones = new PheromoneMatrix(model, params);
        AntSolutionBuilder builder = new AntSolutionBuilder(model, pheromones, params, random);
        MinConflictsLocalSearch localSearch = new MinConflictsLocalSearch(model, params, random);

        Solution globalBest = null;
        SolutionCost globalBestCost = null;
        SolverResult.StopReason stopReason = SolverResult.StopReason.TIME_LIMIT_REACHED;

        int iteration = 0;
        int iterationsSinceImprovement = 0;
        int restarts = 0;

        logStart();

        // ── Rough first timetable: one ant, no polish ───────────────────────────────────
        // Not the start of globalBest: elitism and τmax are tuned to polished solutions. It is only
        // the fallback when the run ends before any iteration finishes.
        ConflictCounter initialCounter = builder.build();
        Solution initial = initialCounter.solution().copy();
        SolutionCost initialCost = initialCounter.cost();
        monitor.onInitialSolution(initial.copy(), initialCost, initialCounter.breakdown());

        while (System.nanoTime() < deadlineNanos) {
            if (monitor.isCancelled()) {
                stopReason = SolverResult.StopReason.CANCELLED;
                break;
            }
            iteration++;

            // ── Ants: construct, then polish ────────────────────────────────────────────
            Solution iterationBest = null;
            SolutionCost iterationBestCost = null;

            for (int ant = 0; ant < params.getAnts() && System.nanoTime() < deadlineNanos; ant++) {
                if (monitor.isCancelled()) break;
                ConflictCounter counter = builder.build();
                SolutionCost cost = localSearch.improve(counter, deadlineNanos, monitor::isCancelled);

                if (cost.isBetterThan(iterationBestCost)) {
                    iterationBestCost = cost;
                    iterationBest = counter.solution().copy();
                }
                monitor.onAntFinished(iteration, ant + 1);
            }

            // A cancelled iteration still offers its best ant: it was fully built and polished
            // as far as it got, so it is a valid timetable and may beat the global best.
            boolean cancelled = monitor.isCancelled();

            // Deadline hit mid-iteration before any ant finished — nothing to learn from.
            if (iterationBest == null) {
                if (cancelled) stopReason = SolverResult.StopReason.CANCELLED;
                break;
            }

            // ── Elitism: the global best is only ever replaced by something strictly better ──
            if (iterationBestCost.isBetterThan(globalBestCost)) {
                globalBest = iterationBest;
                globalBestCost = iterationBestCost;
                iterationsSinceImprovement = 0;

                // τmax is defined in terms of the incumbent's cost, so retune whenever it moves.
                pheromones.recalculateBounds(globalBestCost.total());
                logImprovement(iteration, globalBestCost);
                monitor.onImprovement(iteration, globalBest.copy(), globalBestCost,
                        new ConflictCounter(model, globalBest.copy()).breakdown());
            } else {
                iterationsSinceImprovement++;
            }

            if (globalBestCost.isFeasible()) {
                stopReason = SolverResult.StopReason.FEASIBLE_SOLUTION_FOUND;
                monitor.onIterationFinished(iteration, iterationsSinceImprovement, restarts);
                break;
            }
            if (cancelled) {
                stopReason = SolverResult.StopReason.CANCELLED;
                monitor.onIterationFinished(iteration, iterationsSinceImprovement, restarts);
                break;
            }

            // ── Learn ───────────────────────────────────────────────────────────────────
            pheromones.evaporate();
            // MMAS: only the winner deposits. Using the global best rather than the iteration
            // best keeps reinforcement pointed at the best structure known, not merely the best
            // of this round — which may be considerably worse.
            pheromones.deposit(globalBest, globalBestCost, params.getDepositConstant());

            // ── Restart on stagnation ───────────────────────────────────────────────────
            if (iterationsSinceImprovement >= params.getStagnationLimit()) {
                log.info("Stagnated for {} iterations — reinitialising pheromone trails "
                        + "(global best is kept)", iterationsSinceImprovement);
                pheromones.reinitialise();
                iterationsSinceImprovement = 0;
                restarts++;
            }

            logProgress(iteration, iterationBestCost, globalBestCost);
            monitor.onIterationFinished(iteration, iterationsSinceImprovement, restarts);
        }

        // No iteration finished (deadline of zero, or cancelled at once): the rough timetable is
        // still better than nothing, and is what the monitor was already shown.
        if (globalBest == null) {
            globalBest = initial;
            globalBestCost = initialCost;
        }

        ConflictCounter finalCounter = new ConflictCounter(model, globalBest.copy());
        ConflictCounter.CostBreakdown breakdown = finalCounter.breakdown();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startNanos);

        logFinish(globalBestCost, breakdown, iteration, elapsed, stopReason);

        return new SolverResult(globalBest, globalBestCost, breakdown, iteration, elapsed,
                stopReason, toEventIds(unschedulable));
    }

    private List<java.util.UUID> toEventIds(List<Integer> eventIndices) {
        return eventIndices.stream().map(e -> model.event(e).getId()).toList();
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // Logging — the run should be explainable after the fact, not a black box
    // ─────────────────────────────────────────────────────────────────────────────

    private void logStart() {
        if (!params.isVerbose()) return;
        log.info("ACO+min-conflicts starting: {} events, avg domain {}, {} ants, "
                        + "alpha={}, beta={}, rho={}, timeLimit={}s",
                model.eventCount(), String.format("%.1f", model.averageDomainSize()),
                params.getAnts(), params.getAlpha(), params.getBeta(),
                params.getEvaporationRate(), params.getTimeLimitSeconds());
    }

    private void logImprovement(int iteration, SolutionCost cost) {
        if (!params.isVerbose()) return;
        log.info("Iteration {} — new global best: {}", iteration, cost);
    }

    private void logProgress(int iteration, SolutionCost iterationBest, SolutionCost globalBest) {
        if (!params.isVerbose() || iteration % 25 != 0) return;
        log.info("Iteration {} — iterationBest={}, globalBest={}",
                iteration, iterationBest.total(), globalBest.total());
    }

    private void logFinish(SolutionCost cost, ConflictCounter.CostBreakdown breakdown,
                           int iterations, Duration elapsed, SolverResult.StopReason reason) {
        if (!params.isVerbose()) return;
        log.info("""
                        ACO finished ({}) after {} iterations in {}s
                          feasible:                  {}
                          unassigned:                {}
                          room clashes:              {}
                          lecturer/student clashes:  {}
                          total cost:                {}""",
                reason, iterations, elapsed.toSeconds(), cost.isFeasible(),
                breakdown.unassignedEvents(), breakdown.roomClashes(),
                breakdown.lecturerStudentClashes(), cost.total());
    }
}
