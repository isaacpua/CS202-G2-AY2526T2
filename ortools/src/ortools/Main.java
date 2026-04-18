package ortools;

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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws Exception {
        Cli cli = Cli.parse(args);

        List<DatasetConfig> selected = cli.selectedDatasets();
        if (selected.isEmpty()) {
            System.err.println("No datasets selected. Use --datasets j10,j20");
            System.exit(1);
        }

        List<TaskInput> tasks = new ArrayList<>();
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
        System.out.println("Running OR-Tools CP-SAT in parallel");
        System.out.println("instance_threads=" + cli.threads
                + " cp_sat_workers=" + cli.solverWorkers
                + " time_limit=" + cli.timeLimitSeconds + "s");
        System.out.println();

        Instant wallStart = Instant.now();
        ExecutorService pool = Executors.newFixedThreadPool(cli.threads);
        try {
            List<Future<ResultRow>> futures = new ArrayList<>();
            for (TaskInput task : tasks) {
                Callable<ResultRow> callable = () -> {
                    OrToolsRcpspSolver solver = new OrToolsRcpspSolver();
                    Schedule schedule = solver.solve(task.instance, cli.timeLimitSeconds, cli.solverWorkers);
                    return new ResultRow(task.dataset, task.instance.getName(), task.instance.getNActivities(), schedule);
                };
                futures.add(pool.submit(callable));
            }

            List<ResultRow> rows = new ArrayList<>();
            for (Future<ResultRow> f : futures) {
                ResultRow row = f.get();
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

    private static void logResult(ResultRow row) {
        String outcome;
        if (!row.schedule.isFeasible()) {
            outcome = row.schedule.isTimedOut() ? "TIMEOUT (no solution)" : "INFEASIBLE";
        } else if (row.schedule.isTimedOut()) {
            outcome = "TIMED OUT, best makespan=" + row.schedule.getMakespan();
        } else {
            outcome = "makespan=" + row.schedule.getMakespan();
        }

        System.out.printf(
                Locale.ROOT,
                "%s/%s (n=%d) -> %s [%.2fs]%n",
                row.dataset,
                row.instance,
                row.nActivities,
                outcome,
                row.schedule.getSolveTimeSeconds()
        );
    }

    private static void printSummary(List<ResultRow> rows, double wallSeconds) {
        int solved = 0;
        int infeasible = 0;
        int timeout = 0;
        long makespanSum = 0;

        for (ResultRow row : rows) {
            if (row.schedule.isTimedOut()) {
                timeout++;
            }
            if (row.schedule.isFeasible()) {
                solved++;
                makespanSum += row.schedule.getMakespan();
            } else if (!row.schedule.isTimedOut()) {
                infeasible++;
            }
        }

        double avgMakespan = solved == 0 ? 0.0 : (double) makespanSum / solved;
        System.out.println();
        System.out.println("Summary");
        System.out.println("  Solved: " + solved + "/" + rows.size());
        System.out.println("  Infeasible: " + infeasible + "/" + rows.size());
        System.out.println("  Timeout: " + timeout + "/" + rows.size());
        System.out.printf(Locale.ROOT, "  Avg makespan: %.1f%n", avgMakespan);
        System.out.printf(Locale.ROOT, "  Total wall time: %.2fs%n", wallSeconds);
    }

    private static void writeCsv(List<ResultRow> rows, Path output) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(output)) {
            writer.write("dataset,instance,n_activities,makespan,status,solve_time,timed_out");
            writer.newLine();
            for (ResultRow row : rows) {
                int makespan = row.schedule.isFeasible() ? row.schedule.getMakespan() : -1;
                writer.write(String.format(
                        Locale.ROOT,
                        "%s,%s,%d,%d,%s,%.4f,%s",
                        row.dataset,
                        row.instance,
                        row.nActivities,
                        makespan,
                        row.schedule.getSolverName(),
                        row.schedule.getSolveTimeSeconds(),
                        row.schedule.isTimedOut()
                ));
                writer.newLine();
            }
        }
    }

    private static final class TaskInput {
        private final String dataset;
        private final RCPSPInstance instance;

        private TaskInput(String dataset, RCPSPInstance instance) {
            this.dataset = dataset;
            this.instance = instance;
        }
    }

    private static final class ResultRow {
        private final String dataset;
        private final String instance;
        private final int nActivities;
        private final Schedule schedule;

        private ResultRow(String dataset, String instance, int nActivities, Schedule schedule) {
            this.dataset = dataset;
            this.instance = instance;
            this.nActivities = nActivities;
            this.schedule = schedule;
        }
    }

    private static final class DatasetConfig {
        private final String name;
        private final Path path;

        private DatasetConfig(String name, Path path) {
            this.name = name;
            this.path = path;
        }
    }

    private static final class Cli {
        private final Path j10Dir;
        private final Path j20Dir;
        private final String datasets;
        private final int threads;
        private final int solverWorkers;
        private final double timeLimitSeconds;
        private final Path output;

        private Cli(
                Path j10Dir,
                Path j20Dir,
                String datasets,
                int threads,
                int solverWorkers,
                double timeLimitSeconds,
                Path output
        ) {
            this.j10Dir = j10Dir;
            this.j20Dir = j20Dir;
            this.datasets = datasets;
            this.threads = threads;
            this.solverWorkers = solverWorkers;
            this.timeLimitSeconds = timeLimitSeconds;
            this.output = output;
        }

        private List<DatasetConfig> selectedDatasets() {
            String[] parts = datasets.toLowerCase(Locale.ROOT).split(",");
            List<DatasetConfig> out = new ArrayList<>();
            for (String p : parts) {
                String name = p.trim();
                if (name.equals("j10")) {
                    out.add(new DatasetConfig("j10", j10Dir));
                } else if (name.equals("j20")) {
                    out.add(new DatasetConfig("j20", j20Dir));
                }
            }
            return out;
        }

        private static Cli parse(String[] args) {
            Path j10Dir = Path.of("sm_j10");
            Path j20Dir = Path.of("sm_j20");
            String datasets = "j10,j20";
            int threads = Runtime.getRuntime().availableProcessors();
            int solverWorkers = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
            double timeLimitSeconds = 29.5;
            Path output = Path.of("ortools", "results_ortools.csv");

            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "--j10-dir":
                        j10Dir = Path.of(nextArg(args, ++i, arg));
                        break;
                    case "--j20-dir":
                        j20Dir = Path.of(nextArg(args, ++i, arg));
                        break;
                    case "--datasets":
                        datasets = nextArg(args, ++i, arg);
                        break;
                    case "--threads":
                        threads = Integer.parseInt(nextArg(args, ++i, arg));
                        break;
                    case "--solver-workers":
                        solverWorkers = Integer.parseInt(nextArg(args, ++i, arg));
                        break;
                    case "--time-limit":
                    case "-t":
                        timeLimitSeconds = Double.parseDouble(nextArg(args, ++i, arg));
                        break;
                    case "--output":
                    case "-o":
                        output = Path.of(nextArg(args, ++i, arg));
                        break;
                    default:
                        System.err.println("Unknown argument: " + arg);
                        printUsageAndExit();
                }
            }

            if (threads <= 0 || solverWorkers <= 0) {
                System.err.println("--threads and --solver-workers must be positive.");
                printUsageAndExit();
            }
            return new Cli(j10Dir, j20Dir, datasets, threads, solverWorkers, timeLimitSeconds, output);
        }

        private static String nextArg(String[] args, int idx, String flag) {
            if (idx >= args.length) {
                System.err.println("Missing value for " + flag);
                printUsageAndExit();
            }
            return args[idx];
        }

        private static void printUsageAndExit() {
            System.err.println("Usage: mvn -f ortools/pom.xml exec:java -Dexec.mainClass=ortools.Main -- [options]");
            System.err.println("Options:");
            System.err.println("  --datasets <j10,j20>       Which datasets to solve (default: j10,j20)");
            System.err.println("  --j10-dir <path>           Path to j10 .SCH directory (default: sm_j10)");
            System.err.println("  --j20-dir <path>           Path to j20 .SCH directory (default: sm_j20)");
            System.err.println("  --threads <n>              Parallel instances (default: CPU count)");
            System.err.println("  --solver-workers <n>       CP-SAT threads per instance");
            System.err.println("  --time-limit, -t <sec>     Per-instance CP-SAT limit (default: 10)");
            System.err.println("  --output, -o <csv_path>    Results CSV output path");
            System.exit(1);
        }
    }
}
