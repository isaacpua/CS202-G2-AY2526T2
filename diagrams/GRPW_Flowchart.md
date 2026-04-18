```mermaid
flowchart LR
    Score["Score Tasks by GRPW"]
    
    Score --> Warmup["Phase 1: Warm-up<br/>(Greedy, Rand. Restarts, Iterative Deepening)"]
    
    Warmup --> Branch["Phase 2: Exact Search<br/>Branch on 2 Most Conflicting Tasks"]
    
    Branch --> Checks{"Pass Pruning?<br/>1. Time (EST ≤ LST)<br/>2. Timetable (Usage ≤ Cap)<br/>3. Energy (Work ≤ Cap)"}
    
    Checks -- "No" --> Prune["PRUNE"]
    Checks -- "Yes" --> Explore["Explore Branch"]
    
    Prune --> CheckEnd{"Status?"}
    Explore --> CheckEnd
    
    CheckEnd -- "More Branches" --> Branch
    CheckEnd -- "Timeout" --> Best(["Return Best Found"])
    CheckEnd -- "All Explored" --> Optimal(["Return Provably Optimal"])
```
