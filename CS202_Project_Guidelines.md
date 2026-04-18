# CS202 Group Project Submission Guidelines  
**Optimising Resource-Constrained Scheduling**

---

## 1. What to Submit

Each group submits one zip archive named `GroupXX_CS202_Project.zip` containing three items:

- **Code** — all source files plus a `README.md`
- **Report** — 6 to 10 pages, submitted as PDF
- **Slides** — 8 to 12 slides, submitted as PDF or PPTX

One member submits on behalf of the group.  
All members' names and student IDs must appear in the report and README.

---

## 2. Code

- Print start times for activities 1 through N to stdout, separated by comma.
- Must finish within 30 seconds — output returned after the deadline scores zero
- Must produce a valid schedule — any constraint violation scores zero
- Standard library only; no external optimisation libraries such as OR-Tools or Gurobi
- Any programming language is acceptable; state the exact run command in your README

**Example:**
```
python solver.py j301_1.sm
```

### Input Format

- The first line contains two integers `N` and `R`, representing:
  - `N`: number of jobs
  - `R`: number of resource types

- The next `N + 2` lines describe precedence relations:
  - Each line begins with a job index `i` and an integer `c`
  - Followed by `c` integers listing the immediate successors of `i`
  - Jobs are indexed from `0` to `N + 1`
    - `0`: dummy source
    - `N + 1`: dummy sink

- The next `N + 2` lines describe durations and resource requirements:
  - Each line contains:
    - job index `j`
    - duration `d`
    - `R` integers for resource usage per time unit

- The last line contains `R` integers giving the capacity of each resource

### Output Format

Print the start times of jobs `1` through `N` separated by commas.

**Example:**
```
0, 0, 0, 6, 1, 4, 9, 9, 18, 20
```

If there is no feasible schedule, print:
```
-1
```

---

## 3. Report

Suggested sections:

- **Problem Definition** — restate RCPSP formally in your own words
- **Algorithm Design** — describe your approach with pseudocode or diagram
- **Complexity Analysis** — time and space complexity with justification
- **Experiments** — makespan results on J10 and J20 compared to best-known values
- **Discussion** — strengths, failure cases, and design trade-offs

---

## 4. Slides

- Motivation and problem statement
- Algorithm walkthrough with a small worked example
- Experimental results and key findings
- Conclusion

---

## 5. Grading

- Code: **40%**
- Report: **35%**
- Slides: **25%**

Within code, correctness and solution quality are the main criteria.

The grading script runs your solver on:
- J10
- J20
- Additional unseen instances

Do not over-fit to the provided datasets.

**Important:**
- Resource limits are hard constraints — must not be exceeded
- Minimising resource usage is NOT the objective
- Only makespan matters

---

## 6. Common Questions

### Do we need to find the optimal solution?
No. You are not expected to solve all instances optimally.  
Good heuristics that reliably finish within 30 seconds are sufficient.

### What algorithms can we use?
Anything you can understand and explain:
- Priority-rule heuristics
- Metaheuristics
- Branch-and-bound

Cite any papers you draw from.

### Can we use multiple threads?
Yes, via the standard library.  
Do not assume a fixed number of cores on the grading machine.
