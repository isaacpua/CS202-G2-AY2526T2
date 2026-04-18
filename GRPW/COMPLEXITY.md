# GRPW Timetable Branch-and-Bound — Complexity Analysis

## Notation

| Symbol | Meaning |
|--------|---------|
| `n` | Total activities including source and sink (`N_real + 2`) |
| `E` | Number of precedence edges |
| `K` | Number of renewable resources |
| `T` | Scheduling horizon ≈ Σ durations (worst case O(n · d_max)) |
| `d_max` | Maximum activity duration |
| `B` | Branch-and-bound nodes explored (bounded by time limit in practice) |

---

## Per-Component Analysis

### Graph construction (`buildAdj`)
- **Time:** O(n + E)
- **Space:** O(n + E)

Builds forward and backward adjacency lists by iterating over all activities and their successors once.

---

### Initial EST — Bellman-Ford (`bellmanFord`)
- **Time:** O(n · E)
- **Space:** O(n)

Standard longest-path Bellman-Ford on the precedence DAG. Runs at most `n − 1` relaxation passes, each scanning all edges.

---

### LST computation (`computeLst`)
- **Time:** O(n · E)
- **Space:** O(n)

Same Bellman-Ford run backwards from the sink with a given upper bound.

---

### Temporal arc-consistency (`temporalAc`)
- **Time:** O(n · E) per call
- **Space:** O(n)

Queue-based propagation. Each activity enters the queue at most once per domain change; domains can only tighten, so total queue entries are bounded by O(n). Each dequeue scans all incident edges.

---

### Timetable propagation (`timetablePropagate`)
- **Time:** O(n · K · T) to build the mandatory-part profile + O(n · T · K · d_max) to sweep EST/LST for each activity → **O(n · K · T · d_max)** per call
- **Space:** O(K · T)

Builds a K × T usage profile from compulsory parts, then for each unfixed activity scans time slots to find the earliest/latest feasible placement.

---

### Energetic reasoning (`energeticReasoning`)
- **Time:** O(n² · n · K) = **O(n³ · K)** per call

  There are O(n) distinct EST breakpoints and O(n) distinct LST+d breakpoints, giving O(n²) interval pairs (a, b). For each pair and each resource, the inner loop visits all O(n) unfixed activities.
- **Space:** O(n)

---

### Fixed-point propagation (`propagate`)
- **Time:** O(iter_max · (n·E + n·K·T·d_max + n³·K)) per call, capped at 50 iterations → **O(n³ · K)** dominant term
- **Space:** O(K · T)

Interleaves temporal AC, timetable propagation, and energetic reasoning until convergence or the 50-iteration cap.

---

### Serial SGS warm-start (`sgs` / `forwardGreedy`)
- **Time:** O(n · T · K · d_max)
- **Space:** O(K · T + n)

Schedules each activity in priority order. For each activity, scans time slots until resource capacity allows placement, checking K resources over d_max slots per candidate time. Usage array is K × T.

---

### CP-SGS (`cpSgs`)
- **Time:** O(n · (T · K · d_max + n · E)) — placement loop plus a `temporalAc` call after each fix
- **Space:** O(K · T + n)

Like SGS but re-runs arc-consistency after fixing each activity's start time.

---

### Randomised restart warm-start (`randomCpSgsWarmstart`)
- **Time:** O(R · n · (T · K · d_max + n · E)) where R = number of restarts within the budget (≈ 5 % of total time limit)
- **Space:** O(K · T + n)

Repeatedly samples a GRPW-biased topological order and calls `cpSgs`. Best makespan is kept.

---

### Iterative deepening (`iterativeDeepening`)
- **Time:** O(UB_range · (n³ · K + B_per_level · n²)) bounded by the 35 % time budget
- **Space:** O(B_per_level · n) for the DFS stack at the current UB level

Steps the makespan upper bound from the EST lower bound upward; at each level runs a brief DFS using `propagate` + minimum-gap branching.

---

### Branching pair selection (`selectBranchingPair`)
- **Time:** O(n² · K) per call
- **Space:** O(1)

Scans all pairs of unscheduled activities for temporal overlap; scores each conflicting pair by weighted resource overlap window.

---

## Overall Solver (`solveCp`)

### Time complexity
```
O(B · (n³·K + n²·K + n·E))
```
Each of the B nodes explored requires:
- `propagate`: O(n³ · K) — dominant
- `selectBranchingPair`: O(n² · K)
- adjacency copy on branch: O(n + E)

B is exponential in the worst case but is hard-capped by the time budget (default 29.5 s).

**Warm-start phases (run once before B&B):**

| Phase | Cost |
|-------|------|
| Bellman-Ford EST/LST | O(n · E) |
| GRPW greedy SGS | O(n · T · K · d_max) |
| CP-SGS | O(n · (T·K·d_max + n·E)) |
| Randomised restarts (5 % budget) | O(R · n · T · K · d_max) |
| Iterative deepening (35 % budget, only if no UB yet) | O(budget-limited) |

---

### Space complexity
```
O(B · (n + E + K·T))
```

Each B&B node on the stack stores:
- `est[n]` and `lst[n]` arrays: O(n)
- `fixed` map: O(n) entries
- `fwd`/`bwd` adjacency lists (copied on every branch): O(n + E)

The timetable profile (K × T) is allocated locally during propagation and not kept on the stack, but K · T dominates the per-call working memory.

**Dominant space terms:**

| Structure | Size |
|-----------|------|
| B&B stack (est/lst per node) | O(B · n) |
| Adjacency copies per node | O(B · (n + E)) |
| Timetable profile (working memory) | O(K · T) |
| Warm-start usage array | O(K · T) |

In practice for PSPLIB j10/j20 instances (n ≤ 22, E ≤ ~60, K = 4, T ≤ ~200), all terms are small and memory is not a bottleneck.
