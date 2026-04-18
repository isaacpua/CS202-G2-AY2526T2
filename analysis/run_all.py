"""
Run analysis.py and num_optimal.py for all three solvers in one command.

Usage:
    python analysis/run_all.py
"""

import sys
from pathlib import Path

# Allow imports from this directory
sys.path.insert(0, str(Path(__file__).parent))

from analysis import load_results, load_ortools_optimal, analyze_dataset, print_report
from num_optimal import load_results as load_results_opt, load_ortools_optimal as load_ortools_opt, print_report as print_report_opt

ORTOOLS_PATH = Path("results/results_ortools.csv")
DATASETS = ("j10", "j20")

SOLVERS = [
    ("MNS",     Path("results/results_mns.csv")),
    ("GRPW",    Path("results/results_grpw.csv")),
    ("Genetic", Path("results/results_genetic.csv")),
]

SEP = "=" * 60


def run_analysis(solver_name: str, results_path: Path) -> None:
    if not results_path.exists():
        print(f"[SKIP] {results_path} not found\n")
        return

    results = load_results(results_path)
    ort_opt = load_ortools_optimal(ORTOOLS_PATH)

    print(f"\n{'#' * 60}")
    print(f"  ANALYSIS — {solver_name}")
    print(f"{'#' * 60}")
    for ds in DATASETS:
        report = analyze_dataset(ds, results, ort_opt)
        print_report(report, max_print=25)


def run_num_optimal(solver_name: str, results_path: Path) -> None:
    if not results_path.exists():
        return

    results = load_results_opt(results_path)
    ort_opt = load_ortools_opt(ORTOOLS_PATH)

    print(f"\n{'#' * 60}")
    print(f"  NUM OPTIMAL — {solver_name}")
    print(f"{'#' * 60}")
    for ds in DATASETS:
        print_report_opt(ds, results, ort_opt)


def main() -> None:
    if not ORTOOLS_PATH.exists():
        print(f"ERROR: OR-Tools baseline not found at {ORTOOLS_PATH}")
        sys.exit(1)

    for solver_name, results_path in SOLVERS:
        run_num_optimal(solver_name, results_path)
        run_analysis(solver_name, results_path)


if __name__ == "__main__":
    main()
