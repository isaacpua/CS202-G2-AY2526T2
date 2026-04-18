## Student Team - G2T1

- YANG QUANJUN (qj.yang.2024) - 01458445
- JULIAN DOMINIC LIAW (julian.liaw.2024) - 01464042
- KHOO KAR XING (kx.khoo.2024) - 01457386
- RAYNER SIM ZHI HENG (rayner.sim.2024) - 01509576
- PUA JIN LIT ISAAC (isaac.pua.2024) - 01464777

# RCPSP Solver Suite

Multi-approach solver suite for the Resource-Constrained Project Scheduling Problem (RCPSP). Datasets: `sm_j10` (10-activity) and `sm_j20` (20-activity) from PSPLIB.

---
## How to use the genetic algorithm (Our top performing algorithm and our submission)
```bash
# full benchmark
sh scripts/benchmark.sh --solver genetic --dataset sm_j10,sm_j20 --time-limit 29.5

# benchmark with sm_j10
sh scripts/benchmark.sh --solver genetic --dataset sm_j10 --time-limit 29.5

# benchmark with sm_j20
sh scripts/benchmark.sh --solver genetic --dataset sm_j20 --time-limit 29.5

# single instance
sh scripts/run.sh sm_j10/PSP1.SCH --solver genetic --time-limit 29.5
```

## Quick Start

Start with these two commands from the repo root.

1) Run one instance with Genetic (our best overall algorithm):

```bash
sh scripts/run.sh sm_j10/PSP1.SCH --solver genetic --time-limit 29.5
```

```bat
scripts\run.bat sm_j10\PSP1.SCH --solver genetic --time-limit 29.5
```

2) Benchmark all 3 solvers on both datasets (j10 and j20):

```bash
sh scripts/benchmark.sh --solver all --dataset sm_j10,sm_j20 --time-limit 29.5
```

```bat
scripts\benchmark.bat --solver all --j10-dir sm_j10 --j20-dir sm_j20 --time-limit 29.5
```

Analyse all three against OR-Tools baseline:

```bash
python analysis/run_all.py
```

Each script handles compiling and running automatically. Results are written to `results/`.

---
### Prerequisites

- Java JDK installed (`javac` and `java` available in PATH)
- Run commands from the repository root

#### Benchmark options

For `scripts/benchmark.sh` (Linux/macOS/WSL), you can pass datasets as directories using `--dataset`.

- `--time-limit <seconds>`
  - Per-instance time limit
  - Default: `29.5`
- `--threads <n>`
  - Number of parallel threads
  - Default: solver/main default
- `--dataset <dir1[,dir2]>`
  - Comma-separated dataset directories for `scripts/benchmark.sh`
  - 1 directory runs only `j10`; 2 directories run `j10,j20` (mapped in order)
  - Max supported today: 2 directories
- `--j10-dir <path>`
  - Path to j10 dataset directory
  - Default: `sm_j10`
- `--j20-dir <path>`
  - Path to j20 dataset directory
  - Default: `sm_j20`
- `--solver <all|mns|genetic|grpw|mns,genetic>`
  - Select one or more solvers
  - Default: `all`

#### Benchmark outputs
Depending on selected solver(s), these files are written:
- `results/results_mns.csv`
- `results/results_genetic.csv`
- `results/results_grpw.csv`

### 2) Run solver(s) on one instance

#### Linux/macOS/WSL (.sh)

Either form is accepted:

```bash
sh scripts/run.sh --instance sm_j10/PSP1.SCH [options]
sh scripts/run.sh sm_j10/PSP1.SCH [options]
```

#### Windows (.bat)

Either form is accepted:

```bat
scripts\run.bat --instance sm_j10\PSP1.SCH [options]
scripts\run.bat sm_j10\PSP1.SCH [options]
```

#### Single-instance options

- `--time-limit <seconds>`
  - Per-instance time limit
  - Default: `29.5`
- `--threads <n>`
  - Number of parallel threads
- `--solver <all|mns|genetic|grpw|mns,genetic>`
  - Select one or more solvers
  - Default: `all`

#### Single-instance examples

Run all solvers on one instance:

```bash
sh scripts/run.sh sm_j10/PSP1.SCH
```

```bat
scripts\run.bat sm_j10\PSP1.SCH
```

Run only Genetic:

```bash
sh scripts/run.sh sm_j10/PSP1.SCH --solver genetic --time-limit 29.5
```

```bat
scripts\run.bat sm_j10\PSP1.SCH --solver genetic --time-limit 29.5
```

Run only GRPW:

```bash
sh scripts/run.sh sm_j10/PSP1.SCH --solver grpw
```

```bat
scripts\run.bat sm_j10\PSP1.SCH --solver grpw
```

#### Single-instance outputs

Depending on selected solver(s), these files are written:
- `results/single_mns.txt`
- `results/single_genetic.txt`
- `results/single_grpw.txt`

Each `.txt` output contains one line with assigned start times for jobs 1..n as space-separated values.
Example:
- `0 3 3 6 8 10 11 13 16 18`

#### Help

Show script help:

```bash
sh scripts/benchmark.sh --help
sh scripts/run.sh --help
```

```bat
scripts\benchmark.bat --help
scripts\run.bat --help
```

---

## Codebase structure

```
/model          universal object model + SCH parser (shared by all approaches)
/ortools        CP-SAT exact solver (baseline)
/MNS            branch-and-bound
/GRPW           GRPW priority-rule heuristic
/genetic        genetic algorithm
/results        benchmark CSVs and single-run TXT schedules
/analysis       Python / NumPy analysis scripts
/sm_j10         270 benchmark instances (10 real activities)
/sm_j20         270 benchmark instances (20 real activities)
```

Every approach folder implements its own solver but imports the object model from `/model`. No approach defines its own data classes.

---

## GRPW timetable branch-and-bound (`/GRPW`)

Branch-and-bound solver using a GRPW priority rule for warm-starts, combined with
temporal arc-consistency, timetable (compulsory-part) propagation, and energetic
reasoning. Warm starts come from a GRPW-biased serial SGS plus random restarts;
the main search uses precedence binary branching on the most resource-conflicting
unordered pair, with dynamic LST tightening and iterative-deepening UB widening.

**Internals:**
- `grpw.Instance` / `grpw.Activity` — internal representation keyed by integer id
- `grpw.Solver.solveCp(Instance, double timeBudgetSec, boolean verbose)` — entry point
- `grpw.Main` — CLI that parses `.SCH` via `rcpsp.io.SchParser`, bridges to the internal
  representation, runs the solver in a thread pool, and writes the unified CSV

**Running (via unified scripts):**

```bash
# full benchmark
sh scripts/benchmark.sh --solver grpw --dataset sm_j10,sm_j20 --time-limit 29.5

# single instance
sh scripts/run.sh sm_j10/PSP1.SCH --solver grpw --time-limit 29.5
```

## MNS (Branch-and-bound, `/MNS`)

A chronological depth-first search branch-and-bound solver. Uses forward scheduling, pruning paths where the accumulated start times + critical path exceed the current best bounding makespan (dynamic `EST` and `CP` bounding). 
To isolate faults, the solver is invoked by the benchmarker in a subprocess for each individual graph.

**Internals:**
- `MNS.Solver` / `MNS.Solver.SearchSolver` — Custom DFS scheduling and pruning representations. Outputs comma-separated optimal start times. 
- `MNS.BenchmarkMain` — Benchmark driver that parses CLI arguments, accepts `--instance` or lists the datasets, and runs the `MNS.Solver` main class in isolated subprocesses.

**Running (plain `javac` / `java`):**

```bash
# create the output directory
mkdir -p MNS/out

# compile (MNS sources + shared model sources)
javac -d MNS/out \
  MNS/src/MNS/Solver.java \
  MNS/src/MNS/BenchmarkMain.java \
  model/src/rcpsp/model/Activity.java \
  model/src/rcpsp/model/RCPSPInstance.java \
  model/src/rcpsp/io/SchParser.java

# run on both datasets with a 29.5s per-instance budget
java -cp MNS/out MNS.BenchmarkMain --datasets j10,j20 --time-limit 29.5 --output results/results_mns.csv

# run on a single specific problem instance
java -cp MNS/out MNS.BenchmarkMain --instance sm_j10/PSP1.SCH --time-limit 29.5

# alternatively, use unified scripts:
sh scripts/benchmark.sh --solver mns --dataset sm_j10,sm_j20 --time-limit 29.5
sh scripts/run.sh sm_j10/PSP1.SCH --solver mns --time-limit 29.5
```

## Genetic algorithm (`/genetic`)

A Genetic Algorithm (GA) solver that evolves a population over multiple generations to improve schedule quality. Each individual is a priority list decoded by a Serial Schedule Generation Scheme (SGS) to produce a feasible schedule and makespan. Initialization uses randomized topological orders to preserve precedence feasibility, then tournament selection, order-based crossover (OX), swap mutation, and elitism are applied each generation.

**Internals:**
- `Individual` — Priority-list chromosome (permutation of activity IDs) with cached makespan evaluation.
- `GeneticSolver.decode(int[] priorityList)` — Serial SGS decoder that maps the priority list to the earliest possible start times while respecting both precedence and resource constraints.
- `initPopulation` — Generates the initial population using randomized topological sorting to guarantee that every individual starts as a precedence-feasible permutation.
- `Tournament Selection` — Selection strategy used to pick parents from a subset for reproduction based on makespan.
- `Crossover` — Order-based Crossover (OX) that preserves sub-sequences from one parent and the relative order of remaining activities from the other, preventing duplicate or missing genes.
- `Mutation` — Swap mutation that randomly interchanges two activities in the priority list to maintain genetic diversity.
- `Elitism` — Carries over the top 5% of the current population to the next generation to prevent the loss of the best solutions found.
- `Termination` — The evolution stops when the time budget is exhausted, the maximum generation count is reached, or no improvement is observed for 100 consecutive generations.

**Running (via unified scripts):**

```bash
# full benchmark
sh scripts/benchmark.sh --solver genetic --dataset sm_j10,sm_j20 --time-limit 29.5

# single instance
sh scripts/run.sh sm_j10/PSP1.SCH --solver genetic --time-limit 29.5
```


**CLI flags (direct `genetic.Main` usage):**

| Flag | Default | Description |
|---|---|---|
| `--instance`, `-i <path>` | (none) | Solve a single `.SCH` instance instead of entire datasets |
| `--datasets <j10,j20>` | `j10,j20` | Which datasets to solve |
| `--j10-dir <path>` | `sm_j10` | Path to j10 `.SCH` directory |
| `--j20-dir <path>` | `sm_j20` | Path to j20 `.SCH` directory |
| `--threads <n>` | CPU count | Parallel instances |
| `--time-limit`, `-t <sec>` | `29.5` | Per-instance time budget |
| `--output`, `-o <path>` | `results/results_genetic.csv` | Results CSV output path |

**CSV status mapping (general):**
- `SOLVED`: feasible schedule found without timeout
- `INFEASIBLE`: solver did not find a feasible schedule and did not time out
- `TIMEOUT`: time budget reached (may still include a feasible incumbent)

---

## Results (`/results`)

Benchmark runs write CSV files, and single-instance runs write TXT schedule lines.

Benchmark CSV schema (see `results/template.csv`):

```
dataset,instance,n_activities,makespan,status,solve_time,timed_out
```

| Column | Description |
|---|---|
| `dataset` | `j10` or `j20` |
| `instance` | filename without extension (e.g. `PSP1`) |
| `n_activities` | number of real activities |
| `makespan` | best makespan found, `-1` if infeasible |
| `status` | solver-specific status string |
| `solve_time` | wall time in seconds |
| `timed_out` | `true` / `false` |

The OR-Tools run (`results/results_ortools.csv`) serves as the optimality baseline for comparison.

Single-instance outputs from `scripts/run.sh` and `scripts/run.bat` are:
- `results/single_mns.txt`
- `results/single_genetic.txt`
- `results/single_grpw.txt`

---

## Analysis (`/analysis`)

Python scripts for comparing solver results against OR-Tools baseline. Run from the repo root.

### Run all solvers at once

```bash
python analysis/run_all.py
```

Runs `num_optimal` and `analysis` for all three solvers (MNS, GRPW, Genetic) across both datasets in one command. Uses `results/results_ortools.csv` as the baseline automatically. Missing result files are skipped.

### Scripts

| Script | Purpose |
|---|---|
| `analysis/run_all.py` | Run all analyses for MNS, GRPW, and Genetic in one command |
| `analysis/num_optimal.py` | Count exact-optimal matches vs OR-Tools OPTIMAL rows (`num_optimal`) |
| `analysis/check_no_better_than_ortools.py` | Ensure no algorithm result is better than OR-Tools OPTIMAL |
| `analysis/analysis.py` | Dataset summary: average makespan, timing stats, and mismatched instances |

### `num_optimal.py`

Compute `num_optimal` for `j10`, `j20`, or both from one CSV.

```bash
python analysis/num_optimal.py --results results/results_grpw.csv --dataset both
```

### `check_no_better_than_ortools.py`

Check for suspicious cases where result makespan is lower than OR-Tools OPTIMAL.

```bash
python analysis/check_no_better_than_ortools.py --results results/results_grpw.csv --dataset both
```

If suspicious rows exist, this script exits with code `2` (useful for CI checks).

### `analysis.py`

Compute per-dataset summary with your average definition:

`average makespan = total feasible makespan (includes timeout incumbents) / number of feasible rows`.

Also reports min/max/average solve time per instance and mismatched instances vs OR-Tools OPTIMAL.

```bash
python analysis/analysis.py --results results/results_grpw.csv --dataset both
```

## Universal model (`/model`)

Shared contract between the parser and every solver.

| Class | Purpose |
|---|---|
| `rcpsp.model.Activity` | id, duration, successors, per-resource demands |
| `rcpsp.model.RCPSPInstance` | activity map, resource capacities, sink id |
| `rcpsp.model.Schedule` | start-time map, makespan, solver metadata |
| `rcpsp.io.SchParser` | parses `.SCH` files into `RCPSPInstance` |

### Loading instances

```java
RCPSPInstance inst = SchParser.parse(Path.of("sm_j10/PSP1.SCH"));

List<RCPSPInstance> all = SchParser.parseAllInDirectory(Path.of("sm_j10"));
```

### Traversing an instance

```java
for (Activity act : inst.getActivities().values()) {
    int id      = act.getId();
    int dur     = act.getDuration();
    int[] succs = act.getSuccessors();  // finish-to-start precedences
    int demand  = act.demandAt(r);      // demand on resource r (0-indexed)
}

int[] caps = inst.getResourceCapacities(); // caps[r] = capacity of resource r
int   sink = inst.getSink();               // id of the end dummy activity
```

### Writing a solver against the model

```java
RCPSPInstance inst = SchParser.parse(path);

// ... your scheduling logic ...

Schedule result = new Schedule(startTimesMap, makespan, feasible);
result.setSolverName("MyAlgorithm");
result.setSolveTimeSeconds(elapsed);
result.setTimedOut(false);
```

`Schedule.isFeasible()` is true when a valid assignment was found. `Schedule.getMakespan()` returns -1 if infeasible.

---

## OR-Tools solver (`/ortools`)

CP-SAT exact solver used as the **baseline**. Translates the instance into a CP-SAT model in three steps.

**1. Interval variable per activity**

```java
int horizon = activities.stream().mapToInt(Activity::getDuration).sum();

IntVar      start    = model.newIntVar(0, horizon, "s_" + id);
IntVar      end      = model.newIntVar(0, horizon, "e_" + id);
IntervalVar interval = model.newIntervalVar(start, LinearExpr.constant(duration), end, "i_" + id);
```

**2. Precedence constraints**

```java
model.addLessOrEqual(ends.get(id), starts.get(succ)); // end-before-start for every successor
```

**3. Cumulative resource constraints**

```java
model.addCumulative(capacities[r]).addDemands(intervalsUsingR, demandsOnR);
```

**Objective:** minimise makespan (finish time of the sink activity).

```java
model.minimize(ends.get(sink));
```

**Running:**

```bash
mvn -f ortools/pom.xml compile exec:java -Dexec.mainClass=ortools.Main -Dexec.args="--datasets j10,j20 --time-limit 29.5 --output results/results_ortools.csv"
```