package ortools;

import rcpsp.model.Activity;
import rcpsp.model.RCPSPInstance;
import rcpsp.model.Schedule;
import com.google.ortools.Loader;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import com.google.ortools.sat.IntVar;
import com.google.ortools.sat.IntervalVar;
import com.google.ortools.sat.LinearExpr;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class OrToolsRcpspSolver {
    static {
        Loader.loadNativeLibraries();
    }

    public Schedule solve(RCPSPInstance instance, double timeLimitSeconds, int solverWorkers) {
        long startNanos = System.nanoTime();

        CpModel model = new CpModel();
        int sink = instance.getSink();
        int horizon = instance.getActivities().values().stream().mapToInt(Activity::getDuration).sum();

        Map<Integer, IntVar> starts = new HashMap<>();
        Map<Integer, IntVar> ends = new HashMap<>();
        Map<Integer, IntervalVar> intervals = new HashMap<>();

        for (Map.Entry<Integer, Activity> entry : instance.getActivities().entrySet()) {
            int id = entry.getKey();
            Activity activity = entry.getValue();
            int duration = activity.getDuration();

            IntVar startVar = model.newIntVar(0, horizon, "s_" + id);
            IntVar endVar = model.newIntVar(0, horizon, "e_" + id);
            IntervalVar interval = model.newIntervalVar(startVar, LinearExpr.constant(duration), endVar, "i_" + id);

            starts.put(id, startVar);
            ends.put(id, endVar);
            intervals.put(id, interval);
        }

        for (Map.Entry<Integer, Activity> entry : instance.getActivities().entrySet()) {
            int id = entry.getKey();
            Activity activity = entry.getValue();
            IntVar endOfAct = ends.get(id);
            for (int succ : activity.getSuccessors()) {
                model.addLessOrEqual(endOfAct, starts.get(succ));
            }
        }

        int nResources = instance.getNResources();
        int[] capacities = instance.getResourceCapacities();

        for (int r = 0; r < nResources; r++) {
            List<IntervalVar> usedIntervalsList = new ArrayList<>();
            List<Integer> demandsList = new ArrayList<>();

            for (Activity activity : instance.getActivities().values()) {
                int demand = activity.demandAt(r);
                if (demand > 0) {
                    usedIntervalsList.add(intervals.get(activity.getId()));
                    demandsList.add(demand);
                }
            }

            IntervalVar[] usedIntervals = usedIntervalsList.toArray(IntervalVar[]::new);
            int[] demands = demandsList.stream().mapToInt(Integer::intValue).toArray();

            if (usedIntervals.length > 0) {
                model.addCumulative(capacities[r]).addDemands(usedIntervals, demands);
            }
        }

        model.minimize(ends.get(sink));

        CpSolver solver = new CpSolver();
        solver.getParameters().setMaxTimeInSeconds(timeLimitSeconds);
        solver.getParameters().setNumSearchWorkers(Math.max(1, solverWorkers));

        CpSolverStatus status = solver.solve(model);
        double elapsedSeconds = (System.nanoTime() - startNanos) / 1_000_000_000.0;

        boolean feasible = status == CpSolverStatus.OPTIMAL || status == CpSolverStatus.FEASIBLE;
        Map<Integer, Integer> startTimes = new HashMap<>();
        int makespan = -1;

        if (feasible) {
            for (int id : instance.getActivities().keySet()) {
                startTimes.put(id, (int) Math.round(solver.value(starts.get(id))));
            }
            makespan = (int) Math.round(solver.value(ends.get(sink)));
        }

        Schedule schedule = new Schedule(startTimes, makespan, feasible);
        schedule.setSolverName("OR-Tools-CP-SAT(" + status.name() + ")");
        schedule.setSolveTimeSeconds(elapsedSeconds);
        schedule.setTimedOut(status == CpSolverStatus.UNKNOWN);
        return schedule;
    }
}