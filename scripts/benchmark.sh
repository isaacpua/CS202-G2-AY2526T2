#!/usr/bin/env sh
set -eu

usage() {
  echo "Usage: $0 [--time-limit <seconds>] [--threads <n>] [--dataset <dir1[,dir2]>] [--j10-dir <path>] [--j20-dir <path>] [--solver <all|mns|genetic|grpw|mns,genetic>]" >&2
}

TIME_LIMIT="29.5"
THREADS=""
J10_DIR="sm_j10"
J20_DIR="sm_j20"
BB_OUTPUT="results/results_mns.csv"
GENETIC_OUTPUT="results/results_genetic.csv"
GRPW_OUTPUT="results/results_grpw.csv"
SOLVER="all"
DATASET_DIRS=""
DATASETS="j10,j20"

normalize_solver() {
  printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | tr -d ' ' | sed 's/gprw/grpw/g'
}

solver_requested() {
  if [ "$SOLVER" = "all" ]; then
    return 0
  fi
  case ",$SOLVER," in
    *",$1,"*) return 0 ;;
    *) return 1 ;;
  esac
}

validate_solver() {
  if [ -z "$SOLVER" ]; then
    echo "Missing value for --solver" >&2
    usage
    exit 1
  fi

  case ",$SOLVER," in
    *,all,*)
      SOLVER="all"
      return 0
      ;;
  esac

  OLD_IFS=$IFS
  IFS=','
  normalized=""
  for name in $SOLVER; do
    case "$name" in
      mns)
        name="mns"
        ;;
      genetic|grpw)
        ;;
      *)
        IFS=$OLD_IFS
        echo "Invalid value for --solver: $SOLVER" >&2
        usage
        exit 1
        ;;
    esac
    if [ -z "$normalized" ]; then
      normalized="$name"
    else
      normalized="$normalized,$name"
    fi
  done
  IFS=$OLD_IFS
  SOLVER="$normalized"
}

configure_datasets() {
  if [ -z "$DATASET_DIRS" ]; then
    DATASETS="j10,j20"
    return 0
  fi

  OLD_IFS=$IFS
  IFS=','
  dataset_count=0
  first_dir=""
  second_dir=""
  for dataset_dir in $DATASET_DIRS; do
    # Trim surrounding whitespace from each comma-separated directory entry.
    dataset_dir=$(printf '%s' "$dataset_dir" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
    [ -n "$dataset_dir" ] || continue

    dataset_count=$((dataset_count + 1))
    if [ "$dataset_count" -eq 1 ]; then
      first_dir="$dataset_dir"
    elif [ "$dataset_count" -eq 2 ]; then
      second_dir="$dataset_dir"
    else
      IFS=$OLD_IFS
      echo "--dataset accepts at most two directories (mapped to j10 and j20)." >&2
      usage
      exit 1
    fi
  done
  IFS=$OLD_IFS

  if [ "$dataset_count" -eq 0 ]; then
    echo "Missing value for --dataset" >&2
    usage
    exit 1
  fi

  J10_DIR="$first_dir"
  if [ "$dataset_count" -eq 1 ]; then
    DATASETS="j10"
  else
    J20_DIR="$second_dir"
    DATASETS="j10,j20"
  fi
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --time-limit|-t)
      [ "$#" -ge 2 ] || { echo "Missing value for $1" >&2; usage; exit 1; }
      TIME_LIMIT="$2"
      shift 2
      ;;
    --threads)
      [ "$#" -ge 2 ] || { echo "Missing value for $1" >&2; usage; exit 1; }
      THREADS="$2"
      shift 2
      ;;
    --dataset|--datasets)
      [ "$#" -ge 2 ] || { echo "Missing value for $1" >&2; usage; exit 1; }
      DATASET_DIRS="$2"
      shift 2
      ;;
    --j10-dir)
      [ "$#" -ge 2 ] || { echo "Missing value for $1" >&2; usage; exit 1; }
      J10_DIR="$2"
      shift 2
      ;;
    --j20-dir)
      [ "$#" -ge 2 ] || { echo "Missing value for $1" >&2; usage; exit 1; }
      J20_DIR="$2"
      shift 2
      ;;
    --solver)
      [ "$#" -ge 2 ] || { echo "Missing value for $1" >&2; usage; exit 1; }
      SOLVER="$(normalize_solver "$2")"
      shift 2
      ;;
    --help|-h)
      usage
      exit 0
      ;;
    *)
      echo "Unknown argument: $1" >&2
      usage
      exit 1
      ;;
  esac
done

validate_solver
configure_datasets

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
REPO_ROOT="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"

compile_bb() {
  echo "[MNS] Compiling"
  mkdir -p "$REPO_ROOT/MNS/out"
  javac -d "$REPO_ROOT/MNS/out" \
    "$REPO_ROOT/MNS/src/MNS/Solver.java" \
    "$REPO_ROOT/MNS/src/MNS/BenchmarkMain.java" \
    "$REPO_ROOT/model/src/rcpsp/model/Activity.java" \
    "$REPO_ROOT/model/src/rcpsp/model/RCPSPInstance.java" \
    "$REPO_ROOT/model/src/rcpsp/io/SchParser.java"
}

compile_genetic() {
  echo "[genetic] Compiling"
  mkdir -p "$REPO_ROOT/genetic/out"
  javac -d "$REPO_ROOT/genetic/out" \
    "$REPO_ROOT/genetic/src/genetic/GeneticSolver.java" \
    "$REPO_ROOT/genetic/src/genetic/Main.java" \
    "$REPO_ROOT/model/src/rcpsp/model/Activity.java" \
    "$REPO_ROOT/model/src/rcpsp/model/RCPSPInstance.java" \
    "$REPO_ROOT/model/src/rcpsp/model/Schedule.java" \
    "$REPO_ROOT/model/src/rcpsp/io/SchParser.java"
}

compile_grpw() {
  echo "[GRPW] Compiling"
  mkdir -p "$REPO_ROOT/GRPW/out"
  javac -d "$REPO_ROOT/GRPW/out" \
    "$REPO_ROOT/GRPW/src/grpw/Solver.java" \
    "$REPO_ROOT/GRPW/src/grpw/Main.java" \
    "$REPO_ROOT/model/src/rcpsp/model/Activity.java" \
    "$REPO_ROOT/model/src/rcpsp/model/RCPSPInstance.java" \
    "$REPO_ROOT/model/src/rcpsp/model/Schedule.java" \
    "$REPO_ROOT/model/src/rcpsp/io/SchParser.java"
}

run_bb_benchmark() {
  echo "[MNS] Running benchmark on datasets: $DATASETS"
  if [ -n "$THREADS" ]; then
    java -cp "$REPO_ROOT/MNS/out" MNS.BenchmarkMain \
      --datasets "$DATASETS" \
      --j10-dir "$J10_DIR" \
      --j20-dir "$J20_DIR" \
      --threads "$THREADS" \
      --time-limit "$TIME_LIMIT" \
      --output "$BB_OUTPUT"
  else
    java -cp "$REPO_ROOT/MNS/out" MNS.BenchmarkMain \
      --datasets "$DATASETS" \
      --j10-dir "$J10_DIR" \
      --j20-dir "$J20_DIR" \
      --time-limit "$TIME_LIMIT" \
      --output "$BB_OUTPUT"
  fi
}

run_genetic_benchmark() {
  echo "[genetic] Running benchmark on datasets: $DATASETS"
  if [ -n "$THREADS" ]; then
    java -cp "$REPO_ROOT/genetic/out" genetic.Main \
      --datasets "$DATASETS" \
      --j10-dir "$J10_DIR" \
      --j20-dir "$J20_DIR" \
      --threads "$THREADS" \
      --time-limit "$TIME_LIMIT" \
      --output "$GENETIC_OUTPUT"
  else
    java -cp "$REPO_ROOT/genetic/out" genetic.Main \
      --datasets "$DATASETS" \
      --j10-dir "$J10_DIR" \
      --j20-dir "$J20_DIR" \
      --time-limit "$TIME_LIMIT" \
      --output "$GENETIC_OUTPUT"
  fi
}

run_grpw_benchmark() {
  echo "[GRPW] Running benchmark on datasets: $DATASETS"
  if [ -n "$THREADS" ]; then
    java -cp "$REPO_ROOT/GRPW/out" grpw.Main \
      --datasets "$DATASETS" \
      --j10-dir "$J10_DIR" \
      --j20-dir "$J20_DIR" \
      --threads "$THREADS" \
      --time-limit "$TIME_LIMIT" \
      --output "$GRPW_OUTPUT"
  else
    java -cp "$REPO_ROOT/GRPW/out" grpw.Main \
      --datasets "$DATASETS" \
      --j10-dir "$J10_DIR" \
      --j20-dir "$J20_DIR" \
      --time-limit "$TIME_LIMIT" \
      --output "$GRPW_OUTPUT"
  fi
}

cd "$REPO_ROOT"

if solver_requested mns; then
  compile_bb
fi
if solver_requested genetic; then
  compile_genetic
fi
if solver_requested grpw; then
  compile_grpw
fi

if solver_requested mns; then
  run_bb_benchmark
fi
if solver_requested genetic; then
  run_genetic_benchmark
fi
if solver_requested grpw; then
  run_grpw_benchmark
fi

echo "Done."
if solver_requested mns; then
  echo "  $BB_OUTPUT"
fi
if solver_requested genetic; then
  echo "  $GENETIC_OUTPUT"
fi
if solver_requested grpw; then
  echo "  $GRPW_OUTPUT"
fi
