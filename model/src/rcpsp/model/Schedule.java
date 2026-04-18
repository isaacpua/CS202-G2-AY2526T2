package rcpsp.model;

import java.util.Collections;
import java.util.Map;

public final class Schedule {
    private final Map<Integer, Integer> startTimes;
    private final int makespan;
    private final boolean feasible;
    private String solverName;
    private double solveTimeSeconds;
    private boolean timedOut;

    public Schedule(Map<Integer, Integer> startTimes, int makespan, boolean feasible) {
        this.startTimes = Collections.unmodifiableMap(startTimes);
        this.makespan = makespan;
        this.feasible = feasible;
    }

    public Map<Integer, Integer> getStartTimes() {
        return startTimes;
    }

    public int getMakespan() {
        return makespan;
    }

    public boolean isFeasible() {
        return feasible;
    }

    public String getSolverName() {
        return solverName;
    }

    public void setSolverName(String solverName) {
        this.solverName = solverName;
    }

    public double getSolveTimeSeconds() {
        return solveTimeSeconds;
    }

    public void setSolveTimeSeconds(double solveTimeSeconds) {
        this.solveTimeSeconds = solveTimeSeconds;
    }

    public boolean isTimedOut() {
        return timedOut;
    }

    public void setTimedOut(boolean timedOut) {
        this.timedOut = timedOut;
    }

    @Override
    public String toString() {
        return "Schedule{makespan=" + makespan
                + ", feasible=" + feasible
                + ", timedOut=" + timedOut
                + ", solver='" + solverName + '\''
                + '}';
    }
}
