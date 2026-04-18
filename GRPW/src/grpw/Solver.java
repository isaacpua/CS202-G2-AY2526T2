package grpw;

import rcpsp.model.Activity;
import rcpsp.model.RCPSPInstance;
import rcpsp.model.Schedule;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntToDoubleFunction;

public final class Solver {

    // halved to prevent integer overflow when adding two neg_inf values during path relaxation
    private static final int NEG_INF = Integer.MIN_VALUE / 2;

    // result codes for propagators that tighten est/lst arrays in place
    private static final int RES_INFEASIBLE = -1;
    private static final int RES_NO_CHANGE = 0;
    private static final int RES_CHANGED = 1;

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    // +2 accounts for the dummy source (id=0) and sink activities that flank the real tasks
    static Activity[] getActs(RCPSPInstance instance) {
        int n = instance.getNActivities() + 2;
        Activity[] acts = new Activity[n];
        for (Map.Entry<Integer, Activity> e : instance.getActivities().entrySet()) {
            acts[e.getKey()] = e.getValue();
        }
        return acts;
    }

    static Schedule getInfeasible(String solverName, double solveTime) {
        Schedule s = new Schedule(new TreeMap<>(), -1, false);
        s.setSolverName(solverName);
        s.setSolveTimeSeconds(solveTime);
        s.setTimedOut(false);
        return s;
    }

    // builds forward and backward adjacency lists; each edge stores {neighbor, lag}
    // lag equals the predecessor duration, encoding finish-to-start precedence constraints
    @SuppressWarnings("unchecked")
    static List<int[]>[][] buildAdj(RCPSPInstance instance) {
        int n = instance.getNActivities() + 2;
        List<int[]>[] fwd = (List<int[]>[]) new List<?>[n];
        List<int[]>[] bwd = (List<int[]>[]) new List<?>[n];
        for (int i = 0; i < n; i++) {
            fwd[i] = new ArrayList<>();
            bwd[i] = new ArrayList<>();
        }
        for (Map.Entry<Integer, Activity> e : instance.getActivities().entrySet()) {
            int src = e.getKey();
            Activity a = e.getValue();
            for (int tgt : a.getSuccessors()) {
                int lag = a.getDuration();
                fwd[src].add(new int[]{tgt, lag});
                bwd[tgt].add(new int[]{src, lag});
            }
        }
        return new List[][]{fwd, bwd};
    }

    // -----------------------------------------------------------------------
    // Bellman-Ford longest path for initial EST
    // -----------------------------------------------------------------------

    // computes earliest start times as longest-path distances from source
    // bellman-ford is used because arc weights (durations) can vary; the dag property is not assumed
    // returns null if a positive cycle is detected, which would make the instance infeasible
    static int[] bellmanFord(List<int[]>[] fwd, int n, int source) {
        int[] dist = new int[n];
        Arrays.fill(dist, NEG_INF);
        dist[source] = 0;
        for (int iter = 0; iter < n - 1; iter++) {
            boolean updated = false;
            for (int u = 0; u < n; u++) {
                if (dist[u] == NEG_INF) continue;
                for (int[] e : fwd[u]) {
                    int v = e[0], w = e[1];
                    int nd = dist[u] + w;
                    if (nd > dist[v]) {
                        dist[v] = nd;
                        updated = true;
                    }
                }
            }
            if (!updated) break;
        }
        for (int u = 0; u < n; u++) {
            if (dist[u] == NEG_INF) continue;
            for (int[] e : fwd[u]) {
                int v = e[0], w = e[1];
                if (dist[u] + w > dist[v]) return null; // positive cycle
            }
        }
        int[] result = new int[n];
        for (int i = 0; i < n; i++) result[i] = dist[i] == NEG_INF ? 0 : Math.max(0, dist[i]);
        return result;
    }

    // computes latest start times via a longest-path backward pass from sink
    // lst[i] = ub - (longest distance from i to sink), mirroring the forward est calculation
    static int[] computeLst(List<int[]>[] bwd, int n, int sink, int ub) {
        int[] dist = new int[n];
        Arrays.fill(dist, NEG_INF);
        dist[sink] = 0;
        for (int iter = 0; iter < n - 1; iter++) {
            boolean updated = false;
            for (int u = 0; u < n; u++) {
                if (dist[u] == NEG_INF) continue;
                for (int[] e : bwd[u]) {
                    int v = e[0], w = e[1];
                    int nd = dist[u] + w;
                    if (nd > dist[v]) {
                        dist[v] = nd;
                        updated = true;
                    }
                }
            }
            if (!updated) break;
        }
        int[] lst = new int[n];
        for (int i = 0; i < n; i++) lst[i] = dist[i] == NEG_INF ? ub : ub - dist[i];
        return lst;
    }

    // -----------------------------------------------------------------------
    // Temporal arc-consistency
    // -----------------------------------------------------------------------

    // propagates temporal constraints bidirectionally until est/lst stop changing
    // uses a worklist so only nodes whose bounds changed are re-examined, not all nodes every pass
    static boolean temporalAc(int[] est, int[] lst, List<int[]>[] fwd, List<int[]>[] bwd) {
        int n = est.length;
        Deque<Integer> q = new ArrayDeque<>(n);
        boolean[] inQ = new boolean[n];
        for (int i = 0; i < n; i++) { q.add(i); inQ[i] = true; }
        while (!q.isEmpty()) {
            int u = q.pollFirst();
            inQ[u] = false;
            for (int[] e : fwd[u]) {
                int v = e[0], lag = e[1];
                int ne = est[u] + lag;
                if (ne > est[v]) {
                    est[v] = ne;
                    if (est[v] > lst[v]) return false;
                    if (!inQ[v]) { q.add(v); inQ[v] = true; }
                }
            }
            for (int[] e : bwd[u]) {
                int i = e[0], lag = e[1];
                int nl = lst[u] - lag;
                if (nl < lst[i]) {
                    lst[i] = nl;
                    if (est[i] > lst[i]) return false;
                    if (!inQ[i]) { q.add(i); inQ[i] = true; }
                }
            }
        }
        return true;
    }

    // -----------------------------------------------------------------------
    // Timetable propagation
    // -----------------------------------------------------------------------

    // time-indexed resource usage profile built from activities with already-committed start times
    static final class FixedProfile {
        int[][] profile;
        boolean feasible;
        FixedProfile(int[][] p, boolean f) { profile = p; feasible = f; }
    }

    // accumulates resource consumption of fixed activities into a per-resource time array
    // returns infeasible immediately if any time slot exceeds its resource capacity
    static FixedProfile buildFixedProfile(Map<Integer, Integer> fixed, Activity[] acts, int[] caps, int K) {
        if (fixed.isEmpty()) return new FixedProfile(null, true);

        int horizon = 0;
        for (Map.Entry<Integer, Integer> e : fixed.entrySet()) {
            int i = e.getKey();
            if (acts[i] != null && acts[i].getDuration() > 0) {
                int end = e.getValue() + acts[i].getDuration();
                if (end > horizon) horizon = end;
            }
        }
        horizon += 1;
        if (horizon <= 1) return new FixedProfile(null, true);

        int[][] profile = new int[K][horizon];
        for (Map.Entry<Integer, Integer> e : fixed.entrySet()) {
            int i = e.getKey(), t = e.getValue();
            Activity a = acts[i];
            if (a == null || a.getDuration() == 0) continue;
            int d = a.getDuration();
            for (int k = 0; k < K; k++) {
                int r = a.demandAt(k);
                if (r == 0) continue;
                int end = Math.min(t + d, horizon);
                for (int s = t; s < end; s++) {
                    profile[k][s] += r;
                    if (profile[k][s] > caps[k]) return new FixedProfile(profile, false);
                }
            }
        }
        return new FixedProfile(profile, true);
    }

    // tightens est/lst using timetable propagation (vilim 2009)
    // the compulsory region [lst[i], est[i]+d-1] is occupied by activity i in every feasible solution
    // any placement that would push cumulative resource usage above capacity when combined with
    // compulsory regions of other activities is pruned from the domain
    static int timetablePropagate(int[] est, int[] lst, int n, Activity[] acts, int[] caps, int K,
                                  Map<Integer, Integer> fixed, int[][] fixedProfile) {
        List<Integer> unfixed = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (!fixed.containsKey(i) && acts[i] != null && acts[i].getDuration() > 0) unfixed.add(i);
        }
        if (unfixed.isEmpty()) return RES_NO_CHANGE;

        int horizon = 0;
        for (int i : unfixed) {
            int end = lst[i] + acts[i].getDuration() + 1;
            if (end > horizon) horizon = end;
        }
        if (fixedProfile != null && fixedProfile[0].length > horizon) horizon = fixedProfile[0].length;
        if (horizon <= 0) return RES_NO_CHANGE;

        int[][] mand = new int[K][horizon];
        for (int i : unfixed) {
            int d = acts[i].getDuration();
            int cpStart = lst[i];           // compulsory region start
            int cpEnd = est[i] + d - 1;     // compulsory region end (inclusive)
            if (cpStart <= cpEnd) {
                for (int k = 0; k < K; k++) {
                    int r = acts[i].demandAt(k);
                    if (r == 0) continue;
                    int end = Math.min(cpEnd + 1, horizon);
                    for (int t = cpStart; t < end; t++) mand[k][t] += r;
                }
            }
        }
        if (fixedProfile != null) {
            int fpLen = fixedProfile[0].length;
            for (int k = 0; k < K; k++)
                for (int t = 0; t < fpLen; t++) mand[k][t] += fixedProfile[k][t];
        }
        for (int k = 0; k < K; k++)
            for (int t = 0; t < horizon; t++)
                if (mand[k][t] > caps[k]) return RES_INFEASIBLE;

        boolean changed = false;
        for (int i : unfixed) {
            int d = acts[i].getDuration();
            int cpStartI = lst[i];
            int cpEndI = est[i] + d - 1;
            boolean hasCp = cpStartI <= cpEndI;
            int oldEst = est[i], oldLst = lst[i];

            int newEst = est[i];
            while (newEst <= lst[i]) {
                if (canPlace(mand, caps, acts[i], K, newEst, d, cpStartI, cpEndI, hasCp, horizon)) break;
                newEst++;
            }
            if (newEst > lst[i]) return RES_INFEASIBLE;

            int newLst = lst[i];
            while (newLst > newEst) {
                if (canPlace(mand, caps, acts[i], K, newLst, d, cpStartI, cpEndI, hasCp, horizon)) break;
                newLst--;
            }
            if (newEst != oldEst) { est[i] = newEst; changed = true; }
            if (newLst != oldLst) { lst[i] = newLst; changed = true; }
        }
        return changed ? RES_CHANGED : RES_NO_CHANGE;
    }

    // returns true if act can start at time t without exceeding any resource capacity
    // subtracts act's own mandatory contribution in its compulsory region to avoid double-counting
    static boolean canPlace(int[][] mand, int[] caps, Activity act, int K, int t, int d,
                            int cpStart, int cpEnd, boolean hasCp, int horizon) {
        for (int k = 0; k < K; k++) {
            int r = act.demandAt(k);
            if (r == 0) continue;
            int cap = caps[k];
            int end = Math.min(t + d, horizon);
            for (int s = t; s < end; s++) {
                int usage = mand[k][s];
                if (hasCp && s >= cpStart && s <= cpEnd) usage -= r;
                if (usage + r > cap) return false;
            }
        }
        return true;
    }

    // -----------------------------------------------------------------------
    // Fixed-point propagation combining AC + timetable (+ ER optionally)
    // -----------------------------------------------------------------------

    // runs temporal arc-consistency and timetable propagation to a fixed point (up to 50 iterations)
    // energetic reasoning is also applied when useEr=true, which is tighter but more expensive
    static boolean propagate(int[] est, int[] lst, int n, Activity[] acts, int[] caps, int K,
                             List<int[]>[] fwd, List<int[]>[] bwd,
                             Map<Integer, Integer> fixed, boolean useEr) {
        for (int i = 0; i < est.length; i++) {
            if (est[i] > lst[i]) return false;
            if (lst[i] < 0) return false;
        }
        FixedProfile fp = buildFixedProfile(fixed, acts, caps, K);
        if (!fp.feasible) return false;
        for (int iter = 0; iter < 50; iter++) {
            if (!temporalAc(est, lst, fwd, bwd)) return false;
            int tt = timetablePropagate(est, lst, n, acts, caps, K, fixed, fp.profile);
            if (tt == RES_INFEASIBLE) return false;
            int er = RES_NO_CHANGE;
            if (useEr) {
                er = energeticReasoning(est, lst, n, acts, caps, K, fixed);
                if (er == RES_INFEASIBLE) return false;
            }
            if (tt == RES_NO_CHANGE && er == RES_NO_CHANGE) return true;
        }
        return temporalAc(est, lst, fwd, bwd);
    }

    // -----------------------------------------------------------------------
    // Sink reachability
    // -----------------------------------------------------------------------

    /** Backward BFS from sink; affectsSink[i] is true iff i can reach the sink via forward edges. */
    static boolean[] computeAffectsSink(List<int[]>[] bwd, int n, int sink) {
        boolean[] reaches = new boolean[n];
        Deque<Integer> q = new ArrayDeque<>();
        reaches[sink] = true;
        q.add(sink);
        while (!q.isEmpty()) {
            int u = q.pollFirst();
            for (int[] e : bwd[u]) {
                int v = e[0];
                if (!reaches[v]) {
                    reaches[v] = true;
                    q.add(v);
                }
            }
        }
        return reaches;
    }

    // -----------------------------------------------------------------------
    // Energy LB
    // -----------------------------------------------------------------------

    static int energyLb(int[] est, int n, Activity[] acts, int[] caps, int K, Map<Integer, Integer> fixed,
                        boolean[] affectsSink) {
        int lb = 0;
        for (int k = 0; k < K; k++) {
            long total = 0;
            for (int i = 0; i < n; i++) {
                if (affectsSink[i] && !fixed.containsKey(i) && acts[i] != null && acts[i].getDuration() > 0)
                    total += (long) acts[i].demandAt(k) * acts[i].getDuration();
            }
            if (caps[k] > 0) {
                int v = (int) ((total + caps[k] - 1) / caps[k]);
                if (v > lb) lb = v;
            }
        }
        return lb;
    }

    // -----------------------------------------------------------------------
    // Energetic reasoning
    // -----------------------------------------------------------------------

    // tightens est/lst using energetic reasoning
    // candidate interval endpoints are drawn from {est} and {lct = lst+duration}
    // if mandatory energy in [a,b] exceeds capacity*(b-a), the instance is infeasible;
    // otherwise, activities that need more energy than the available slack are shifted outward
    static int energeticReasoning(int[] est, int[] lst, int n, Activity[] acts, int[] caps, int K, Map<Integer, Integer> fixed) {
        List<Integer> unfixed = new ArrayList<>();
        for (int i = 0; i < n; i++)
            if (!fixed.containsKey(i) && acts[i] != null && acts[i].getDuration() > 0) unfixed.add(i);
        if (unfixed.isEmpty()) return RES_NO_CHANGE;

        boolean changed = false;

        TreeMap<Integer, Boolean> aSet = new TreeMap<>();
        TreeMap<Integer, Boolean> bSet = new TreeMap<>();
        for (int i : unfixed) {
            aSet.put(est[i], Boolean.TRUE);
            bSet.put(lst[i] + acts[i].getDuration(), Boolean.TRUE);
        }
        int[] aVals = aSet.keySet().stream().mapToInt(Integer::intValue).toArray();
        int[] bVals = bSet.keySet().stream().mapToInt(Integer::intValue).toArray();

        int U = unfixed.size();
        int[] mc = new int[U];

        for (int a : aVals) {
            for (int b : bVals) {
                if (b <= a) continue;
                int width = b - a;
                for (int k = 0; k < K; k++) {
                    int capK = caps[k];
                    if (capK <= 0) continue;

                    long totalMand = 0;
                    for (int idx = 0; idx < U; idx++) {
                        int i = unfixed.get(idx);
                        int dI = acts[i].getDuration();
                        int rIk = acts[i].demandAt(k);
                        if (rIk == 0) { mc[idx] = 0; continue; }
                        int c = Math.max(0, dI - Math.max(0, a - est[i]) - Math.max(0, lst[i] + dI - b));
                        mc[idx] = c;
                        totalMand += (long) rIk * c;
                    }
                    if (totalMand > (long) capK * width) return RES_INFEASIBLE;

                    for (int idx = 0; idx < U; idx++) {
                        int i = unfixed.get(idx);
                        int dI = acts[i].getDuration();
                        int rIk = acts[i].demandAt(k);
                        if (rIk == 0) continue;
                        long slack = (long) capK * width - (totalMand - (long) rIk * mc[idx]);
                        if ((long) rIk * dI <= slack) continue;
                        long minWindow = ((long) rIk * dI - slack + rIk - 1) / rIk;
                        if (minWindow <= 0) continue;

                        int newEst = (int) (a + minWindow - dI);
                        if (newEst > est[i]) {
                            est[i] = newEst;
                            changed = true;
                            if (est[i] > lst[i]) return RES_INFEASIBLE;
                        }
                        int newLst = (int) (b - minWindow);
                        if (newLst < lst[i]) {
                            lst[i] = newLst;
                            changed = true;
                            if (est[i] > lst[i]) return RES_INFEASIBLE;
                        }
                    }
                }
            }
        }
        return changed ? RES_CHANGED : RES_NO_CHANGE;
    }

    // -----------------------------------------------------------------------
    // Serial SGS warm-start
    // -----------------------------------------------------------------------

    // serial schedule generation scheme: schedules activities one at a time in priority order
    // each activity is placed at the earliest time that satisfies both precedence and resource constraints
    // priority is caller-supplied; lower value means scheduled first
    static Schedule sgs(int n, Activity[] acts, int[] caps, int K, int sink, int[] est0, IntToDoubleFunction priority) {
        int sumDur = 0;
        for (Activity a : acts) if (a != null) sumDur += a.getDuration();
        int horizon = sumDur * 2 + 1;

        List<int[]>[] inc = newAdj(n);
        List<int[]>[] out = newAdj(n);
        int[] posPredRemaining = new int[n];
        for (int src = 0; src < n; src++) {
            Activity a = acts[src];
            if (a == null) continue;
            for (int tgt : a.getSuccessors()) {
                int lag = a.getDuration();
                inc[tgt].add(new int[]{src, lag});
                out[src].add(new int[]{tgt, lag});
                if (lag >= 0) posPredRemaining[tgt]++;
            }
        }

        int[][] usage = new int[K][horizon];
        Map<Integer, Integer> start = new HashMap<>();
        boolean[] scheduled = new boolean[n];
        int scheduledCount = 0;
        List<Integer> eligible = new ArrayList<>();
        for (int i = 0; i < n; i++) if (posPredRemaining[i] == 0) eligible.add(i);

        while (!eligible.isEmpty() || scheduledCount < n) {
            if (eligible.isEmpty()) {
                for (int i = 0; i < n; i++) if (!scheduled[i]) eligible.add(i);
            }
            int bestIdx = 0;
            double bestKey = priority.applyAsDouble(eligible.get(0));
            for (int idx = 1; idx < eligible.size(); idx++) {
                double k2 = priority.applyAsDouble(eligible.get(idx));
                if (k2 < bestKey) { bestKey = k2; bestIdx = idx; }
            }
            int actId = eligible.remove(bestIdx);
            Activity act = acts[actId];

            int lb = est0 != null ? est0[actId] : 0;
            for (int[] e : inc[actId]) {
                Integer s = start.get(e[0]);
                if (s != null) lb = Math.max(lb, s + e[1]);
            }
            if (lb < 0) lb = 0;

            int ubT = horizon;
            for (int[] e : out[actId]) {
                Integer s = start.get(e[0]);
                if (s != null) ubT = Math.min(ubT, s - e[1]);
            }
            if (lb > ubT) ubT = lb;

            int t;
            if (act == null || act.getDuration() == 0) {
                t = lb;
            } else {
                int d = act.getDuration();
                t = lb;
                boolean placed = false;
                int[] searchEnds = new int[]{Math.min(ubT, horizon - 1), horizon - 1};
                for (int se : searchEnds) {
                    while (t <= se) {
                        boolean ok = true;
                        for (int k = 0; k < K && ok; k++) {
                            int r = act.demandAt(k);
                            if (r == 0) continue;
                            int end = Math.min(t + d, horizon);
                            for (int s = t; s < end; s++) {
                                if (usage[k][s] + r > caps[k]) { ok = false; break; }
                            }
                        }
                        if (ok) { placed = true; break; }
                        t++;
                    }
                    if (placed) break;
                }
                for (int k = 0; k < K; k++) {
                    int r = act.demandAt(k);
                    if (r > 0) {
                        int end = Math.min(t + d, horizon);
                        for (int s = t; s < end; s++) usage[k][s] += r;
                    }
                }
            }
            start.put(actId, t);
            scheduled[actId] = true;
            scheduledCount++;

            for (int[] e : out[actId]) {
                int tgt = e[0], lag = e[1];
                if (lag >= 0 && !scheduled[tgt]) {
                    posPredRemaining[tgt]--;
                    if (posPredRemaining[tgt] == 0) eligible.add(tgt);
                }
            }
        }

        int makespan = start.getOrDefault(sink, horizon);
        boolean feasible = true;
        outer: for (int src = 0; src < n; src++) {
            Activity act = acts[src];
            if (act == null) continue;
            for (int tgt : act.getSuccessors()) {
                Integer a = start.get(src), b = start.get(tgt);
                if (a != null && b != null && b < a + act.getDuration()) { feasible = false; break outer; }
            }
        }
        Schedule sch = new Schedule(new TreeMap<>(start), makespan, feasible);
        sch.setSolverName("TimetableBB-greedy");
        sch.setSolveTimeSeconds(0.0);
        sch.setTimedOut(false);
        return sch;
    }

    @SuppressWarnings("unchecked")
    static List<int[]>[] newAdj(int n) {
        List<int[]>[] a = (List<int[]>[]) new List<?>[n];
        for (int i = 0; i < n; i++) a[i] = new ArrayList<>();
        return a;
    }

    // simplified sgs using a fixed topological order rather than a priority comparison
    // used as a fallback when the priority-based sgs cannot produce a feasible schedule
    static Schedule forwardGreedy(int n, Activity[] acts, int[] caps, int K, int sink, int[] est0) {
        int sumDur = 0;
        for (Activity a : acts) if (a != null) sumDur += a.getDuration();
        int horizon = sumDur * 2 + 1;

        List<int[]>[] inc = newAdj(n);
        List<int[]>[] out = newAdj(n);
        int[] inDeg = new int[n];
        for (int src = 0; src < n; src++) {
            Activity a = acts[src];
            if (a == null) continue;
            for (int tgt : a.getSuccessors()) {
                int lag = a.getDuration();
                inc[tgt].add(new int[]{src, lag});
                out[src].add(new int[]{tgt, lag});
                if (lag >= 0) inDeg[tgt]++;
            }
        }
        Deque<Integer> q = new ArrayDeque<>();
        for (int i = 0; i < n; i++) if (inDeg[i] == 0) q.add(i);
        List<Integer> topo = new ArrayList<>();
        boolean[] seen = new boolean[n];
        while (!q.isEmpty()) {
            int u = q.pollFirst();
            topo.add(u); seen[u] = true;
            for (int[] e : out[u]) {
                if (e[1] >= 0) {
                    inDeg[e[0]]--;
                    if (inDeg[e[0]] == 0) q.add(e[0]);
                }
            }
        }
        for (int i = 0; i < n; i++) if (!seen[i]) topo.add(i);

        int[][] usage = new int[K][horizon];
        Map<Integer, Integer> start = new HashMap<>();
        for (int actId : topo) {
            Activity a = acts[actId];
            int lb = est0[actId];
            for (int[] e : inc[actId]) {
                Integer s = start.get(e[0]);
                if (s != null) lb = Math.max(lb, s + e[1]);
            }
            if (lb < 0) lb = 0;
            if (a == null || a.getDuration() == 0) { start.put(actId, lb); continue; }
            int t = lb;
            while (t < horizon) {
                boolean ok = true;
                for (int k = 0; k < K && ok; k++) {
                    int r = a.demandAt(k);
                    if (r == 0) continue;
                    int end = Math.min(t + a.getDuration(), horizon);
                    for (int s = t; s < end; s++) {
                        if (usage[k][s] + r > caps[k]) { ok = false; break; }
                    }
                }
                if (ok) break;
                t++;
            }
            start.put(actId, t);
            for (int k = 0; k < K; k++) {
                int r = a.demandAt(k);
                if (r > 0) {
                    int end = Math.min(t + a.getDuration(), horizon);
                    for (int s = t; s < end; s++) usage[k][s] += r;
                }
            }
        }
        int makespan = start.getOrDefault(sink, horizon);
        boolean feasible = true;
        outer: for (int src = 0; src < n; src++) {
            Activity act = acts[src];
            if (act == null) continue;
            for (int tgt : act.getSuccessors()) {
                Integer a = start.get(src), b = start.get(tgt);
                if (a != null && b != null && b < a + act.getDuration()) { feasible = false; break outer; }
            }
        }
        Schedule sch = new Schedule(new TreeMap<>(start), makespan, feasible);
        sch.setSolverName("TimetableBB-greedy");
        sch.setSolveTimeSeconds(0.0);
        sch.setTimedOut(false);
        return sch;
    }

    // runs sgs with grpw priority to produce a greedy upper bound; falls back to forwardGreedy if needed
    static Schedule bestGreedy(int n, Activity[] acts, int[] caps, int K, int sink, int[] est0, long t0Nanos) {
        // grpw (greatest resource weight): sum of (demand * duration / capacity) across all resources
        // activities with higher grpw are scheduled first to reduce resource contention early
        double[] grpw = new double[n];
        for (int i = 0; i < n; i++) {
            if (acts[i] == null) continue;
            for (int k = 0; k < K; k++) if (caps[k] > 0)
                grpw[i] += (double) acts[i].demandAt(k) * acts[i].getDuration() / caps[k];
        }
        Schedule best = sgs(n, acts, caps, K, sink, est0, i -> -grpw[i]);
        if (!best.isFeasible()) best = null;
        if (best == null) best = forwardGreedy(n, acts, caps, K, sink, est0);
        best.setSolveTimeSeconds((System.nanoTime() - t0Nanos) / 1e9);
        return best;
    }

    // -----------------------------------------------------------------------
    // Resource feasibility check (leaf verification)
    // -----------------------------------------------------------------------

    static boolean resourceFeasible(Map<Integer, Integer> fixed, Activity[] acts, int[] caps, int K) {
        if (fixed.isEmpty()) return true;
        int horizon = 0;
        for (Map.Entry<Integer, Integer> e : fixed.entrySet()) {
            Activity a = acts[e.getKey()];
            if (a == null) continue;
            int end = e.getValue() + a.getDuration();
            if (end > horizon) horizon = end;
        }
        horizon += 1;
        int[][] usage = new int[K][horizon];
        for (Map.Entry<Integer, Integer> e : fixed.entrySet()) {
            Activity a = acts[e.getKey()];
            if (a == null) continue;
            int t = e.getValue(), d = a.getDuration();
            for (int k = 0; k < K; k++) {
                int r = a.demandAt(k);
                if (r == 0) continue;
                int end = Math.min(t + d, horizon);
                for (int s = t; s < end; s++) {
                    usage[k][s] += r;
                    if (usage[k][s] > caps[k]) return false;
                }
            }
        }
        return true;
    }

    static Schedule extractSchedule(int[] est, Map<Integer, Integer> fixed, int n, Activity[] acts, int sink,
                                    String solverName, double solveTime) {
        TreeMap<Integer, Integer> starts = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            Integer f = fixed.get(i);
            starts.put(i, f != null ? f : est[i]);
        }
        int makespan = starts.getOrDefault(sink, -1);
        boolean feasible = true;
        outer: for (int src = 0; src < n; src++) {
            Activity act = acts[src];
            if (act == null) continue;
            for (int tgt : act.getSuccessors()) {
                Integer a = starts.get(src), b = starts.get(tgt);
                if (a != null && b != null && b < a + act.getDuration()) { feasible = false; break outer; }
            }
        }
        Schedule sch = new Schedule(starts, makespan, feasible);
        sch.setSolverName(solverName);
        sch.setSolveTimeSeconds(solveTime);
        sch.setTimedOut(false);
        return sch;
    }

    // -----------------------------------------------------------------------
    // CP-SGS
    // -----------------------------------------------------------------------

    // constraint-propagation sgs: fixes each activity in priority order and immediately runs
    // temporal arc-consistency to tighten remaining est/lst bounds after each placement
    // returns null if any activity cannot fit within its current domain window
    static Schedule cpSgs(int n, Activity[] acts, int[] caps, int K, int source, int sink, int[] est0, int[] lst0,
                          List<int[]>[] fwd, List<int[]>[] bwd, IntToDoubleFunction priority) {
        int maxLst = 0;
        for (int v : lst0) if (v > maxLst) maxLst = v;
        int horizon = maxLst + 50;

        int[] est = est0.clone();
        int[] lst = lst0.clone();
        int[][] usage = new int[K][horizon];
        Map<Integer, Integer> start = new HashMap<>();

        List<Integer> realActs = new ArrayList<>();
        for (int i = 0; i < n; i++)
            if (i != source && i != sink && acts[i] != null && acts[i].getDuration() > 0)
                realActs.add(i);
        final IntToDoubleFunction pri = priority;
        realActs.sort((x, y) -> Double.compare(pri.applyAsDouble(x), pri.applyAsDouble(y)));

        for (int actId : realActs) {
            int lo = est[actId], hi = lst[actId];
            if (lo > hi) return null;
            Activity a = acts[actId];
            int d = a.getDuration();
            int t = lo;
            boolean placed = false;
            while (t <= hi) {
                boolean ok = true;
                for (int k = 0; k < K && ok; k++) {
                    int r = a.demandAt(k);
                    if (r == 0) continue;
                    int end = Math.min(t + d, horizon);
                    for (int s = t; s < end; s++) {
                        if (usage[k][s] + r > caps[k]) { ok = false; break; }
                    }
                }
                if (ok) { placed = true; break; }
                t++;
            }
            if (!placed) return null;

            start.put(actId, t);
            for (int k = 0; k < K; k++) {
                int r = a.demandAt(k);
                if (r > 0) {
                    int end = Math.min(t + d, horizon);
                    for (int s = t; s < end; s++) usage[k][s] += r;
                }
            }
            est[actId] = t;
            lst[actId] = t;
            if (!temporalAc(est, lst, fwd, bwd)) return null;
        }
        start.put(source, est[source]);
        start.put(sink, est[sink]);
        int makespan = start.get(sink);
        Schedule sch = new Schedule(new TreeMap<>(start), makespan, true);
        sch.setSolverName("TimetableBB-cpgreedy");
        sch.setSolveTimeSeconds(0.0);
        sch.setTimedOut(false);
        return sch;
    }

    // runs cp-sgs once with grpw priority and returns the resulting schedule (or null on failure)
    static Schedule bestCpGreedy(int n, Activity[] acts, int[] caps, int K, int source, int sink,
                                 int[] est0, int[] lst0, List<int[]>[] fwd, List<int[]>[] bwd, long t0Nanos) {
        double[] grpw = new double[n];
        for (int i = 0; i < n; i++) {
            if (acts[i] == null) continue;
            for (int k = 0; k < K; k++) if (caps[k] > 0)
                grpw[i] += (double) acts[i].demandAt(k) * acts[i].getDuration() / caps[k];
        }
        Schedule best = cpSgs(n, acts, caps, K, source, sink, est0, lst0, fwd, bwd, i -> -grpw[i]);
        if (best != null) best.setSolveTimeSeconds((System.nanoTime() - t0Nanos) / 1e9);
        return best;
    }

    // -----------------------------------------------------------------------
    // Randomized restart CP-SGS
    // -----------------------------------------------------------------------

    // generates warm-start solutions via randomized topological orderings
    // activities are drawn by weighted roulette wheel proportional to grpw + epsilon;
    // epsilon prevents zero-weight activities from being permanently excluded
    // runs until the budget expires and returns the best makespan found
    static Schedule randomCpSgsWarmstart(int n, Activity[] acts, int[] caps, int K, int source, int sink,
                                         int[] est0, int[] lst0, List<int[]>[] fwd, List<int[]>[] bwd,
                                         double budgetSec, long t0Nanos) {
        List<int[]>[] posSucc = newAdj(n);
        int[] posPredCount = new int[n];
        for (int src = 0; src < n; src++) {
            Activity a = acts[src];
            if (a == null) continue;
            for (int tgt : a.getSuccessors()) {
                if (a.getDuration() >= 0) {
                    posSucc[src].add(new int[]{tgt, 0});
                    posPredCount[tgt]++;
                }
            }
        }

        double[] grpw = new double[n];
        for (int i = 0; i < n; i++) {
            if (acts[i] == null) continue;
            for (int k = 0; k < K; k++) if (caps[k] > 0)
                grpw[i] += (double) acts[i].demandAt(k) * acts[i].getDuration() / caps[k];
        }
        double eps = 0.1;
        double[] weights = new double[n];
        for (int i = 0; i < n; i++) weights[i] = grpw[i] + eps;

        Random rng = new Random();
        Schedule best = null;
        long deadline = t0Nanos + (long) (budgetSec * 1e9);

        int[] ordering = new int[n];
        int[] pos = new int[n];
        double[] noise = new double[n];

        while (System.nanoTime() < deadline) {
            int[] remaining = posPredCount.clone();
            List<Integer> eligible = new ArrayList<>();
            for (int i = 0; i < n; i++) if (remaining[i] == 0) eligible.add(i);
            int orderLen = 0;
            while (!eligible.isEmpty()) {
                double totalW = 0;
                for (int a : eligible) totalW += weights[a];
                double r = rng.nextDouble() * totalW;
                double cum = 0;
                int idx = 0;
                for (int k = 0; k < eligible.size(); k++) {
                    cum += weights[eligible.get(k)];
                    if (cum >= r) { idx = k; break; }
                }
                int act = eligible.get(idx);
                eligible.set(idx, eligible.get(eligible.size() - 1));
                eligible.remove(eligible.size() - 1);
                ordering[orderLen++] = act;
                for (int[] e : posSucc[act]) {
                    int j = e[0];
                    if (--remaining[j] == 0) eligible.add(j);
                }
            }
            // acts with no topological position (inside max-lag cycles) are appended in random order
            Set<Integer> seen = new HashSet<>();
            for (int i = 0; i < orderLen; i++) seen.add(ordering[i]);
            List<Integer> rest = new ArrayList<>();
            for (int i = 0; i < n; i++) if (!seen.contains(i)) rest.add(i);
            for (int i = rest.size() - 1; i > 0; i--) {
                int j = rng.nextInt(i + 1);
                int tmp = rest.get(i); rest.set(i, rest.get(j)); rest.set(j, tmp);
            }
            for (int v : rest) ordering[orderLen++] = v;

            for (int i = 0; i < n; i++) pos[i] = n;
            for (int i = 0; i < orderLen; i++) pos[ordering[i]] = i;
            for (int i = 0; i < n; i++) noise[i] = rng.nextDouble();
            final int[] posF = pos.clone();
            final double[] noiseF = noise.clone();
            IntToDoubleFunction priority = i -> posF[i] + noiseF[i];

            Schedule sch = cpSgs(n, acts, caps, K, source, sink, est0, lst0, fwd, bwd, priority);
            if (sch != null && (best == null || sch.getMakespan() < best.getMakespan())) best = sch;
        }
        return best;
    }

    // -----------------------------------------------------------------------
    // Iterative deepening
    // -----------------------------------------------------------------------

    // tries makespan targets starting from the est lower bound, increasing until one is feasible
    // at each target, a brief dfs checks whether a schedule exists; returns as soon as one is found
    // the step size doubles on each consecutive infeasible level (capped at 16) to skip ahead faster
    static Schedule iterativeDeepening(int n, Activity[] acts, int[] caps, int K, int sink, int[] est0,
                                       List<int[]>[] fwd, List<int[]>[] bwd,
                                       int[] realActs, int conservativeUb,
                                       long t0Nanos, double budgetSec) {
        int estLb = est0[sink];
        long deadline = t0Nanos + (long) (budgetSec * 1e9);

        int ub = estLb;
        int step = 1;
        while (ub < conservativeUb && System.nanoTime() < deadline) {
            int[] lstTry = computeLst(bwd, n, sink, ub);
            int[] estTry = est0.clone();
            if (!propagate(estTry, lstTry, n, acts, caps, K, fwd, bwd, new HashMap<>(), true)) {
                ub += step;
                step = Math.min(step * 2, 16);
                continue;
            }
            int[] coeff = new int[n];
            for (int i = 0; i < n; i++) coeff[i] = ub - lstTry[i];

            double remaining = (deadline - System.nanoTime()) / 1e9;
            int remainingLevels = Math.max(1, conservativeUb - ub);
            double perLevel = Math.min(remaining * 0.5, Math.max(0.5, remaining / remainingLevels));
            long levelDeadline = Math.min(deadline, System.nanoTime() + (long) (perLevel * 1e9));

            // brief dfs exploring whether any schedule fits within this makespan target
            Deque<int[][]> stack = new ArrayDeque<>();
            int[] estInit = estTry.clone(), lstInit = lstTry.clone();
            stack.push(new int[][]{estInit, lstInit, new int[0], new int[0]});

            Schedule found = null;
            while (!stack.isEmpty() && System.nanoTime() < levelDeadline) {
                int[][] state = stack.pop();
                int[] es = state[0], ls = state[1];
                int[] fkeys = state[2], fvals = state[3];
                Map<Integer, Integer> fixed = new HashMap<>();
                for (int i = 0; i < fkeys.length; i++) fixed.put(fkeys[i], fvals[i]);

                int target = ub - 1;
                for (int i = 0; i < n; i++) ls[i] = Math.min(ls[i], target - coeff[i]);
                if (!propagate(es, ls, n, acts, caps, K, fwd, bwd, fixed, false)) continue;
                if (es[sink] >= ub) continue;

                List<Integer> unscheduled = new ArrayList<>();
                for (int ra : realActs) if (!fixed.containsKey(ra)) unscheduled.add(ra);
                if (unscheduled.isEmpty()) {
                    int ms = es[sink];
                    if (ms < ub && resourceFeasible(fixed, acts, caps, K)) {
                        found = extractSchedule(es, fixed, n, acts, sink, "TimetableBB",
                                                (System.nanoTime() - t0Nanos) / 1e9);
                        break;
                    }
                    continue;
                }
                int act = unscheduled.get(0);
                int bestGap = ls[act] - es[act];
                for (int i = 1; i < unscheduled.size(); i++) {
                    int u = unscheduled.get(i);
                    int gap = ls[u] - es[u];
                    if (gap < bestGap) { bestGap = gap; act = u; }
                }
                int lo = es[act], hi = ls[act];
                for (int t = hi; t >= lo; t--) {
                    int[] ce = es.clone(), cl = ls.clone();
                    int[] nk = new int[fkeys.length + 1];
                    int[] nv = new int[fvals.length + 1];
                    System.arraycopy(fkeys, 0, nk, 0, fkeys.length);
                    System.arraycopy(fvals, 0, nv, 0, fvals.length);
                    nk[fkeys.length] = act;
                    nv[fvals.length] = t;
                    ce[act] = t; cl[act] = t;
                    stack.push(new int[][]{ce, cl, nk, nv});
                }
            }
            if (found != null) return found;
            ub += step;
            step = Math.min(step * 2, 16);
        }
        return null;
    }

    // -----------------------------------------------------------------------
    // Branching pair selection
    // -----------------------------------------------------------------------

    // selects the most conflicting pair of activities for disjunctive branching
    // a pair is conflicting when time windows overlap and combined demand exceeds capacity
    // the pair is scored by overlap width weighted by the smaller demand; higher score = branch first
    static int[] selectBranchingPair(List<Integer> unscheduled, int[] est, int[] lst, Activity[] acts, int[] caps, int K) {
        int bi = -1, bj = -1;
        long bestScore = 0;
        int sz = unscheduled.size();
        for (int idxI = 0; idxI < sz; idxI++) {
            int i = unscheduled.get(idxI);
            int durI = acts[i].getDuration();
            for (int idxJ = idxI + 1; idxJ < sz; idxJ++) {
                int j = unscheduled.get(idxJ);
                int durJ = acts[j].getDuration();
                if (est[j] >= est[i] + durI) continue;
                if (est[i] >= est[j] + durJ) continue;
                long score = 0;
                for (int k = 0; k < K; k++) {
                    int demIk = acts[i].demandAt(k);
                    int demJk = acts[j].demandAt(k);
                    if (demIk + demJk > caps[k]) {
                        int wStart = Math.max(est[i], est[j]);
                        int wEnd = Math.min(lst[i] + durI, lst[j] + durJ);
                        if (wEnd > wStart) score += (long)(wEnd - wStart) * Math.min(demIk, demJk);
                    }
                }
                if (score > bestScore) { bestScore = score; bi = i; bj = j; }
            }
        }
        return new int[]{bi, bj};
    }

    // -----------------------------------------------------------------------
    // Main solve
    // -----------------------------------------------------------------------

    static final class BbState {
        int[] est, lst;
        Map<Integer, Integer> fixed;
        List<int[]>[] fwd, bwd;
        BbState(int[] e, int[] l, Map<Integer, Integer> f, List<int[]>[] fw, List<int[]>[] bw) {
            est = e; lst = l; fixed = f; fwd = fw; bwd = bw;
        }
    }

    // solves the rcpsp using a combination of greedy heuristics and branch-and-bound
    // phase 1: build upper bounds via sgs, cp-sgs, randomized restarts, and iterative deepening
    // phase 2: b&b with timetable + arc-consistency propagation, branching on disjunctive pairs
    public static Schedule solveCp(RCPSPInstance instance, double timeBudgetSec, boolean verbose) {
        long t0 = System.nanoTime();
        int n = instance.getNActivities() + 2;
        int K = instance.getNResources();
        int[] caps = instance.getResourceCapacities();
        Activity[] acts = getActs(instance);
        int source = 0;
        int sink = instance.getSink();

        List<int[]>[][] adj = buildAdj(instance);
        List<int[]>[] fwd = adj[0], bwd = adj[1];
        boolean[] affectsSink = computeAffectsSink(bwd, n, sink);

        int[] est0 = bellmanFord(fwd, n, source);
        if (est0 == null) {
            Schedule s = getInfeasible("TimetableBB", (System.nanoTime() - t0) / 1e9);
            s.setTimedOut(false);
            return s;
        }

        Schedule greedy = bestGreedy(n, acts, caps, K, sink, est0, t0);

        int sumDur = 0;
        for (Activity a : acts) if (a != null) sumDur += a.getDuration();
        int conservativeUb = est0[sink] + sumDur + 1;

        // only activities that can reach the sink participate in B&B branching and resource bounds
        List<Integer> realActsList = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (i != source && i != sink && acts[i] != null && acts[i].getDuration() > 0 && affectsSink[i])
                realActsList.add(i);
        }
        int[] realActs = realActsList.stream().mapToInt(Integer::intValue).toArray();

        // check if scheduling everything at its est is already resource-feasible (a lucky easy case)
        Map<Integer, Integer> allEstFixed = new HashMap<>();
        for (int i : realActs) allEstFixed.put(i, est0[i]);
        boolean estLbFeasible = resourceFeasible(allEstFixed, acts, caps, K);

        boolean greedyResourceOk = false;
        if (greedy.isFeasible()) {
            Map<Integer, Integer> gfix = new HashMap<>();
            for (Map.Entry<Integer, Integer> e : greedy.getStartTimes().entrySet()) {
                int i = e.getKey();
                if (acts[i] != null && acts[i].getDuration() > 0)
                    gfix.put(i, e.getValue());
            }
            greedyResourceOk = resourceFeasible(gfix, acts, caps, K);
        }

        int bestMs;
        Schedule bestSchedule;
        if (greedyResourceOk && greedy.getMakespan() > 0) {
            bestMs = greedy.getMakespan();
            bestSchedule = greedy;
            if (estLbFeasible && est0[sink] < bestMs) {
                bestMs = est0[sink];
                bestSchedule = extractSchedule(est0, allEstFixed, n, acts, sink, "TimetableBB",
                                               (System.nanoTime() - t0) / 1e9);
            }
        } else if (estLbFeasible) {
            bestMs = est0[sink];
            bestSchedule = extractSchedule(est0, allEstFixed, n, acts, sink, "TimetableBB",
                                           (System.nanoTime() - t0) / 1e9);
        } else {
            bestMs = conservativeUb;
            bestSchedule = null;
        }

        int[] lstConservative = computeLst(bwd, n, sink, conservativeUb - 1);

        // phase 1a: cp-sgs, only run when the greedy failed or only found the conservative ub
        if (bestSchedule == null || bestMs == conservativeUb) {
            Schedule cp = bestCpGreedy(n, acts, caps, K, source, sink, est0, lstConservative, fwd, bwd, t0);
            if (cp != null) {
                Map<Integer, Integer> cf = new HashMap<>();
                for (Map.Entry<Integer, Integer> e : cp.getStartTimes().entrySet()) {
                    int i = e.getKey();
                    if (acts[i] != null && acts[i].getDuration() > 0)
                        cf.put(i, e.getValue());
                }
                if (resourceFeasible(cf, acts, caps, K) && cp.getMakespan() > 0 && cp.getMakespan() < bestMs) {
                    bestMs = cp.getMakespan();
                    bestSchedule = cp;
                }
            }
        }

        // phase 1b: randomized restart, always run, capped at 5% of budget or 1 second
        double rrBudget = Math.min(timeBudgetSec * 0.05, 1.0);
        Schedule rr = randomCpSgsWarmstart(n, acts, caps, K, source, sink, est0, lstConservative, fwd, bwd, rrBudget, t0);
        if (rr != null && rr.getMakespan() > 0 && rr.getMakespan() < bestMs) {
            Map<Integer, Integer> rf = new HashMap<>();
            for (Map.Entry<Integer, Integer> e : rr.getStartTimes().entrySet()) {
                int i = e.getKey();
                if (acts[i] != null && acts[i].getDuration() > 0)
                    rf.put(i, e.getValue());
            }
            if (resourceFeasible(rf, acts, caps, K)) {
                bestMs = rr.getMakespan();
                bestSchedule = rr;
            }
        }

        // phase 1c: iterative deepening, only run when no reasonable bound was found yet
        if (bestMs == conservativeUb) {
            double idBudget = timeBudgetSec * 0.35;
            Schedule idSched = iterativeDeepening(n, acts, caps, K, sink, est0, fwd, bwd, realActs, conservativeUb, t0, idBudget);
            if (idSched != null && idSched.getMakespan() < bestMs) {
                bestMs = idSched.getMakespan();
                bestSchedule = idSched;
            }
        }

        int initialUb = bestMs - 1;
        int[] lst0 = computeLst(bwd, n, sink, initialUb);
        // dead-end activities (not reaching sink) have no makespan deadline — give them a large LST
        // so timetable propagation and energetic reasoning don't falsely declare infeasibility
        for (int i = 0; i < n; i++) {
            if (!affectsSink[i] && acts[i] != null && acts[i].getDuration() > 0)
                lst0[i] = conservativeUb;
        }
        int[] lstCoeff = new int[n];
        for (int i = 0; i < n; i++) lstCoeff[i] = initialUb - lst0[i];

        int[] estInit = est0.clone();
        int[] lstInit = lst0.clone();
        if (!propagate(estInit, lstInit, n, acts, caps, K, fwd, bwd, new HashMap<>(), true)) {
            double elapsed = (System.nanoTime() - t0) / 1e9;
            if (bestSchedule != null) {
                bestSchedule.setTimedOut(false);
                bestSchedule.setSolveTimeSeconds(elapsed);
                return bestSchedule;
            }
            Schedule s = getInfeasible("TimetableBB", elapsed);
            s.setTimedOut(false);
            return s;
        }

        long budgetNanos = (long) (timeBudgetSec * 1e9);
        Deque<BbState> stack = new ArrayDeque<>();
        stack.push(new BbState(estInit.clone(), lstInit.clone(), new HashMap<>(), fwd, bwd));
        long nodesExplored = 0;

        while (!stack.isEmpty() && (System.nanoTime() - t0) < budgetNanos) {
            BbState s = stack.pop();
            nodesExplored++;
            int[] est = s.est, lst = s.lst;
            Map<Integer, Integer> fixed = s.fixed;
            List<int[]>[] fwdS = s.fwd, bwdS = s.bwd;

            int targetUb = bestMs - 1;
            for (int i = 0; i < n; i++) lst[i] = Math.min(lst[i], targetUb - lstCoeff[i]);
            est = est.clone();
            if (!propagate(est, lst, n, acts, caps, K, fwdS, bwdS, fixed, false)) continue;
            if (est[sink] >= bestMs) continue;
            int elb = energyLb(est, n, acts, caps, K, fixed, affectsSink);
            if (Math.max(est[sink], elb) >= bestMs) continue;

            List<Integer> unscheduled = new ArrayList<>();
            for (int ra : realActs) if (!fixed.containsKey(ra)) unscheduled.add(ra);

            if (unscheduled.isEmpty()) {
                int ms = est[sink];
                if (ms < bestMs && resourceFeasible(fixed, acts, caps, K)) {
                    bestMs = ms;
                    bestSchedule = extractSchedule(est, fixed, n, acts, sink, "TimetableBB",
                                                   (System.nanoTime() - t0) / 1e9);
                    if (verbose) {
                        double el = (System.nanoTime() - t0) / 1e9;
                        System.out.printf("  [%.1fs] New best: %d (nodes=%d)%n", el, bestMs, nodesExplored);
                    }
                }
                continue;
            }

            int[] pair = selectBranchingPair(unscheduled, est, lst, acts, caps, K);
            int bi = pair[0], bj = pair[1];

            if (bi >= 0) {
                int durBi = acts[bi].getDuration();
                int durBj = acts[bj].getDuration();
                // disjunctive branching: either bj finishes before bi starts, or bi finishes before bj
                int[][] pairs = {{bj, bi, durBj}, {bi, bj, durBi}};
                for (int[] p : pairs) {
                    int pred = p[0], succ = p[1], lag = p[2];
                    int[] ce = est.clone(), cl = lst.clone();
                    Map<Integer, Integer> cf = new HashMap<>(fixed);
                    List<int[]>[] cFwd = copyAdj(fwdS);
                    List<int[]>[] cBwd = copyAdj(bwdS);
                    cFwd[pred].add(new int[]{succ, lag});
                    cBwd[succ].add(new int[]{pred, lag});
                    stack.push(new BbState(ce, cl, cf, cFwd, cBwd));
                }
            } else {
                int act = unscheduled.get(0);
                int bestGap = lst[act] - est[act];
                for (int i = 1; i < unscheduled.size(); i++) {
                    int u = unscheduled.get(i);
                    int gap = lst[u] - est[u];
                    if (gap < bestGap) { bestGap = gap; act = u; }
                }
                int lo = est[act], hi = lst[act];
                for (int t = hi; t >= lo; t--) {
                    int[] ce = est.clone(), cl = lst.clone();
                    Map<Integer, Integer> cf = new HashMap<>(fixed);
                    cf.put(act, t);
                    ce[act] = t; cl[act] = t;
                    stack.push(new BbState(ce, cl, cf, fwdS, bwdS));
                }
            }
        }

        double elapsed = (System.nanoTime() - t0) / 1e9;
        boolean stackExhausted = stack.isEmpty() && elapsed < timeBudgetSec;
        if (bestSchedule == null) bestSchedule = getInfeasible("TimetableBB", elapsed);
        bestSchedule.setSolveTimeSeconds(elapsed);
        bestSchedule.setTimedOut(!stackExhausted);
        
        if (verbose) {
            System.out.printf("  Done: makespan=%d, feasible=%b, nodes=%d, time=%.2fs%n",
                              bestSchedule.getMakespan(), bestSchedule.isFeasible(), nodesExplored, elapsed);
        }
        return bestSchedule;
    }

    @SuppressWarnings("unchecked")
    static List<int[]>[] copyAdj(List<int[]>[] src) {
        int n = src.length;
        List<int[]>[] out = (List<int[]>[]) new List<?>[n];
        for (int i = 0; i < n; i++) out[i] = new ArrayList<>(src[i]);
        return out;
    }
}
