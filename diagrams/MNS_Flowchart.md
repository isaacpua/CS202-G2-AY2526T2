```mermaid
---
config:
  layout: elk
---
flowchart LR
 subgraph Phase_1["Phase 1: Greedy Construction"]
        A["Start"]
        B["Build Topological Order"]
        C{"Cycle detected?"}
        D["Invalid job dependencies: return -1"]
        E["Compute Critical Path (cp) backward"]
        F["Greedy schedule based on cp"]
  end
 subgraph Phase_2["Phase 2: Branch and Bound"]
        M["Start DFS Branch-and-Bound by precedence-ready activities (order: earliest start, cp, duration)"]
        P["Compute Lower Bound = max(cp + global energy bound)"]
        Q{"Lower Bound >= Incumbent?"}
        R["Prune Branch"]
        S["Schedule all activities"]
        T["Update Incumbent if better"]
        U{"All branches explored?"}
        V["Return Best Schedule"]
        W["End"]
  end
    A --> B
    B --> C
    C -- Yes --> D
    C -- No --> E
    E --> F
    M --> U
    P --> Q
    Q -- Yes --> R
    R --> U
    Q -- No --> S
    S --> T
    T --> U
    U -- No --> P
    U -- Yes --> V
    V --> W
    F --> M

     A:::phase1
     B:::phase1
     C:::phase1
     D:::phase1
     E:::phase1
     F:::phase1
     M:::phase2
     P:::phase2
     Q:::phase2
     R:::phase2
     S:::phase2
     T:::phase2
     U:::phase2
     V:::phase2
     W:::phase2
    classDef phase1 stroke:#2dd4bf,fill:#f0fdfa
    classDef phase2 stroke:#818cf8,fill:#eef2ff
```