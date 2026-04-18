package MNS;

import rcpsp.io.SchParser;
import rcpsp.model.Activity;
import rcpsp.model.RCPSPInstance;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

public final class BenchmarkMain {
    private static final String HEADER = "dataset,instance,n_activities,makespan,status,solve_time,timed_out";

    private BenchmarkMain() {
    }

    public static void main(String[] args) throws Exception {
        Cli cli = Cli.parse(args);
        List<Task> tasks = collectTasks(cli);
        if (tasks.isEmpty()) {
            writeCsv(cli.output, List.of());
            return;
        }

        int total = tasks.size();
        System.out.printf("Starting MNS on %d instances (%d threads)%n", total, cli.threads);

        ExecutorService pool = Executors.newFixedThreadPool(cli.threads);
        ExecutorCompletionService<ResultRow> ecs = new ExecutorCompletionService<>(pool);
        try {
            for (Task task : tasks) {
                ecs.submit((Callable<ResultRow>) () -> runTask(task, cli));
            }

            List<ResultRow> rows = new ArrayList<>(tasks.size());
            for (int i = 0; i < tasks.size(); i++) {
                ResultRow row = ecs.take().get();
                rows.add(row);
                System.out.printf("[%d/%d] %-12s %-8s makespan=%-5d time=%.2fs%n",
                    i + 1, total, row.instance, row.status, row.makespan, row.solveSeconds);
            }

            rows.sort(Comparator
                .comparing((ResultRow r) -> r.dataset)
                .thenComparing(r -> r.instance));
            writeCsv(cli.output, rows);
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<Task> collectTasks(Cli cli) throws IOException {
        List<Task> tasks = new ArrayList<>();
        if (cli.instance != null) {
            RCPSPInstance instance = SchParser.parse(cli.instance);
            tasks.add(new Task("single", cli.instance, instance));
            return tasks;
        }
        for (DatasetConfig ds : cli.selectedDatasets()) {
            List<Path> files = listSchFiles(ds.path);
            for (Path file : files) {
                RCPSPInstance instance = SchParser.parse(file);
                tasks.add(new Task(ds.name, file, instance));
            }
        }
        return tasks;
    }

    private static List<Path> listSchFiles(Path dir) throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream
                .filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().toUpperCase(Locale.ROOT).endsWith(".SCH"))
                .forEach(files::add);
        }
        files.sort(Comparator.comparing(p -> p.getFileName().toString()));
        return files;
    }

    private static ResultRow runTask(Task task, Cli cli) {
        long t0 = System.nanoTime();
        double solveSeconds;
        boolean timedOut;
        ParseOutcome outcome = ParseOutcome.invalid();

        try {
            ProcessBuilder pb = new ProcessBuilder(
                javaExecutable(),
                "-cp",
                System.getProperty("java.class.path"),
                "MNS.Solver",
                task.file.toString()
            );
            pb.redirectErrorStream(true);

            Process process = pb.start();
            boolean finished = process.waitFor(cli.processTimeoutMillis, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
            }

            String output = readAll(process.getInputStream());
            solveSeconds = (System.nanoTime() - t0) / 1e9;

            timedOut = !finished;
            if (!timedOut) {
                outcome = parseSolverOutput(output, task.instance);
                if (solveSeconds >= cli.solverTimeLimitSeconds - 1e-3) {
                    timedOut = true;
                }
            }
        } catch (Exception e) {
            solveSeconds = (System.nanoTime() - t0) / 1e9;
            timedOut = true;
        }

        int makespan = outcome.feasible ? outcome.makespan : -1;
        String status;
        if (timedOut) {
            status = "TIMEOUT";
        } else if (outcome.feasible) {
            status = "FEASIBLE";
        } else {
            status = "INFEASIBLE";
        }

        return new ResultRow(
            task.dataset,
            task.instance.getName(),
            task.instance.getNActivities(),
            makespan,
            status,
            solveSeconds,
            timedOut
        );
    }

    private static ParseOutcome parseSolverOutput(String raw, RCPSPInstance instance) {
        String line = lastNonEmptyLine(raw);
        if (line.isEmpty()) {
            return ParseOutcome.invalid();
        }
        if ("-1".equals(line)) {
            return ParseOutcome.infeasible();
        }

        int n = instance.getNActivities();
        String[] parts = line.split(",");
        if (parts.length != n) {
            return ParseOutcome.invalid();
        }

        int[] starts = new int[n];
        for (int i = 0; i < n; i++) {
            String token = parts[i].trim();
            try {
                starts[i] = Integer.parseInt(token);
            } catch (NumberFormatException ex) {
                return ParseOutcome.invalid();
            }
            if (starts[i] < 0) {
                return ParseOutcome.invalid();
            }
        }

        int makespan = validateAndMakespan(instance, starts);
        if (makespan < 0) {
            return ParseOutcome.invalid();
        }
        return ParseOutcome.feasible(makespan);
    }

    private static int validateAndMakespan(RCPSPInstance instance, int[] realStarts) {
        int n = instance.getNActivities();
        int sink = instance.getSink();
        int m = n + 2;
        if (sink != n + 1 || realStarts.length != n) {
            return -1;
        }

        Map<Integer, Activity> activities = instance.getActivities();
        if (activities == null) {
            return -1;
        }

        int[] starts = new int[m];
        Arrays.fill(starts, -1);
        starts[0] = 0;
        for (int i = 1; i <= n; i++) {
            starts[i] = realStarts[i - 1];
        }

        int[] dur = new int[m];
        int horizon = 0;
        for (int i = 0; i < m; i++) {
            Activity a = activities.get(i);
            if (a == null) {
                return -1;
            }
            int d = a.getDuration();
            if (d < 0) {
                return -1;
            }
            dur[i] = d;

            if (i != sink) {
                int st = starts[i];
                if (st < 0) {
                    return -1;
                }
                long finishLong = (long) st + d;
                if (finishLong > Integer.MAX_VALUE) {
                    return -1;
                }
                int finish = (int) finishLong;
                if (finish > horizon) {
                    horizon = finish;
                }
            }
        }

        int r = instance.getNResources();
        int[] cap = instance.getResourceCapacities();
        if (cap == null || cap.length < r) {
            return -1;
        }

        int[][] usage = new int[r][Math.max(1, horizon)];
        for (int i = 0; i < m; i++) {
            if (i == sink) {
                continue;
            }

            Activity a = activities.get(i);
            int st = starts[i];
            int end = st + dur[i];
            for (int t = st; t < end; t++) {
                for (int rr = 0; rr < r; rr++) {
                    int demand = a.demandAt(rr);
                    if (demand < 0) {
                        return -1;
                    }
                    int next = usage[rr][t] + demand;
                    if (next > cap[rr]) {
                        return -1;
                    }
                    usage[rr][t] = next;
                }
            }
        }

        int sinkStart = 0;
        for (int i = 0; i < m; i++) {
            Activity a = activities.get(i);
            int finish = starts[i] + dur[i];
            int[] succ = a.getSuccessors();
            if (succ == null) {
                continue;
            }
            for (int s : succ) {
                if (s < 0 || s >= m) {
                    return -1;
                }
                if (s == sink) {
                    if (finish > sinkStart) {
                        sinkStart = finish;
                    }
                } else if (starts[s] < finish) {
                    return -1;
                }
            }
        }

        return sinkStart;
    }

    private static String lastNonEmptyLine(String text) {
        String[] lines = text.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.isEmpty()) {
                return line;
            }
        }
        return "";
    }

    private static String readAll(InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String javaExecutable() {
        String javaHome = System.getProperty("java.home");
        String exe = isWindows() ? "java.exe" : "java";
        return Path.of(javaHome, "bin", exe).toString();
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    }

    private static void writeCsv(Path output, List<ResultRow> rows) throws IOException {
        Path parent = output.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            writer.write(HEADER);
            writer.newLine();
            for (ResultRow row : rows) {
                writer.write(String.format(
                    Locale.ROOT,
                    "%s,%s,%d,%d,%s,%.4f,%s",
                    row.dataset,
                    row.instance,
                    row.nActivities,
                    row.makespan,
                    row.status,
                    row.solveSeconds,
                    row.timedOut
                ));
                writer.newLine();
            }
        }
    }

    private static final class Task {
        final String dataset;
        final Path file;
        final RCPSPInstance instance;

        Task(String dataset, Path file, RCPSPInstance instance) {
            this.dataset = dataset;
            this.file = file;
            this.instance = instance;
        }
    }

    private static final class ResultRow {
        final String dataset;
        final String instance;
        final int nActivities;
        final int makespan;
        final String status;
        final double solveSeconds;
        final boolean timedOut;

        ResultRow(
            String dataset,
            String instance,
            int nActivities,
            int makespan,
            String status,
            double solveSeconds,
            boolean timedOut
        ) {
            this.dataset = dataset;
            this.instance = instance;
            this.nActivities = nActivities;
            this.makespan = makespan;
            this.status = status;
            this.solveSeconds = solveSeconds;
            this.timedOut = timedOut;
        }
    }

    private static final class ParseOutcome {
        final boolean feasible;
        final int makespan;

        private ParseOutcome(boolean feasible, int makespan) {
            this.feasible = feasible;
            this.makespan = makespan;
        }

        static ParseOutcome feasible(int makespan) {
            return new ParseOutcome(true, makespan);
        }

        static ParseOutcome infeasible() {
            return new ParseOutcome(false, -1);
        }

        static ParseOutcome invalid() {
            return new ParseOutcome(false, -1);
        }
    }

    private static final class DatasetConfig {
        final String name;
        final Path path;

        DatasetConfig(String name, Path path) {
            this.name = name;
            this.path = path;
        }
    }

    private static final class Cli {
        final Path j10Dir;
        final Path j20Dir;
        final String datasets;
        final int threads;
        final Path output;
        final double solverTimeLimitSeconds;
        final long processTimeoutMillis;
        final Path instance;

        private Cli(
            Path j10Dir,
            Path j20Dir,
            String datasets,
            int threads,
            Path output,
            double solverTimeLimitSeconds,
            long processTimeoutMillis,
            Path instance
        ) {
            this.j10Dir = j10Dir;
            this.j20Dir = j20Dir;
            this.datasets = datasets;
            this.threads = threads;
            this.output = output;
            this.solverTimeLimitSeconds = solverTimeLimitSeconds;
            this.processTimeoutMillis = processTimeoutMillis;
            this.instance = instance;
        }

        List<DatasetConfig> selectedDatasets() {
            String[] parts = datasets.toLowerCase(Locale.ROOT).split(",");
            List<DatasetConfig> selected = new ArrayList<>();
            for (String part : parts) {
                String d = part.trim();
                if ("j10".equals(d)) {
                    selected.add(new DatasetConfig("j10", j10Dir));
                } else if ("j20".equals(d)) {
                    selected.add(new DatasetConfig("j20", j20Dir));
                }
            }
            return selected;
        }

        static Cli parse(String[] args) {
            Path j10Dir = Path.of("sm_j10");
            Path j20Dir = Path.of("sm_j20");
            String datasets = "j10,j20";
            int threads = Runtime.getRuntime().availableProcessors();
            Path output = Path.of("results", "results_mns.csv");
            double solverTimeLimitSeconds = 29.5;
            long processTimeoutMillis = 31_000L;
            Path instance = null;

            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "--instance":
                    case "-i":
                        instance = Path.of(nextArg(args, ++i, arg));
                        break;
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
                    case "--output":
                    case "-o":
                        output = Path.of(nextArg(args, ++i, arg));
                        break;
                    case "--time-limit":
                    case "-t":
                        solverTimeLimitSeconds = Double.parseDouble(nextArg(args, ++i, arg));
                        break;
                    case "--process-timeout-ms":
                        processTimeoutMillis = Long.parseLong(nextArg(args, ++i, arg));
                        break;
                    default:
                        throw new IllegalArgumentException("Unknown argument: " + arg);
                }
            }

            if (threads <= 0) {
                throw new IllegalArgumentException("--threads must be positive");
            }
            if (solverTimeLimitSeconds <= 0.0) {
                throw new IllegalArgumentException("--time-limit must be positive");
            }
            if (processTimeoutMillis <= 0L) {
                throw new IllegalArgumentException("--process-timeout-ms must be positive");
            }

            return new Cli(j10Dir, j20Dir, datasets, threads, output, solverTimeLimitSeconds, processTimeoutMillis, instance);
        }

        private static String nextArg(String[] args, int index, String flag) {
            if (index >= args.length) {
                throw new IllegalArgumentException("Missing value for " + flag);
            }
            return args[index];
        }
    }
}