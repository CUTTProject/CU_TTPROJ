package com.university.timetable_scheduler.solver;

/**
 * How the outside world watches and steers a running solve. Every method is called on the solver's
 * own thread, so an implementation that does I/O slows the search by that much: keep it brief.
 *
 * <p>Solutions handed over are copies the solver no longer touches; keep them as long as needed.
 */
public interface SolverMonitor {

    /** Does nothing and never cancels. */
    SolverMonitor NONE = new SolverMonitor() { };

    /**
     * Polled between ants and every few dozen local-search steps. Returning true stops the search
     * promptly; the best timetable found so far is still returned, with stop reason CANCELLED.
     */
    default boolean isCancelled() {
        return false;
    }

    /**
     * The first, unoptimised timetable: one ant's construction before any local search. Built
     * before the search starts so there is something usable within seconds.
     */
    default void onInitialSolution(Solution solution, SolutionCost cost, ConflictCounter.CostBreakdown breakdown) {
    }

    /** One ant of the current iteration has finished construction and local search. */
    default void onAntFinished(int iteration, int antsFinished) {
    }

    /** The global best was replaced by a strictly better timetable. */
    default void onImprovement(int iteration, Solution best, SolutionCost cost, ConflictCounter.CostBreakdown breakdown) {
    }

    /** An iteration ended. */
    default void onIterationFinished(int iteration, int iterationsSinceImprovement, int restarts) {
    }
}
