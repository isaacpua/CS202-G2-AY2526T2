# Complexity Summary — All Solvers

## Time Complexity

| Solver | Complexity | Dominant Operation |
|--------|-----------|-------------------|
| **MNS** | O(B · n² · d_max² · K) | `earliestFeasible` called per candidate per DFS node |
| **GRPW** | O(B · n³ · K) | Energetic reasoning: O(n²) interval pairs × O(n) activities × K resources |
| **Genetic** | O(G · P · n² · d_max² · K) | Serial SGS decode per child per generation |

## Space Complexity

| Solver | Complexity | Dominant Structure |
|--------|-----------|-------------------|
| **MNS** | O(K · T + n) | Single shared resource profile `used[K][T]`; undone per backtrack |
| **GRPW** | O(B · (n + E) + K · T) | Adjacency lists copied at every branch node |
| **Genetic** | O(P · n + T · K) | Population storage + one resource profile per decode |

## Variable Definitions

| Symbol | Meaning |
|--------|---------|
| `n` | Number of activities including source and sink |
| `E` | Number of precedence edges |
| `K` | Number of renewable resources |
| `T` | Maximum possible time any activity could be scheduled to start |
| `d_max` | Maximum activity duration |
| `B` | Branch-and-bound nodes explored (time-limited) |
| `P` | Genetic population size |
| `G` | Genetic generations (time-limited or early-stop at 100) |

## Key Observations

```
Time (worst case, theoretical):   GRPW > MNS ≈ Genetic
Space:                             GRPW > Genetic > MNS
```

- **MNS** has the best space efficiency — uses a single in-place resource profile with `place`/`unplace` undo, so space is constant regardless of search depth.
- **GRPW** has the highest theoretical time cost per node (O(n³·K) from energetic reasoning) but its strong propagation prunes the search tree aggressively, often outperforming MNS in practice on harder instances.
- **Genetic** avoids exponential search entirely — G and P are fixed budgets, giving predictable runtime at the cost of solution quality (no optimality guarantee).
- For PSPLIB j10/j20 (n ≤ 22, K = 4, T ≤ ~200), all three solvers are fast per instance; the time limit is the practical bottleneck, not theoretical complexity.
