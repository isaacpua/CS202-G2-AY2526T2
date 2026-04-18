package MNS;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Arrays;

import rcpsp.io.SchParser;
import rcpsp.model.Activity;
import rcpsp.model.RCPSPInstance;

public final class Solver {
    private static final long DEFAULT_TIME_LIMIT_MS = 29_500L;
    private static final int TIMEOUT_CODE = Integer.MIN_VALUE;

    private Solver() {
    }

    /**
     * CLI entrypoint.
     * Expects args[0] as instance path and optional args[1] as time limit in seconds.
     * Prints comma-separated start times for real activities, or -1 on failure/infeasibility.
     */
    public static void main(String[] args) throws Exception {
        if (args == null || args.length == 0) {
            System.out.println("-1");
            return;
        }

        long timeLimitMs = DEFAULT_TIME_LIMIT_MS;
        if (args.length >= 2) {
            timeLimitMs = parseTimeLimitMillis(args[1]);
            if (timeLimitMs <= 0L) {
                System.out.println("-1");
                return;
            }
        }

        Instance instance;
        try {
            RCPSPInstance parsed = SchParser.parse(Path.of(args[0]));
            instance = Instance.fromModel(parsed);
        } catch (IOException | RuntimeException ex) {
            System.out.println("-1");
            return;
        }

        if (instance == null) {
            System.out.println("-1");
            return;
        }

        SearchSolver solver = new SearchSolver(instance, timeLimitMs);
        int[] bestStarts = solver.solve();
        if (bestStarts == null) {
            System.out.println("-1");
            return;
        }

        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= instance.n; i++) {
            if (i > 1) {
                out.append(',');
            }
            out.append(bestStarts[i]);
        }
        System.out.println(out.toString());
    }

    /** Converts a positive time limit in seconds to milliseconds; returns -1 when invalid. */
    private static long parseTimeLimitMillis(String secondsText) {
        if (secondsText == null) {
            return -1L;
        }
        try {
            double seconds = Double.parseDouble(secondsText.trim());
            if (!(seconds > 0.0)) {
                return -1L;
            }
            double millis = seconds * 1000.0;
            if (millis > (double) Long.MAX_VALUE) {
                return -1L;
            }
            return (long) millis;
        } catch (NumberFormatException ex) {
            return -1L;
        }
    }

    private static final class Instance {
        final int n;
        final int r;
        final int m;
        final int sink;
        final int[][] succ;
        final int[][] pred;
        final int[] dur;
        final int[][] req;
        final int[] cap;
        final int[] indegree;

        private Instance(
            int n,
            int r,
            int[][] succ,
            int[][] pred,
            int[] dur,
            int[][] req,
            int[] cap,
            int[] indegree,
            int sink
        ) {
            this.n = n;
            this.r = r;
            this.m = n + 2;
            this.sink = sink;
            this.succ = succ;
            this.pred = pred;
            this.dur = dur;
            this.req = req;
            this.cap = cap;
            this.indegree = indegree;
        }

        /**
         * Builds the array-based internal instance representation from the shared RCPSP model.
         * Returns null if the input instance is structurally invalid.
         */
        static Instance fromModel(RCPSPInstance src) {
            if (src == null) {
                return null;
            }

            int n = src.getNActivities();
            int r = src.getNResources();
            if (n < 0 || r <= 0) {
                return null;
            }

            int m = n + 2;
            int sink = src.getSink();
            if (sink != n + 1) {
                return null;
            }

            int[] capSrc = src.getResourceCapacities();
            if (capSrc == null || capSrc.length < r) {
                return null;
            }

            Map<Integer, Activity> activities = src.getActivities();
            if (activities == null) {
                return null;
            }

            int[][] succ = new int[m][];
            int[] indegree = new int[m];
            int[] dur = new int[m];
            int[][] req = new int[m][r];

            for (int i = 0; i < m; i++) {
                Activity a = activities.get(i);
                if (a == null || a.getId() != i) {
                    return null;
                }

                int duration = a.getDuration();
                if (duration < 0) {
                    return null;
                }
                dur[i] = duration;

                int[] succList = a.getSuccessors();
                if (succList == null) {
                    succList = new int[0];
                }
                int[] row = Arrays.copyOf(succList, succList.length);
                for (int s : row) {
                    if (s < 0 || s >= m) {
                        return null;
                    }
                    indegree[s]++;
                }
                succ[i] = row;

                for (int rr = 0; rr < r; rr++) {
                    int demand = a.demandAt(rr);
                    if (demand < 0) {
                        return null;
                    }
                    req[i][rr] = demand;
                }
            }

            int[][] pred = new int[m][];
            for (int i = 0; i < m; i++) {
                pred[i] = new int[indegree[i]];
            }
            int[] ptr = new int[m];
            for (int i = 0; i < m; i++) {
                for (int s : succ[i]) {
                    pred[s][ptr[s]++] = i;
                }
            }

            int[] cap = Arrays.copyOf(capSrc, r);
            for (int c : cap) {
                if (c < 0) {
                    return null;
                }
            }

            return new Instance(n, r, succ, pred, dur, req, cap, indegree, sink);
        }
    }

    private static final class InitialSchedule {
        final int[] starts;
        final int makespan;

        InitialSchedule(int[] starts, int makespan) {
            this.starts = starts;
            this.makespan = makespan;
        }
    }

    /**
     * Branch-and-bound engine over an array-based RCPSP representation.
     * Fields below are grouped into immutable instance data, precomputed helpers,
     * runtime control, incumbent solution, and mutable DFS state.
     */
    private static final class SearchSolver {
        private final int r; // Number of resources.
        private final int m; // Total activity count including source and sink dummies.
        private final int sink; // Index of sink dummy activity.
        private final int[][] succ; // Successor adjacency list per activity.
        private final int[][] pred; // Predecessor adjacency list per activity.
        private final int[] dur; // Duration per activity.
        private final int[][] req; // Resource demand matrix req[activity][resource].
        private final int[] cap; // Resource capacities cap[resource].
        private final int[] indegree; // Original indegree per activity (for topological and bookkeeping use).

        private final int[] topo; // Topological order of activities.
        private final int[] cpToSink; // Critical-path tail length from activity to sink (duration-based).
        private final int[] lbEs; // Temporary earliest-start values used when computing node lower bounds.
        private final boolean[] affectsSink; // Marks activities that can influence sink timing (plus source).
        private final int affectingCount; // Count of activities in the sink-affecting subgraph.

        private long deadlineMs; // Absolute wall-clock deadline in milliseconds since epoch.
        private boolean timedOut; // Set when the search stops because time limit was reached.
        private final long timeLimitMs; // Allowed search budget in milliseconds.

        private int bestMakespan; // Best (lowest) makespan found so far.
        private int[] bestStarts; // Start times of the incumbent best schedule.
        private int globalEnergyLb; // global resource-energy lower bound on makespan.

        private boolean[] scheduled; // Scheduled flags for current DFS node state.
        private int[] starts; // Current partial start times (or -1 if not yet fixed).
        private int[] remPred; // Remaining number of unscheduled affecting predecessors per activity.
        private int[][] used; // Resource usage profile used[resource][time].

        SearchSolver(Instance inst, long timeLimitMs) {
            this.r = inst.r;
            this.m = inst.m;
            this.sink = inst.sink;
            this.succ = inst.succ;
            this.pred = inst.pred;
            this.dur = inst.dur;
            this.req = inst.req;
            this.cap = inst.cap;
            this.indegree = inst.indegree;
            this.timeLimitMs = timeLimitMs;

            this.topo = new int[m];
            this.cpToSink = new int[m];
            this.lbEs = new int[m];

            this.affectsSink = computeAffectsSink();
            int cnt = 0;
            for (boolean v : affectsSink) {
                if (v) {
                    cnt++;
                }
            }
            this.affectingCount = cnt;
        }

        /**
         * Solves the instance using DFS branch-and-bound and returns full start times.
         * Returns null if no feasible schedule can be produced.
         */
        int[] solve() {
            this.deadlineMs = System.currentTimeMillis() + timeLimitMs;

            if (!passesBasicFeasibilityChecks()) {
                return null;
            }
            if (!buildTopologicalOrder()) {
                return null;
            }

            computeCriticalPathToSink();

            InitialSchedule initial = buildInitialSchedule();
            if (initial == null) {
                return null;
            }

            this.bestMakespan = initial.makespan;
            this.bestStarts = initial.starts.clone();

            if (bestMakespan <= 0 || isTimeUp()) {
                return completeScheduleWithDeferredNonAffecting(bestStarts, bestMakespan);
            }

            this.globalEnergyLb = computeGlobalEnergyLb();
            if (globalEnergyLb >= bestMakespan) {
                return completeScheduleWithDeferredNonAffecting(bestStarts, bestMakespan);
            }

            int profileLen = Math.max(1, bestMakespan);
            this.used = new int[r][profileLen];
            this.scheduled = new boolean[m];
            this.starts = new int[m];
            Arrays.fill(this.starts, -1);
            this.remPred = computeAffectingPredCounts();

            if (!placeSourceAtZero()) {
                return completeScheduleWithDeferredNonAffecting(bestStarts, bestMakespan);
            }

            dfs(1);
            return completeScheduleWithDeferredNonAffecting(bestStarts, bestMakespan);
        }

        /** Marks activities that can influence the sink (plus source) for focused search. */
        private boolean[] computeAffectsSink() {
            boolean[] affects = new boolean[m];
            int[] queue = new int[m];
            int head = 0;
            int tail = 0;

            affects[sink] = true;
            queue[tail++] = sink;

            while (head < tail) {
                int v = queue[head++];
                for (int p : pred[v]) {
                    if (!affects[p]) {
                        affects[p] = true;
                        queue[tail++] = p;
                    }
                }
            }

            // Keep the source fixed at time 0 even if it does not influence sink directly.
            affects[0] = true;
            return affects;
        }

        /** Counts only predecessors that are part of the sink-affecting subgraph. */
        private int[] computeAffectingPredCounts() {
            int[] counts = new int[m];
            for (int j = 0; j < m; j++) {
                if (!affectsSink[j]) {
                    continue;
                }
                int cnt = 0;
                for (int p : pred[j]) {
                    if (affectsSink[p]) {
                        cnt++;
                    }
                }
                counts[j] = cnt;
            }
            return counts;
        }

        /** Fast feasibility filter: rejects instances with any per-resource impossible activity. */
        private boolean passesBasicFeasibilityChecks() {
            for (int j = 0; j < m; j++) {
                if (dur[j] == 0) {
                    continue;
                }
                for (int rr = 0; rr < r; rr++) {
                    if (req[j][rr] > cap[rr]) {
                        return false;
                    }
                }
            }
            return true;
        }

        /** Computes a topological order; returns false if precedence graph contains a cycle. */
        private boolean buildTopologicalOrder() {
            int[] indeg = indegree.clone();
            int[] queue = new int[m];
            int head = 0;
            int tail = 0;
            for (int i = 0; i < m; i++) {
                if (indeg[i] == 0) {
                    queue[tail++] = i;
                }
            }

            int k = 0;
            while (head < tail) {
                int v = queue[head++];
                topo[k++] = v;
                for (int s : succ[v]) {
                    if (--indeg[s] == 0) {
                        queue[tail++] = s;
                    }
                }
            }

            return k == m;
        }

        /** Computes duration-based critical-path distance from each node to the sink. */
        private void computeCriticalPathToSink() {
            Arrays.fill(cpToSink, -1);
            cpToSink[sink] = 0;
            for (int idx = m - 1; idx >= 0; idx--) {
                int i = topo[idx];
                if (i == sink) {
                    continue;
                }
                int bestTail = -1;
                for (int s : succ[i]) {
                    int tail = cpToSink[s];
                    if (tail > bestTail) {
                        bestTail = tail;
                    }
                }
                if (bestTail >= 0) {
                    cpToSink[i] = dur[i] + bestTail;
                }
            }
        }

        /**
         * Builds an initial feasible schedule with a priority heuristic.
         * Used as the first incumbent upper bound for branch-and-bound.
         */
        private InitialSchedule buildInitialSchedule() {
            long horizonLong = 1L;
            for (int d : dur) {
                horizonLong += d;
            }
            if (horizonLong > Integer.MAX_VALUE - 8L) {
                return null;
            }
            int horizon = (int) horizonLong;

            int[][] profile = new int[r][horizon];
            boolean[] done = new boolean[m];
            int[] localStarts = new int[m];
            Arrays.fill(localStarts, -1);
            int[] localRemPred = computeAffectingPredCounts();

            int scheduledCount = 0;
            while (scheduledCount < affectingCount) {
                if (isTimeUp()) {
                    timedOut = true;
                    return null;
                }

                int chosen = -1;
                int chosenCp = Integer.MIN_VALUE;
                int chosenDur = -1;

                for (int j = 0; j < m; j++) {
                    if (!affectsSink[j] || done[j] || localRemPred[j] != 0) {
                        continue;
                    }

                    int cp = cpToSink[j];
                    if (cp > chosenCp
                        || (cp == chosenCp && dur[j] > chosenDur)
                        || (cp == chosenCp && dur[j] == chosenDur && (chosen < 0 || j < chosen))) {
                        chosen = j;
                        chosenCp = cp;
                        chosenDur = dur[j];
                    }
                }

                if (chosen < 0) {
                    return null;
                }

                int est = 0;
                for (int p : pred[chosen]) {
                    int finish = localStarts[p] + dur[p];
                    if (finish > est) {
                        est = finish;
                    }
                }

                int start = earliestFeasible(chosen, est, horizon - 1, profile);
                if (start == TIMEOUT_CODE) {
                    timedOut = true;
                    return null;
                }
                if (start < 0) {
                    return null;
                }

                localStarts[chosen] = start;
                done[chosen] = true;
                scheduledCount++;

                applyUsage(profile, chosen, start, +1);
                for (int s : succ[chosen]) {
                    if (affectsSink[s]) {
                        localRemPred[s]--;
                    }
                }
            }

            int makespan = localStarts[sink];
            if (makespan < 0) {
                int maxFinish = 0;
                for (int i = 0; i < m; i++) {
                    int finish = localStarts[i] + dur[i];
                    if (finish > maxFinish) {
                        maxFinish = finish;
                    }
                }
                makespan = maxFinish;
            }

            return new InitialSchedule(localStarts, makespan);
        }

        /** Computes a rough resource-energy lower bound on makespan as a heuristics. */
        private int computeGlobalEnergyLb() {
            int lb = 0;
            for (int rr = 0; rr < r; rr++) {
                long demand = 0L;
                for (int j = 0; j < m; j++) {
                    if (!affectsSink[j]) {
                        continue;
                    }
                    demand += (long) dur[j] * req[j][rr];
                }
                int capR = cap[rr];
                int localLb = capR == 0 ? 0 : (int) ((demand + capR - 1L) / capR);
                if (localLb > lb) {
                    lb = localLb;
                }
            }
            return lb;
        }

        /** Places source at time 0 and initializes predecessor/resource state. */
        private boolean placeSourceAtZero() {
            if (m == 0) {
                return true;
            }
            if (indegree[0] != 0) {
                return false;
            }

            scheduled[0] = true;
            starts[0] = 0;

            for (int s : succ[0]) {
                if (affectsSink[s]) {
                    remPred[s]--;
                }
            }

            int d = dur[0];
            if (d == 0) {
                return true;
            }
            if (used.length == 0 || used[0].length < d) {
                return false;
            }

            for (int t = 0; t < d; t++) {
                for (int rr = 0; rr < r; rr++) {
                    int q = req[0][rr];
                    if (q == 0) {
                        continue;
                    }
                    int nv = used[rr][t] + q;
                    if (nv > cap[rr]) {
                        return false;
                    }
                    used[rr][t] = nv;
                }
            }
            return true;
        }

        /** Depth-first branch-and-bound over sink-affecting activities. */
        private void dfs(int scheduledCount) {
            if (timedOut || isTimeUp()) {
                timedOut = true;
                return;
            }

            if (scheduledCount == affectingCount) {
                int makespan = starts[sink];
                if (makespan >= 0 && makespan < bestMakespan) {
                    bestMakespan = makespan;
                    bestStarts = starts.clone();
                }
                return;
            }

            int lb = computeLowerBound();
            if (lb >= bestMakespan) {
                return;
            }

            int[] candJob = new int[m];
            int[] candStart = new int[m];
            int[] candCp = new int[m];
            int[] candDur = new int[m];
            int candCount = 0;

            for (int j = 0; j < m; j++) {
                if (!affectsSink[j] || scheduled[j] || remPred[j] != 0) {
                    continue;
                }

                int est = 0;
                for (int p : pred[j]) {
                    int finish = starts[p] + dur[p];
                    if (finish > est) {
                        est = finish;
                    }
                }

                int maxStart = bestMakespan - 1;
                int cp = cpToSink[j];
                if (cp >= 0) {
                    int latestForImprovement = bestMakespan - cp - 1;
                    if (latestForImprovement < maxStart) {
                        maxStart = latestForImprovement;
                    }
                }

                if (maxStart < est) {
                    continue;
                }

                int efs = earliestFeasible(j, est, maxStart, used);
                if (efs == TIMEOUT_CODE) {
                    timedOut = true;
                    return;
                }
                if (efs < 0) {
                    continue;
                }

                candJob[candCount] = j;
                candStart[candCount] = efs;
                candCp[candCount] = cp;
                candDur[candCount] = dur[j];
                candCount++;
            }

            if (candCount == 0) {
                return;
            }

            for (int i = 1; i < candCount; i++) {
                int job = candJob[i];
                int st = candStart[i];
                int cp = candCp[i];
                int d = candDur[i];

                int k = i - 1;
                while (k >= 0 && isCandidateBetter(st, cp, d, job, candStart[k], candCp[k], candDur[k], candJob[k])) {
                    candJob[k + 1] = candJob[k];
                    candStart[k + 1] = candStart[k];
                    candCp[k + 1] = candCp[k];
                    candDur[k + 1] = candDur[k];
                    k--;
                }

                candJob[k + 1] = job;
                candStart[k + 1] = st;
                candCp[k + 1] = cp;
                candDur[k + 1] = d;
            }

            for (int idx = 0; idx < candCount; idx++) {
                int job = candJob[idx];
                int st = candStart[idx];

                place(job, st);
                dfs(scheduledCount + 1);
                unplace(job, st);

                if (timedOut) {
                    return;
                }
            }
        }

        /** Computes a node lower bound via propagated EST + critical-path tails. */
        private int computeLowerBound() {
            int lb = globalEnergyLb;

            for (int ti = 0; ti < m; ti++) {
                int job = topo[ti];
                int est = 0;
                for (int p : pred[job]) {
                    int finish = lbEs[p] + dur[p];
                    if (finish > est) {
                        est = finish;
                    }
                }

                if (scheduled[job] && starts[job] > est) {
                    est = starts[job];
                }

                lbEs[job] = est;

                int cp = cpToSink[job];
                if (cp >= 0) {
                    int bound = est + cp;
                    if (bound > lb) {
                        lb = bound;
                    }
                }
            }

            return lb;
        }

        /** Commits one activity placement and updates mutable search state. */
        private void place(int job, int st) {
            scheduled[job] = true;
            starts[job] = st;
            applyUsage(used, job, st, +1);
            for (int s : succ[job]) {
                if (affectsSink[s]) {
                    remPred[s]--;
                }
            }
        }

        /** Reverts one activity placement (exact inverse of place). */
        private void unplace(int job, int st) {
            for (int s : succ[job]) {
                if (affectsSink[s]) {
                    remPred[s]++;
                }
            }
            applyUsage(used, job, st, -1);
            starts[job] = -1;
            scheduled[job] = false;
        }

        /**
         * Completes a partial best schedule by placing deferred non-affecting activities.
         * Keeps sink-affecting decisions fixed and fills the rest greedily.
         */
        private int[] completeScheduleWithDeferredNonAffecting(int[] baseStarts, int sinkStart) {
            if (baseStarts == null || sinkStart < 0) {
                return null;
            }

            long horizonLong = 1L + Math.max(0, sinkStart);
            for (int d : dur) {
                horizonLong += d;
            }
            if (horizonLong > Integer.MAX_VALUE - 8L) {
                return null;
            }
            int horizon = (int) horizonLong;

            int[][] profile = new int[r][horizon];
            int[] fullStarts = baseStarts.clone();
            boolean[] done = new boolean[m];
            int[] rem = indegree.clone();
            int doneCount = 0;

            for (int i = 0; i < m; i++) {
                if (fullStarts[i] < 0) {
                    continue;
                }
                done[i] = true;
                doneCount++;
                applyUsage(profile, i, fullStarts[i], +1);
            }
            for (int i = 0; i < m; i++) {
                if (!done[i]) {
                    continue;
                }
                for (int s : succ[i]) {
                    rem[s]--;
                }
            }

            while (doneCount < m) {
                int chosen = -1;
                int chosenEst = Integer.MAX_VALUE;

                for (int j = 0; j < m; j++) {
                    if (done[j] || rem[j] != 0) {
                        continue;
                    }
                    int est = 0;
                    for (int p : pred[j]) {
                        int finish = fullStarts[p] + dur[p];
                        if (finish > est) {
                            est = finish;
                        }
                    }
                    if (!affectsSink[j] && est < sinkStart) {
                        est = sinkStart;
                    }

                    if (est < chosenEst || (est == chosenEst && (chosen < 0 || j < chosen))) {
                        chosen = j;
                        chosenEst = est;
                    }
                }

                if (chosen < 0) {
                    return null;
                }

                int st = earliestFeasibleNoTimeout(chosen, chosenEst, horizon - 1, profile);
                if (st < 0) {
                    return null;
                }

                fullStarts[chosen] = st;
                done[chosen] = true;
                doneCount++;
                applyUsage(profile, chosen, st, +1);
                for (int s : succ[chosen]) {
                    rem[s]--;
                }
            }

            return fullStarts;
        }

        /** Earliest feasible start search without timeout checks (post-search completion phase). */
        private int earliestFeasibleNoTimeout(int job, int est, int maxStart, int[][] profile) {
            int len = profile.length == 0 ? 0 : profile[0].length;
            int d = dur[job];

            int latestByProfile = d == 0 ? len - 1 : len - d;
            int latest = Math.min(maxStart, latestByProfile);
            if (est > latest) {
                return -1;
            }

            if (d == 0) {
                return est;
            }

            int t = est;
            while (t <= latest) {
                boolean ok = true;
                int jump = t + 1;
                int end = t + d;

                for (int tau = t; tau < end; tau++) {
                    for (int rr = 0; rr < r; rr++) {
                        if (profile[rr][tau] + req[job][rr] > cap[rr]) {
                            ok = false;
                            jump = tau + 1;
                            break;
                        }
                    }
                    if (!ok) {
                        break;
                    }
                }

                if (ok) {
                    return t;
                }
                t = jump;
            }
            return -1;
        }

        /** Earliest feasible start search with cooperative timeout checks. */
        private int earliestFeasible(int job, int est, int maxStart, int[][] profile) {
            int len = profile.length == 0 ? 0 : profile[0].length;
            int d = dur[job];

            int latestByProfile;
            if (d == 0) {
                latestByProfile = len - 1;
            } else {
                latestByProfile = len - d;
            }

            int latest = Math.min(maxStart, latestByProfile);
            if (est > latest) {
                return -1;
            }

            if (d == 0) {
                return est;
            }

            int t = est;
            while (t <= latest) {
                if (isTimeUp()) {
                    return TIMEOUT_CODE;
                }

                boolean ok = true;
                int jump = t + 1;
                int end = t + d;

                for (int tau = t; tau < end; tau++) {
                    if (isTimeUp()) {
                        return TIMEOUT_CODE;
                    }
                    for (int rr = 0; rr < r; rr++) {
                        if (profile[rr][tau] + req[job][rr] > cap[rr]) {
                            ok = false;
                            jump = tau + 1;
                            break;
                        }
                    }
                    if (!ok) {
                        break;
                    }
                }

                if (ok) {
                    return t;
                }
                t = jump;
            }

            return -1;
        }

        /** Applies or undoes resource usage for one placed activity (sign is +1 or -1). */
        private void applyUsage(int[][] profile, int job, int st, int sign) {
            int d = dur[job];
            if (d == 0) {
                return;
            }
            int end = st + d;
            for (int tau = st; tau < end; tau++) {
                for (int rr = 0; rr < r; rr++) {
                    int q = req[job][rr];
                    if (q != 0) {
                        profile[rr][tau] += sign * q;
                    }
                }
            }
        }

        /** Comparator used for candidate ordering inside DFS branching. */
        private static boolean isCandidateBetter(
            int stA,
            int cpA,
            int durA,
            int idA,
            int stB,
            int cpB,
            int durB,
            int idB
        ) {
            if (stA != stB) {
                return stA < stB;
            }
            if (cpA != cpB) {
                return cpA > cpB;
            }
            if (durA != durB) {
                return durA > durB;
            }
            return idA < idB;
        }

        /** Returns true when the solver has reached its deadline. */
        private boolean isTimeUp() {
            return System.currentTimeMillis() >= deadlineMs;
        }
    }

}