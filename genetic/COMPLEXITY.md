# Genetic Algorithm — Complexity Analysis

## Notation

| Symbol | Meaning |
|--------|---------|
| `n` | Total activities (including source and sink) |
| `E` | Number of precedence edges |
| `K` | Number of renewable resources |
| `T` | Scheduling horizon = Σ durations + 1 |
| `d_max` | Maximum activity duration |
| `P` | Population size |
| `G` | Number of generations (up to `maxGenerations`, or early-stop at 100 with no improvement) |

---

## Per-Component Analysis

### Predecessor map (`calculatePredecessors`)
- **Time:** O(n + E)
- **Space:** O(n + E)

Iterates over all activities and their successor lists once to invert the edges.

---

### Topological random order (`generateTopologicalRandomOrder`)
- **Time:** O(n + E)
- **Space:** O(n)

BFS-style topological generation. Each activity and each edge is visited once. A random index is drawn from the ready list at each step.

---

### Population initialisation (`initPopulation`)
- **Time:** O(P · (n + E))
- **Space:** O(P · n)

Generates P independent topological random orderings.

---

### Serial SGS decode (`decode`)
- **Time:** O(n² + n · T · d_max · K)

  The outer `while` loop runs `n` times (one activity scheduled per iteration). Each iteration scans the full priority list to find the next ready activity — O(n) — then scans time slots to find a feasible start — O(T · d_max · K). Checking predecessors per candidate is O(E/n) amortised.

  Dominant term: **O(n · T · d_max · K)**

- **Space:** O(T · K) for the `usage[T][K]` resource profile + O(n) for tracking start/finish times

---

### Evaluate (`evaluate`)
- **Time:** O(n · T · d_max · K) — just calls `decode`
- **Space:** O(T · K)

Results are cached on the `Individual` object so each chromosome is decoded at most once.

---

### Tournament selection (`tournamentSelection`)
- **Time:** O(1) — fixed tournament size of 3 with cached makespans
- **Space:** O(1)

---

### Order-based crossover (`crossover`)
- **Time:** O(n²)

  Copies a random segment from parent 1 in O(n). Then for each gene in parent 2, calls `contains` which is an O(n) linear scan of the child array — O(n) genes × O(n) scan = O(n²).
- **Space:** O(n)

---

### Mutation (`mutate`)
- **Time:** O(1) — swaps two random positions
- **Space:** O(1)

---

### Population sort (per generation)
- **Time:** O(P · log P) comparisons × O(n · T · d_max · K) per uncached evaluation

  All evaluations are cached after the first decode, so sorting itself is O(P · log P) once makespans are known.

---

## Overall Solver

### Time complexity
```
O(P · (n + E)                            — initialisation
  + G · (P · log P                        — sort per generation
       + P · n · T · d_max · K            — decode new children
       + P · n²))                          — crossover per child
```

Since `T = O(n · d_max)`:
```
O(G · P · n² · d_max² · K)
```

The decode dominates when `T` and `d_max` are large; crossover dominates for small instances. In practice `G` is capped by the 29.5 s time limit or the 100-generation no-improvement early stop.

**Elitism note:** the top `P/20` individuals are carried over each generation without re-evaluation (cached makespan). Only the `P - P/20` new children require a fresh `decode` call.

---

### Space complexity
```
O(P · n  +  T · K)
```

| Structure | Size |
|-----------|------|
| Population (P chromosomes of length n) | O(P · n) |
| `usage[T][K]` profile inside `decode` (one at a time) | O(T · K) |
| `predecessors` map | O(n + E) |
| `startTimesMap`, `activityFinishes` per decode | O(n) |

The resource profile `usage[T][K]` is allocated fresh for each `decode` call and not retained between calls, so only one profile exists in memory at a time. Total space is dominated by the population storage **O(P · n)** and the profile **O(T · K)**.

---

## Notable inefficiency: `crossover` is O(n²)

The `contains` check inside crossover is a linear scan of the child array rather than a hash set lookup. This makes each crossover O(n²) instead of O(n). For the small PSPLIB instances (n ≤ 22) this is negligible, but would matter at larger scales.
