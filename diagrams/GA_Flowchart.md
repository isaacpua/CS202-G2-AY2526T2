```mermaid
flowchart LR
    FindBest["Find Best Individual MakeSpan"] --> CompareBest{"Compare Against<br>Overall Best"}
    CompareBest -- Improvement Found --> UpdateBest["Update Overall Best"]
    CompareBest -- No Improvement --> CheckCount{"No Improvement<br>for 100<br>Generations?"}
    UpdateBest --> CheckCount
    CheckCount -- Yes --> End(["Stop - Limit Reached"])
    SelectParents["Select 2 Parents from<br>Best of Random Subset"] --> Crossover["Preserve Contiguous<br>Subsequence from Parent 1<br>Fill Rest from Parent 2"]
    Crossover --> MutationCheck{"Apply Mutation?"}
    MutationCheck -- Yes --> Mutate["Swap 2 Random Activities"]
    Mutate --> AddToNext["Add to Next Generation"]
    MutationCheck -- No --> AddToNext
    AddToNext --> PopComplete{"All Individuals<br>Generated?"}
    PopComplete -- No --> SelectParents
    PopComplete -- Yes --> GenLoop{"New Generation"}
    CheckCount --> PreserveBest["top 5 percent from current generation<br>"] & SelectParents
    GenRand["Generate randomized priority lists for 1st generation using Topological sort<br>"] --> n1["Use priority list to create schedule by:<br>1. finding earliest time after predecessors<br>2. find available time with enough resources"]
    Start(["Start"]) --> GenRand
    PreserveBest --> GenLoop
    n1 --> FindBest
    GenLoop --> n1
```
