package grpw;

import rcpsp.io.SchParser;
import rcpsp.model.RCPSPInstance;
import rcpsp.model.Schedule;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        Cli cli = Cli.parse(args);

        if (cli.instancePath != null) {
            RCPSPInstance instance = SchParser.parse(cli.instancePath);
            Schedule schedule = Solver.solveCp(instance, cli.timeLimitSeconds, false);
            if (!schedule.isFeasible()) {
                System.out.println("-1");
                return;
            }

            int n = instance.getNActivities();
            StringBuilder out = new StringBuilder();
            for (int id = 1; id <= n; id++) {
                if (id > 1) {
                    out.append(' ');
                }
                Integer start = schedule.getStartTimes().get(id);
                out.append(start != null ? start : -1);
            }
            System.out.println(out.toString());
            return;
        }

        List<TaskInput> tasks = new ArrayList<>();
        List<DatasetConfig> selected = cli.selectedDatasets();
        if (selected.isEmpty()) {
            System.err.println("No datasets selected. Use --datasets j10,j20");
            System.exit(1);
        }
        for (DatasetConfig dataset : selected) {
            List<RCPSPInstance> instances = SchParser.parseAllInDirectory(dataset.path);
            for (RCPSPInstance instance : instances) {
                tasks.add(new TaskInput(dataset.name, instance));
            }
        }

        if (tasks.isEmpty()) {
            System.err.println("No .SCH files found in selected dataset directories.");
            System.exit(1);
        }

        System.out.println("Loaded " + tasks.size() + " total instance(s)");
        System.out.println("Running GRPW timetable branch-and-bound in parallel");
        System.out.println("threads=" + cli.threads + " time_limit=" + cli.timeLimitSeconds + "s");
        System.out.println();

        Instant wallStart = Instant.now();
        // run all instances in parallel; ecs lets us collect results as they complete rather than in submission order
        ExecutorService pool = Executors.newFixedThreadPool(cli.threads);
        ExecutorCompletionService<ResultRow> ecs = new ExecutorCompletionService<>(pool);
        try {
            for (TaskInput task : tasks) {
                Callable<ResultRow> callable = () -> {
                    long t0 = System.nanoTime();
                    Schedule schedule;
                    try {
                        schedule = Solver.solveCp(task.instance, cli.timeLimitSeconds, false);
                    } catch (Exception e) {
                        schedule = new Schedule(new TreeMap<>(), -1, false);
                        schedule.setSolverName("GRPW-ERROR");
                        schedule.setSolveTimeSeconds((System.nanoTime() - t0) / 1e9);
                        schedule.setTimedOut(true);
                    }
                    if (schedule.getSolveTimeSeconds() <= 0.0) {
                        schedule.setSolveTimeSeconds((System.nanoTime() - t0) / 1e9);
                    }
                    return new ResultRow(task.dataset, task.instance.getName(), task.instance.getNActivities(), schedule);
                };
                ecs.submit(callable);
            }

            List<ResultRow> rows = new ArrayList<>();
            for (int i = 0; i < tasks.size(); i++) {
                ResultRow row = ecs.take().get();
                rows.add(row);
                logResult(row);
            }

            rows.sort(Comparator
                    .comparing((ResultRow r) -> r.dataset)
                    .thenComparing(r -> r.instance));

            printSummary(rows, Duration.between(wallStart, Instant.now()).toMillis() / 1000.0);
            if (cli.output != null) {
                writeCsv(rows, cli.output);
                System.out.println("Results written to " + cli.output);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // maps a schedule outcome to the canonical status string written to csv and the summary table
    private static String statusOf(Schedule s) {
        if (s.isFeasible()) {
            return !s.isTimedOut() ? "SOLVED" : "TIMEOUT";
        }
        return !s.isTimedOut() ? "INFEASIBLE" : "TIMEOUT";
    }

    // prints a one-line progress update for a completed instance solve as soon as it finishes
    private static void logResult(ResultRow row) {
        Schedule s = row.schedule;
        String outcome;
        if (!s.isFeasible()) {
            outcome = !s.isTimedOut() ? "INFEASIBLE" : "TIMEOUT (no solution)";
        } else if (s.isTimedOut()) {
            outcome = "TIMED OUT, best makespan=" + s.getMakespan();
        } else {
            outcome = "makespan=" + s.getMakespan();
        }
        System.out.printf(Locale.ROOT, "%s/%s (n=%d) -> %s [%.2fs]%n",
                row.dataset, row.instance, row.nActivities, outcome, s.getSolveTimeSeconds());
    }

    // prints aggregate statistics (solved/infeasible/timeout counts and average makespan) after all runs finish
    private static void printSummary(List<ResultRow> rows, double wallSeconds) {
        int solved = 0, infeasible = 0, timeout = 0;
        long makespanSum = 0;
        for (ResultRow row : rows) {
            Schedule s = row.schedule;
            if (s.isFeasible() && s.isTimedOut()) {
                solved++;
            }
            if (s.isFeasible() && !s.isTimedOut()) {
                solved++;
                makespanSum += s.getMakespan();
            } else if (!s.isFeasible() && !s.isTimedOut()) {
                infeasible++;
            } else {
                timeout++;
                if (s.isFeasible()) makespanSum += s.getMakespan();
            }
        }
        double avgMakespan = (solved == 0) ? 0.0 : (double) makespanSum / solved;
        System.out.println();
        System.out.println("Summary");
        System.out.println("  Optimal:    " + solved + "/" + rows.size());
        System.out.println("  Infeasible: " + infeasible + "/" + rows.size());
        System.out.println("  Timeout:    " + timeout + "/" + rows.size());
        System.out.printf(Locale.ROOT, "  Avg makespan: %.1f%n", avgMakespan);
        System.out.printf(Locale.ROOT, "  Total wall time: %.2fs%n", wallSeconds);
    }

    // writes one csv row per instance to the output path; creates parent directories if needed
    private static void writeCsv(List<ResultRow> rows, Path output) throws IOException {
        Path parent = output.getParent();
        if (parent != null) Files.createDirectories(parent);
        try (BufferedWriter writer = Files.newBufferedWriter(output)) {
            writer.write("dataset,instance,n_activities,makespan,status,solve_time,timed_out");
            writer.newLine();
            for (ResultRow row : rows) {
                Schedule s = row.schedule;
                int makespan = s.isFeasible() ? s.getMakespan() : -1;
                boolean timedOut = s.isTimedOut();
                writer.write(String.format(Locale.ROOT,
                        "%s,%s,%d,%d,%s,%.4f,%s",
                        row.dataset, row.instance, row.nActivities,
                        makespan, statusOf(s), s.getSolveTimeSeconds(), timedOut));
                writer.newLine();
            }
        }
    }

    private static final class TaskInput {
        final String dataset;
        final RCPSPInstance instance;
        TaskInput(String dataset, RCPSPInstance instance) {
            this.dataset = dataset; this.instance = instance;
        }
    }

    private static final class ResultRow {
        final String dataset;
        final String instance;
        final int nActivities;
        final Schedule schedule;
        ResultRow(String dataset, String instance, int nActivities, Schedule schedule) {
            this.dataset = dataset; this.instance = instance;
            this.nActivities = nActivities; this.schedule = schedule;
        }
    }

    private static final class DatasetConfig {
        final String name;
        final Path path;
        DatasetConfig(String name, Path path) { this.name = name; this.path = path; }
    }

    private static final class Cli {
        final Path j10Dir;
        final Path j20Dir;
        final String datasets;
        final int threads;
        final double timeLimitSeconds;
        final Path output;
        final Path instancePath;

        private Cli(Path j10Dir, Path j20Dir, String datasets, int threads, double timeLimitSeconds, Path output, Path instancePath) {
            this.j10Dir = j10Dir; this.j20Dir = j20Dir; this.datasets = datasets;
            this.threads = threads; this.timeLimitSeconds = timeLimitSeconds; this.output = output;
            this.instancePath = instancePath;
        }

        List<DatasetConfig> selectedDatasets() {
            String[] parts = datasets.toLowerCase(Locale.ROOT).split(",");
            List<DatasetConfig> out = new ArrayList<>();
            for (String p : parts) {
                String name = p.trim();
                if (name.equals("j10")) out.add(new DatasetConfig("j10", j10Dir));
                else if (name.equals("j20")) out.add(new DatasetConfig("j20", j20Dir));
            }
            return out;
        }

        // parses command-line arguments; defaults are tuned for the j10/j20 psp benchmark sets
        static Cli parse(String[] args) {
            Path j10Dir = Path.of("sm_j10");
            Path j20Dir = Path.of("sm_j20");
            String datasets = "j10,j20";
            int threads = Runtime.getRuntime().availableProcessors();
            double timeLimitSeconds = 29.5;
            Path output = Path.of("results", "results_grpw.csv");
            Path instancePath = null;

            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "--j10-dir": j10Dir = Path.of(nextArg(args, ++i, arg)); break;
                    case "--j20-dir": j20Dir = Path.of(nextArg(args, ++i, arg)); break;
                    case "--datasets": datasets = nextArg(args, ++i, arg); break;
                    case "--threads": threads = Integer.parseInt(nextArg(args, ++i, arg)); break;
                    case "--time-limit":
                    case "-t": timeLimitSeconds = Double.parseDouble(nextArg(args, ++i, arg)); break;
                    case "--output":
                    case "-o": output = Path.of(nextArg(args, ++i, arg)); break;
                    case "--instance":
                    case "-i": instancePath = Path.of(nextArg(args, ++i, arg)); break;
                    default:
                        System.err.println("Unknown argument: " + arg);
                        printUsageAndExit();
                }
            }
            if (threads <= 0) {
                System.err.println("--threads must be positive.");
                printUsageAndExit();
            }
            return new Cli(j10Dir, j20Dir, datasets, threads, timeLimitSeconds, output, instancePath);
        }

        private static String nextArg(String[] args, int idx, String flag) {
            if (idx >= args.length) {
                System.err.println("Missing value for " + flag);
                printUsageAndExit();
            }
            return args[idx];
        }

        private static void printUsageAndExit() {
            System.err.println("Usage: java -cp GRPW/out grpw.Main [options]");
            System.err.println("Options:");
            System.err.println("  --instance, -i <path>   Solve a single instance instead of entire datasets");
            System.err.println("  --datasets <j10,j20>    Which datasets to solve (default: j10,j20)");
            System.err.println("  --j10-dir <path>        Path to j10 .SCH directory (default: sm_j10)");
            System.err.println("  --j20-dir <path>        Path to j20 .SCH directory (default: sm_j20)");
            System.err.println("  --threads <n>           Parallel instances (default: CPU count)");
            System.err.println("  --time-limit, -t <sec>  Per-instance time budget (default: 10)");
            System.err.println("  --output, -o <path>     Results CSV output path");
            System.exit(1);
        }
    }
}
