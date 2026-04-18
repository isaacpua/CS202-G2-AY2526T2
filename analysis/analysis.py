import argparse
import csv
from pathlib import Path
from typing import Dict, List, Tuple


DATASETS = ("j10", "j20")


def norm_instance(name: str) -> str:
    s = (name or "").strip().upper()
    if s.endswith(".SCH"):
        s = s[:-4]
    return s


def parse_int(value: str, default: int = -1) -> int:
    try:
        return int((value or "").strip())
    except ValueError:
        return default


def parse_float(value: str, default: float = -1.0) -> float:
    try:
        return float((value or "").strip())
    except ValueError:
        return default


def load_results(path: Path) -> Dict[str, Dict[str, Dict[str, float]]]:
    """
    Returns:
      dataset -> instance -> {"makespan": int, "solve_time": float}
    """
    out: Dict[str, Dict[str, Dict[str, float]]] = {"j10": {}, "j20": {}}

    with path.open("r", newline="", encoding="utf-8") as f:
        reader = csv.DictReader(f)
        for row in reader:
            dataset = (row.get("dataset") or "").strip().lower()
            if dataset not in out:
                continue

            instance = norm_instance(row.get("instance", ""))
            makespan = parse_int(row.get("makespan", ""), default=-1)
            solve_time = parse_float(row.get("solve_time", ""), default=-1.0)
            out[dataset][instance] = {
                "makespan": float(makespan),
                "solve_time": solve_time,
            }

    return out


def load_ortools_optimal(path: Path) -> Dict[str, Dict[str, int]]:
    """
    Returns:
      dataset -> instance -> optimal makespan
    """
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
            makespan = parse_int(row.get("makespan", ""), default=-1)
            if makespan >= 0:
                out[dataset][instance] = makespan

    return out


def analyze_dataset(
    dataset: str,
    results: Dict[str, Dict[str, Dict[str, float]]],
    ort_opt: Dict[str, Dict[str, int]],
) -> Dict[str, object]:
    res_map = results.get(dataset, {})
    ref_map = ort_opt.get(dataset, {})

    feasible_count = 0
    infeasible_count = 0
    feasible_sum = 0

    mismatches: List[Tuple[str, int, int, int]] = []
    checked = 0
    missing_opt_ref = 0

    time_count = 0
    time_sum = 0.0
    time_min = float("inf")
    time_max = float("-inf")

    for inst, row in sorted(res_map.items()):
        mk = int(row["makespan"])
        solve_time = row.get("solve_time", -1.0)

        if solve_time >= 0.0:
            time_count += 1
            time_sum += solve_time
            time_min = min(time_min, solve_time)
            time_max = max(time_max, solve_time)

        # User-requested average definition: exclude infeasible, include timeout incumbents.
        if mk >= 0:
            feasible_count += 1
            feasible_sum += mk
        else:
            infeasible_count += 1

        # Mismatch check only where OR-Tools has OPTIMAL reference and result is feasible.
        if mk < 0:
            continue
        if inst not in ref_map:
            missing_opt_ref += 1
            continue

        checked += 1
        ref_mk = ref_map[inst]
        if mk != ref_mk:
            mismatches.append((inst, mk, ref_mk, mk - ref_mk))

    avg = (feasible_sum / feasible_count) if feasible_count > 0 else 0.0
    avg_time = (time_sum / time_count) if time_count > 0 else 0.0
    min_time = time_min if time_count > 0 else 0.0
    max_time = time_max if time_count > 0 else 0.0

    return {
        "dataset": dataset,
        "total_rows": len(res_map),
        "feasible_count": feasible_count,
        "infeasible_count": infeasible_count,
        "average_makespan": avg,
        "checked_against_optimal": checked,
        "missing_opt_ref": missing_opt_ref,
        "mismatches": mismatches,
        "time_count": time_count,
        "average_time": avg_time,
        "min_time": min_time,
        "max_time": max_time,
    }


def print_report(r: Dict[str, object], max_print: int) -> None:
    dataset = r["dataset"]
    mismatches: List[Tuple[str, int, int, int]] = r["mismatches"]  # type: ignore[assignment]

    print(f"=== {dataset} ===")
    print(f"Total rows: {r['total_rows']}")
    print(f"Feasible rows (used in avg): {r['feasible_count']}")
    print(f"Infeasible rows (excluded from avg): {r['infeasible_count']}")
    print(f"Average makespan: {r['average_makespan']:.4f}")
    print(f"Instances with valid solve_time: {r['time_count']}")
    print(f"Average time per instance: {r['average_time']:.4f}")
    print(f"Minimum time: {r['min_time']:.4f}")
    print(f"Maximum time: {r['max_time']:.4f}")
    print(f"Compared with OR-Tools OPTIMAL refs: {r['checked_against_optimal']}")
    print(f"Feasible rows missing OPTIMAL ref: {r['missing_opt_ref']}")
    print(f"Mismatched instances vs OR-Tools OPTIMAL: {len(mismatches)}")

    if mismatches:
        print("instance,result_makespan,ortools_optimal,delta(result-optimal)")
        rows_to_print = mismatches if max_print < 0 else mismatches[:max_print]
        for inst, mk, ref_mk, delta in rows_to_print:
            print(f"{inst},{mk},{ref_mk},{delta}")
        if max_print >= 0 and len(mismatches) > max_print:
            print(f"... ({len(mismatches) - max_print} more)")

    print()


def main() -> None:
    parser = argparse.ArgumentParser(
        description=(
            "Compute average makespan for j10/j20 from a results CSV and list mismatches "
            "against OR-Tools OPTIMAL references. "
            "Average definition: sum of feasible makespans / number of feasible rows."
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
        help="Which dataset(s) to analyze (default: both)",
    )
    parser.add_argument(
        "--max-mismatches",
        type=int,
        default=25,
        help="Max mismatch rows to print per dataset; set -1 to print all (default: 25)",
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

    datasets = DATASETS if args.dataset == "both" else (args.dataset,)
    for ds in datasets:
        report = analyze_dataset(ds, results, ort_opt)
        print_report(report, args.max_mismatches)


if __name__ == "__main__":
    main()
