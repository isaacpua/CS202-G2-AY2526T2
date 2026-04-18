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


def load_results(path: Path) -> Dict[str, Dict[str, int]]:
    """Return makespans as dataset -> instance -> makespan."""
    out: Dict[str, Dict[str, int]] = {"j10": {}, "j20": {}}
    with path.open("r", newline="", encoding="utf-8") as f:
        reader = csv.DictReader(f)
        for row in reader:
            dataset = (row.get("dataset") or "").strip().lower()
            if dataset not in out:
                continue
            instance = norm_instance(row.get("instance", ""))
            out[dataset][instance] = parse_int(row.get("makespan", ""), default=-1)
    return out


def load_ortools_optimal(path: Path) -> Dict[str, Dict[str, int]]:
    """Return OR-Tools OPTIMAL makespans as dataset -> instance -> makespan."""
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


def check_dataset(
    dataset: str,
    results: Dict[str, Dict[str, int]],
    ortools_opt: Dict[str, Dict[str, int]],
) -> Dict[str, object]:
    res_map = results.get(dataset, {})
    ref_map = ortools_opt.get(dataset, {})

    checked = 0
    missing_ref = 0
    skipped_infeasible = 0
    suspicious: List[Tuple[str, int, int, int]] = []

    for inst, mk in sorted(res_map.items()):
        if mk < 0:
            skipped_infeasible += 1
            continue
        if inst not in ref_map:
            missing_ref += 1
            continue

        checked += 1
        ref_mk = ref_map[inst]
        if mk < ref_mk:
            suspicious.append((inst, mk, ref_mk, ref_mk - mk))

    return {
        "dataset": dataset,
        "result_rows": len(res_map),
        "ortools_optimal_rows": len(ref_map),
        "checked": checked,
        "missing_ref": missing_ref,
        "skipped_infeasible": skipped_infeasible,
        "suspicious": suspicious,
    }


def print_report(report: Dict[str, object]) -> None:
    dataset = report["dataset"]
    suspicious: List[Tuple[str, int, int, int]] = report["suspicious"]  # type: ignore[assignment]

    print(f"=== {dataset} ===")
    print(f"Result rows loaded: {report['result_rows']}")
    print(f"OR-Tools OPTIMAL reference rows: {report['ortools_optimal_rows']}")
    print(f"Checked feasible rows with OPTIMAL reference: {report['checked']}")
    print(f"Skipped infeasible rows: {report['skipped_infeasible']}")
    print(f"Feasible rows missing OPTIMAL reference: {report['missing_ref']}")
    print(f"Potential better-than-optimal cases: {len(suspicious)}")

    if suspicious:
        print("instance,result_makespan,ortools_optimal_makespan,delta")
        for inst, mk, ref_mk, delta in suspicious:
            print(f"{inst},{mk},{ref_mk},{delta}")
    print()


def main() -> None:
    parser = argparse.ArgumentParser(
        description=(
            "Ensure no instance has makespan better than OR-Tools OPTIMAL reference. "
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
    ortools_opt = load_ortools_optimal(ortools_path)

    datasets = DATASETS if args.dataset == "both" else (args.dataset,)

    any_suspicious = False
    for ds in datasets:
        report = check_dataset(ds, results, ortools_opt)
        print_report(report)
        any_suspicious = any_suspicious or bool(report["suspicious"])

    if any_suspicious:
        raise SystemExit(2)


if __name__ == "__main__":
    main()
