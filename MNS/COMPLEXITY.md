# Branch-and-Bound — Complexity Analysis

## Notation

| Symbol | Meaning |
|--------|---------|
| `n` | Number of activities including source and sink (total nodes `m = n`) |
| `E` | Number of precedence edges |
| `K` | Number of renewable resources |
| `T` | Scheduling horizon = Σ durations (worst case O(n · d_max)) |
| `d_max` | Maximum activity duration |
| `B` | DFS nodes explored (bounded by the 29.5 s time limit in practice) |

---

## Per-Component Analysis

### Instance construction (`Instance.fromModel`)
- **Time:** O(m · (E/m + K)) = O(E + m · K)
- **Space:** O(m · K + E)

Iterates over all activities to build `succ`, `pred`, `dur`, `req` arrays.

---

### Topological sort (`buildTopologicalOrder`)
- **Time:** O(m + E)
- **Space:** O(m)

Standard BFS-based Kahn's algorithm.

---

### Reachability to sink (`computeAffectsSink`)
- **Time:** O(m + E)
- **Space:** O(m)

Reverse BFS from the sink to mark all ancestors.

---

### Critical path to sink (`computeCriticalPathToSink`)
- **Time:** O(m + E)
- **Space:** O(m)

Single backward pass over the topological order; each edge visited once.

---

### Global energy lower bound (`computeGlobalEnergyLb`)
- **Time:** O(m · K)
- **Space:** O(1)

For each resource, sums `duration × demand` over all activities.

---

### Earliest feasible start (`earliestFeasible`)
- **Time:** O(T · d_max · K) worst case per call

  Scans candidate start times from EST up to `maxStart`. For each candidate `t`, checks K resources over `d_max` time slots. Uses a jump-forward on the first conflict, so average-case is much better.
- **Space:** O(1)

---

### Apply / undo resource usage (`applyUsage`)
- **Time:** O(d_max · K)
- **Space:** O(1)

Writes ±demand into the K × T profile over the activity's duration.

---

### Initial greedy schedule (`buildInitialSchedule`)
- **Time:** O(n² + n · T · d_max · K)

  Outer loop runs `n` times. Each iteration scans all `m` nodes to pick the highest-CP eligible activity (O(n)), computes EST from predecessors (O(E/n) amortised), then calls `earliestFeasible` (O(T · d_max · K)).
- **Space:** O(K · T) for the resource profile

---

### Lower bound per DFS node (`computeLowerBound`)
- **Time:** O(m + E)
- **Space:** O(m) for `lbEs`

One forward pass over the topological order, propagating earliest start times and taking max with the precomputed `cpToSink` values.

---

### DFS node expansion (`dfs`)
Per node, the work is:

| Step | Cost |
|------|------|
| `computeLowerBound` | O(m + E) |
| Collect eligible candidates | O(m · E/m) = O(E) |
| `earliestFeasible` per candidate | O(n · T · d_max · K) |
| Insertion sort candidates | O(n²) |
| `place` / `unplace` per child | O(E/n + d_max · K) each |

**Dominant cost per node: O(n · T · d_max · K)**

---

## Overall Solver

### Time complexity
```
O(n · T · d_max · K  +  B · n · T · d_max · K)
  = O(B · n · T · d_max · K)
```

- The `O(n · T · d_max · K)` one-time setup cost (initial greedy) is dominated by the search.
- Each of the B DFS nodes costs O(n · T · d_max · K) to expand.
- B is exponential in the worst case but is hard-capped by the 29.5 s time limit.

Substituting T = O(n · d_max):

```
O(B · n² · d_max² · K)
```

For PSPLIB j10/j20 (n ≤ 20, K = 4, d_max ≤ ~15), the per-node cost is small and B is the dominant factor.

---

### Space complexity
```
O(K · T  +  m)
```

| Structure | Size |
|-----------|------|
| Resource usage profile `used[K][T]` | O(K · T) |
| `starts`, `scheduled`, `remPred`, `lbEs` arrays | O(m) |
| Topological order, critical path arrays | O(m) |
| DFS call stack depth | O(n) frames |
| Per-frame candidate arrays | O(n) |

Unlike GRPW, this solver does **not** copy the resource profile or adjacency lists per node — it uses a single shared `used` array with `place`/`unplace` to undo changes. This makes the space complexity **O(K · T + m)** regardless of search depth, which is a key advantage over approaches that snapshot state per node.
