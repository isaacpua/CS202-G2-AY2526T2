#!/usr/bin/env sh
set -eu

usage() {
  echo "Usage: $0 --instance <path/to/file.SCH> [--time-limit <seconds>] [--threads <n>] [--solver <all|mns|genetic|grpw|mns,genetic>]" >&2
  echo "       $0 <path/to/file.SCH> [--time-limit <seconds>] [--threads <n>] [--solver <all|mns|genetic|grpw|mns,genetic>]" >&2
}

TIME_LIMIT="29.5"
THREADS=""
INSTANCE=""
BB_OUTPUT="results/single_mns.txt"
GENETIC_OUTPUT="results/single_genetic.txt"
GRPW_OUTPUT="results/single_grpw.txt"
CALLER_PWD="$(pwd)"
SOLVER="all"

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

while [ "$#" -gt 0 ]; do
  case "$1" in
    --instance|-i)
      [ "$#" -ge 2 ] || { echo "Missing value for $1" >&2; usage; exit 1; }
      INSTANCE="$2"
      shift 2
      ;;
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
      if [ -z "$INSTANCE" ]; then
        INSTANCE="$1"
        shift
      else
        echo "Unknown argument: $1" >&2
        usage
        exit 1
      fi
      ;;
  esac
done

validate_solver

if [ -z "$INSTANCE" ]; then
  usage
  exit 1
fi

case "$INSTANCE" in
  /*) INSTANCE_PATH="$INSTANCE" ;;
  *) INSTANCE_PATH="$CALLER_PWD/$INSTANCE" ;;
esac

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
REPO_ROOT="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"

if [ ! -f "$INSTANCE_PATH" ]; then
  echo "Instance file not found: $INSTANCE_PATH" >&2
  exit 1
fi

compile_bb() {
  echo "[MNS] Compiling"
  mkdir -p "$REPO_ROOT/MNS/out"
  javac -d "$REPO_ROOT/MNS/out" \
    "$REPO_ROOT/MNS/src/MNS/Solver.java" \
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

run_bb_instance() {
  echo "[MNS] Solving $INSTANCE_PATH"
  bb_line="$(java -cp "$REPO_ROOT/MNS/out" MNS.Solver "$INSTANCE_PATH" "$TIME_LIMIT" | tr ',' ' ')"
  printf '%s\n' "$bb_line" > "$BB_OUTPUT"
  echo "$bb_line"
}

run_genetic_instance() {
  echo "[genetic] Solving $INSTANCE_PATH"
  genetic_line="$(java -cp "$REPO_ROOT/genetic/out" genetic.Main \
    --instance "$INSTANCE_PATH" \
    --time-limit "$TIME_LIMIT")"
  printf '%s\n' "$genetic_line" > "$GENETIC_OUTPUT"
  echo "$genetic_line"
}

run_grpw_instance() {
  echo "[GRPW] Solving $INSTANCE_PATH"
  grpw_line="$(java -cp "$REPO_ROOT/GRPW/out" grpw.Main \
    --instance "$INSTANCE_PATH" \
    --time-limit "$TIME_LIMIT")"
  printf '%s\n' "$grpw_line" > "$GRPW_OUTPUT"
  echo "$grpw_line"
}

cd "$REPO_ROOT"
mkdir -p "$REPO_ROOT/results"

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
  run_bb_instance
fi
if solver_requested genetic; then
  run_genetic_instance
fi
if solver_requested grpw; then
  run_grpw_instance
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
