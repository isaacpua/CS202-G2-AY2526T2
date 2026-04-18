package genetic;

import rcpsp.io.SchParser;
import rcpsp.model.RCPSPInstance;
import rcpsp.model.Schedule;

import java.io.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class Main {
    private static final AtomicInteger solvedCount = new AtomicInteger(0);
    private static final AtomicInteger optimalCount = new AtomicInteger(0);
    private static final AtomicInteger infeasibleCount = new AtomicInteger(0);
    private static final AtomicInteger timeoutCount = new AtomicInteger(0);
    private static final AtomicLong totalMakespan = new AtomicLong(0);

    public static void main(String[] args) throws Exception {
        long globalStart = System.currentTimeMillis();
        // Default configuration
        String datasets = "j10,j20";
        String j10Dir = "sm_j10";
        String j20Dir = "sm_j20";
        String output = "results/results_genetic.csv";
        double timeLimit = 29.5;
        String instancePath = null;
        int threads = Runtime.getRuntime().availableProcessors();

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--datasets": datasets = args[++i]; break;
                case "--j10-dir": j10Dir = args[++i]; break;
                case "--j20-dir": j20Dir = args[++i]; break;
                case "--output": case "-o": output = args[++i]; break;
                case "--time-limit": case "-t": timeLimit = Double.parseDouble(args[++i]); break;
                case "--threads": threads = Integer.parseInt(args[++i]); break;
                case "--instance": case "-i": instancePath = args[++i]; break;
            }
        }

        // list of instances to solve
        List<Task> tasks = new ArrayList<>();
        if (instancePath != null) {
            Path p = Path.of(instancePath);
            RCPSPInstance inst = SchParser.parse(p);
            String name = p.getFileName().toString().replaceAll("(?i)\\.SCH$", "");
            String ds = p.getParent() != null ? p.getParent().getFileName().toString() : "single";
            tasks.add(new Task(inst, ds, timeLimit, name));
        } else {
            if (datasets.contains("j10")) addTasks(tasks, j10Dir, "j10", timeLimit);
            if (datasets.contains("j20")) addTasks(tasks, j20Dir, "j20", timeLimit);
        }

        if (instancePath != null && !tasks.isEmpty()) {
            Task task = tasks.get(0);
            Schedule s = task.runSolver();
            if (!s.isFeasible()) {
                System.out.println("-1");
            } else {
                // Print a single line of space-separated start times for activity ids 1..n.
                int n = task.inst.getNActivities();
                Map<Integer, Integer> startTimes = s.getStartTimes();
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i <= n; i++) {
                    if (i > 1) {
                        sb.append(' ');
                    }
                    Integer start = startTimes.get(i);
                    sb.append(start != null ? start : -1);
                }
                System.out.println(sb.toString());
            }
            return;
        }

        // Prepare output CSV
        String header = "dataset,instance,n_activities,makespan,status,solve_time,timed_out";
        System.out.println(header);
        System.out.flush();

        try (PrintWriter writer = new PrintWriter(new BufferedWriter(new FileWriter(output)))) {
            writer.println(header);
            writer.flush();

            // Use a fixed thread pool to run instances in parallel
            ExecutorService executor = Executors.newFixedThreadPool(threads);
            for (Task task : tasks) {
                executor.execute(() -> {
                    Schedule s = task.runSolver();
                    String status = s.isTimedOut() ? "TIMEOUT" : (!s.isFeasible() ? "INFEASIBLE" : "SOLVED");
                    
                    // record down details that will be printed
                    if (status.equals("SOLVED")) {
                        optimalCount.incrementAndGet();
                        solvedCount.incrementAndGet();
                        totalMakespan.addAndGet(s.getMakespan());
                    } else if (status.equals("TIMEOUT")) {
                        timeoutCount.incrementAndGet();
                        // Include the best schedule found before timeout in the average
                        if (s.getMakespan() > 0) {
                            totalMakespan.addAndGet(s.getMakespan());
                            solvedCount.incrementAndGet();
                        }
                    } else {
                        infeasibleCount.incrementAndGet();
                    }

                    int realActivities = task.inst.getActivities().size() - 2;
                    String result = String.format("%s,%s,%d,%d,%s,%.3f,%b",
                            task.dataset, task.name, realActivities, s.getMakespan(),
                            status, s.getSolveTimeSeconds(), s.isTimedOut());
                    
                    System.out.println(result);
                    System.out.flush();
                    
                    synchronized (writer) {
                        writer.println(result);
                        writer.flush();
                    }
                });
            }

            executor.shutdown();
            executor.awaitTermination(1, TimeUnit.HOURS);
        }

        System.out.println("Results written to " + output);
        
        // Report aggregate statistics
        double avgOptimal = solvedCount.get() == 0 ? 0 : (double) totalMakespan.get() / solvedCount.get();
        double totalWallTime = (System.currentTimeMillis() - globalStart) / 1000.0;

        System.out.println("\nSummary");
        System.out.println("1. Optimal solutions: " + optimalCount.get());
        System.out.println("2. Infeasible: " + infeasibleCount.get());
        System.out.println("3. Timeout: " + timeoutCount.get());
        System.out.printf("4. average makespan: %.2f\n", avgOptimal);
        System.out.printf("5. total wall time: %.2fs\n", totalWallTime);
        System.exit(0);
    }

    // Recursively discovers .SCH files in a directory and adds them as tasks
    private static void addTasks(List<Task> tasks, String dir, String label, double limit) throws IOException {
        Path path = Path.of(dir);
        if (!Files.exists(path)) return;

        try (var stream = Files.list(path)) {
            stream.filter(p -> p.toString().toUpperCase().endsWith(".SCH"))
                  .sorted()
                  .forEach(p -> {
                      try {
                          RCPSPInstance inst = SchParser.parse(p);
                          String name = p.getFileName().toString().replaceAll("(?i)\\.SCH$", "");
                          tasks.add(new Task(inst, label, limit, name));
                      } catch (IOException e) {
                          System.err.println("Failed to parse " + p + ": " + e.getMessage());
                      }
                  });
        }
    }

    /**
     * Task class to hold an instance detail
     */
    static class Task {
        RCPSPInstance inst;
        String dataset;
        double limit;
        String name;

        Task(RCPSPInstance inst, String ds, double lim, String name) {
            this.inst = inst; this.dataset = ds; this.limit = lim; this.name = name;
        }

        // Configures and runs the GeneticSolver
        public Schedule runSolver() {
            int n = inst.getActivities().size() - 2;
            int popSize, maxGen;

            // Smaller instances can handle larger populations and more generations
            if (n <= 20) {
                maxGen = 10000; popSize = 2000;
            } else {
                maxGen = 5000; popSize = 1000;
            }

            GeneticSolver solver = new GeneticSolver(inst, popSize, maxGen);
            return solver.solve(limit);
        }
    }
}