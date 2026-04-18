import argparse
import csv
from pathlib import Path
from typing import Dict, List, Tuple


def norm_instance(name: str) -> str:
    s = (name or "").strip().upper()
    if s.endswith(".SCH"):
        s = s[:-4]
    return s


def load_ortools_optimal(path: Path) -> Dict[str, Dict[str, int]]:
    """Return OR-Tools optimal makespans as: dataset -> instance -> makespan."""
    out: Dict[str, Dict[str, int]] = {"j10": {}, "j20": {}}
    with path.open("r", newline="", encoding="utf-8") as f:
        reader = csv.DictReader(f)
        for row in reader:
            dataset = (row.get("dataset") or "").strip().lower()
            if dataset not in out:
                continue

            status = (row.get("status") or "").strip().upper()
            if "OPTIMAL" not in status:
                continue

            instance = norm_instance(row.get("instance", ""))
            try:
                makespan = int((row.get("makespan") or "").strip())
            except ValueError:
                continue

            if makespan >= 0:
                out[dataset][instance] = makespan
    return out


def load_results(path: Path) -> Dict[str, Dict[str, int]]:
    """Return result makespans as: dataset -> instance -> makespan."""
    out: Dict[str, Dict[str, int]] = {"j10": {}, "j20": {}}
    with path.open("r", newline="", encoding="utf-8") as f:
        reader = csv.DictReader(f)
        for row in reader:
            dataset = (row.get("dataset") or "").strip().lower()
            if dataset not in out:
                continue

            instance = norm_instance(row.get("instance", ""))
            try:
                makespan = int((row.get("makespan") or "").strip())
            except ValueError:
                makespan = -1

            out[dataset][instance] = makespan
    return out


def evaluate_dataset(dataset: str, results: Dict[str, Dict[str, int]], ort_opt: Dict[str, Dict[str, int]]) -> Tuple[int, int, int, List[Tuple[str, int, int]]]:
    """
    Returns:
      num_optimal, checked_count, missing_ref_count, better_than_optimal_rows
    """
    res_map = results.get(dataset, {})
    ref_map = ort_opt.get(dataset, {})

    num_optimal = 0
    checked = 0
    missing_ref = 0
    better_than_optimal: List[Tuple[str, int, int]] = []

    for inst, mk in sorted(res_map.items()):
        if mk < 0:
            continue
        if inst not in ref_map:
            missing_ref += 1
            continue

        checked += 1
        ref_mk = ref_map[inst]
        if mk == ref_mk:
            num_optimal += 1
        elif mk < ref_mk:
            better_than_optimal.append((inst, mk, ref_mk))

    return num_optimal, checked, missing_ref, better_than_optimal


def print_report(dataset: str, results: Dict[str, Dict[str, int]], ort_opt: Dict[str, Dict[str, int]]) -> None:
    num_optimal, checked, missing_ref, better = evaluate_dataset(dataset, results, ort_opt)

    total_rows = len(results.get(dataset, {}))
    total_opt_refs = len(ort_opt.get(dataset, {}))

    print(f"=== {dataset} ===")
    print(f"Result rows loaded: {total_rows}")
    print(f"OR-Tools OPTIMAL reference rows: {total_opt_refs}")
    print(f"Checked feasible rows with OPTIMAL reference: {checked}")
    print(f"num_optimal (exact makespan match): {num_optimal}")
    print(f"Missing OPTIMAL reference for feasible rows: {missing_ref}")
    print(f"Potential better-than-optimal cases: {len(better)}")

    if better:
        print("instance,result_makespan,ortools_optimal_makespan,delta")
        for inst, mk, ref_mk in better:
            print(f"{inst},{mk},{ref_mk},{ref_mk - mk}")
    print()


def main() -> None:
    parser = argparse.ArgumentParser(
        description=(
            "Compute num_optimal by comparing a result CSV against results_ortools.csv. "
            "Supports j10 only, j20 only, or both datasets from a single CSV."
        )
    )
    parser.add_argument(
        "--results",
        default="results/results_grpw.csv",
        help="Path to solver results CSV (default: results/results_grpw.csv)",
    )
    parser.add_argument(
        "--ortools",
        default="results/results_ortools.csv",
        help="Path to OR-Tools CSV (default: results/results_ortools.csv)",
    )
    parser.add_argument(
        "--dataset",
        choices=["j10", "j20", "both"],
        default="both",
        help="Which dataset(s) to check (default: both)",
    )

    args = parser.parse_args()

    results_path = Path(args.results)
    ortools_path = Path(args.ortools)

    if not results_path.exists():
        raise FileNotFoundError(f"Results CSV not found: {results_path}")
    if not ortools_path.exists():
        raise FileNotFoundError(f"OR-Tools CSV not found: {ortools_path}")

    results = load_results(results_path)
    ort_opt = load_ortools_optimal(ortools_path)

    if args.dataset == "both":
        for ds in ("j10", "j20"):
            print_report(ds, results, ort_opt)
    else:
        print_report(args.dataset, results, ort_opt)


if __name__ == "__main__":
    main()
