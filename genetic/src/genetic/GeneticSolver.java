package genetic;

import rcpsp.model.*;
import java.util.*;

/**
 * Main genetic algorithm implementation.
 */
public class GeneticSolver {
    private final RCPSPInstance instance;
    private final Random random = new Random();
    private final int populationSize;
    private final int maxGenerations;
    private final double mutationRate = 0.05;
    private final Map<Integer, List<Integer>> predecessors;
    private final int horizon;
    private boolean globallyInfeasible = false;

    /**
     * Represents a single individual in the GA population.
     * The individual has a priority list of activities
     */
    private static class Individual {
        int[] priorityList;
        // -2 to show that its not calculated yet, -1 used for infeasible
        int makespan = -2;

        Individual(int[] pl) {
            this.priorityList = pl;
        }

        /**
         * Gets makespan from schedule
         */
        int getMakespan(GeneticSolver solver) {
            if (makespan == -2)
                makespan = solver.evaluate(priorityList);
            return makespan;
        }
    }

    /**
     * Initializes the solver with problem instance and GA parameters.
     * @param instance The RCPSP problem definition.
     * @param populationSize Number of individuals in each generation.
     * @param maxGenerations Maximum number of evolutionary cycles.
     */
    public GeneticSolver(RCPSPInstance instance, int populationSize, int maxGenerations) {
        this.instance = instance;
        this.populationSize = populationSize;
        this.maxGenerations = maxGenerations;
        this.predecessors = calculatePredecessors(instance);

        int[] caps = instance.getResourceCapacities();
        int h = 0;
        for (Activity a : instance.getActivities().values()) {
            h += a.getDuration();
            // Pre-check: if any single activity exceeds capacity, the instance is impossible
            for (int r = 0; r < caps.length; r++) {
                if (a.demandAt(r) > caps[r]) {
                    globallyInfeasible = true;
                }
            }
        }

        // aka the longest it can take to complete everything
        this.horizon = h + 1;
    }

    /**
     * Executes the Genetic Algorithm within a time budget.
     * 
     * @param timeBudgetSec Time limit in seconds.
     * @return The best feasible schedule found, or an infeasible placeholder.
     */
    public Schedule solve(double timeBudgetSec) {
        if (globallyInfeasible)
            return new Schedule(new HashMap<>(), -1, false);

        long startTime = System.currentTimeMillis();
        long deadline = startTime + (long) (timeBudgetSec * 1000);

        Schedule bestSchedule = null;
        List<Individual> population = initPopulation();

        int noImprovementCount = 0;
        int noImprovementLimit = 100;
        boolean hitDeadline = false;

        for (int gen = 0; gen < maxGenerations; gen++) {
            // 1. Sort the population to identify the best and elites
            population.sort(Comparator.comparingInt(ind -> ind.getMakespan(this)));

            // 2. Update global best with the best individual of the current generation
            Individual genBest = population.get(0);
            int genBestMk = genBest.getMakespan(this);

            // we use Max value as infeasible as if we use -1, if will show as lower makespan
            if (genBestMk != Integer.MAX_VALUE) {
                if (bestSchedule == null || genBestMk < bestSchedule.getMakespan()) {
                    bestSchedule = decode(genBest.priorityList);
                    noImprovementCount = 0;
                } else {
                    noImprovementCount++;
                }
            } else {
                noImprovementCount++;
            }

            // 3. Termination checks
            if (System.currentTimeMillis() > deadline) {
                hitDeadline = true;
                break;
            }
            if (noImprovementCount >= noImprovementLimit) {
                break;
            }

            // 4. Elitism: carry over the 5% of the best members to the next generation
            List<Individual> nextGen = new ArrayList<>();
            int eliteSize = Math.max(1, populationSize / 20);
            for (int i = 0; i < eliteSize; i++)
                nextGen.add(population.get(i));

            // 5. Reproduction: Create children until the next generation is full
            while (nextGen.size() < populationSize) {
                Individual parent1 = tournamentSelection(population); 
                Individual parent2 = tournamentSelection(population);
                int[] childList = crossover(parent1.priorityList, parent2.priorityList); // Breeding
                mutate(childList);
                nextGen.add(new Individual(childList));
            }
            population = nextGen;
        }

        // Fallback for cases where no feasible schedule was ever found
        if (bestSchedule == null) {
            bestSchedule = new Schedule(new HashMap<>(), -1, false);
        }

        bestSchedule.setSolverName("GeneticAlgorithm");
        bestSchedule.setSolveTimeSeconds((System.currentTimeMillis() - startTime) / 1000.0);
        bestSchedule.setTimedOut(hitDeadline);
        return bestSchedule;
    }

    /**
     * Creates the initial population using randomized topological sorting.
     */
    private List<Individual> initPopulation() {
        List<Individual> pop = new ArrayList<>();
        for (int i = 0; i < populationSize; i++) {
            pop.add(new Individual(generateTopologicalRandomOrder()));
        }
        return pop;
    }

    /**
     * Generates a random permutation that respects precedence constraints.
     * it is simply used as a priority list, so no need care about resources yet 
     * since its not actually creating a valid schedule
     */
    private int[] generateTopologicalRandomOrder() {
        int n = instance.getActivities().size();
        int[] order = new int[n];
        
        // 1. Initialize in-degrees: count how many incoming precedence edges (predecessors) each activity has.
        Map<Integer, Integer> inDegree = new HashMap<>();
        for (int id : instance.getActivities().keySet()) {
            inDegree.put(id, predecessors.get(id).size());
        }
        
        // 2. Identify all "source" activities that have no predecessors and can start immediately.
        List<Integer> ready = new ArrayList<>();
        for (int id : inDegree.keySet())
            if (inDegree.get(id) == 0)
                ready.add(id);

        int count = 0;
        // 3. Process the graph until no more ready activities exist.
        while (!ready.isEmpty()) {
            // Randomly select one activity from the set of ready candidates.
            int idx = random.nextInt(ready.size()); 
            int actId = ready.remove(idx);
            order[count++] = actId;
            
            // 4. "Remove" the selected activity by decrementing the in-degree of its successors.
            for (int succ : instance.getActivities().get(actId).getSuccessors()) {
                inDegree.put(succ, inDegree.get(succ) - 1);
                // If a successor's in-degree drops to zero, all its requirements are met.
                if (inDegree.get(succ) == 0)
                    ready.add(succ);
            }
        }
        return order;
    }

    /**
     * Helper to bridge between GA evaluation and the Serial SGS decoder.
     */
    private int evaluate(int[] individual) {
        int mk = decode(individual).getMakespan();
        // -1 to indicate infeasible
        return (mk == -1) ? Integer.MAX_VALUE : mk;
    }

    /**
     * Converts a priority list into a schedule
     * For each activity in the list:
     * 1. Finds the earliest time it can start based on predecessors.
     * 2. Scans forward to find the first window where resources are available for the entire duration.
     */
    private Schedule decode(int[] priorityList) {
        int n = instance.getActivities().size();
        Map<Integer, Integer> startTimesMap = new HashMap<>();
        Map<Integer, Integer> activityFinishes = new HashMap<>();

        int[] resourceCaps = instance.getResourceCapacities();
        int numResources = resourceCaps.length;
        int[][] usage = new int[horizon][numResources];

        // Tracks activities that have been assigned a start time
        Set<Integer> scheduled = new HashSet<>();

        // Continue until every activity in the instance is scheduled
        while (scheduled.size() < n) {
            boolean progress = false;
            // Iterate through the priority list. The first "ready" activity found
            // will be scheduled next 
            for (int nextActId : priorityList) {
                if (scheduled.contains(nextActId))
                    continue;

                // 1. Precedence check: An activity is ready only if all its predecessors are finished
                boolean ready = true;
                int tStart = 0; // The Earliest Start Time
                for (int predId : predecessors.get(nextActId)) {
                    // if there are still predecessors not scheduled
                    if (!scheduled.contains(predId)) {
                        ready = false;
                        break;
                    }
                    // the earliest it can start is the maximum (aka latest) finish time of all predecessors
                    tStart = Math.max(tStart, activityFinishes.get(predId));
                }

                // if all precedence are done
                if (ready) {
                    Activity act = instance.getActivities().get(nextActId);
                    int duration = act.getDuration();

                    // 2. Resource check: Find the earliest contiguous window [tStart, tStart + duration)
                    // where remaining capacity >= activity demand for all resource types.
                    // this while loop is to check through all earliest starting time, (anything after horizon is infeasible since it cant fit into the worse case makespan)
                    while (tStart < horizon) {
                        boolean fits = true;
                        int conflictTime = -1;

                        // Check every time unit within the activity's duration
                        for (int t = tStart; t < tStart + duration; t++) {
                            if (t >= horizon) {
                                fits = false;
                                break;
                            }
                            for (int r = 0; r < numResources; r++) {
                                // just check if there is enough resources for the activity
                                if (usage[t][r] + act.demandAt(r) > resourceCaps[r]) {
                                    fits = false;
                                    conflictTime = t; // Identify where the bottleneck is
                                    break;
                                }
                            }
                            if (!fits)
                                break;
                        }

                        if (fits) {
                            break;
                        } else {
                            // If a conflict occurred at time 'conflictTime', 
                            // the next possible valid start time is afterwards so conflictTime + 1.
                            tStart = Math.max(tStart + 1, conflictTime + 1);
                        }
                    }

                    // Safety break: if we couldn't find a time when the resources is enough, schedule is infeasible
                    if (tStart >= horizon) {
                        progress = false;
                        break;
                    }

                    // 3. Schedule Update: Assign start time and update the resource profile
                    startTimesMap.put(nextActId, tStart);
                    activityFinishes.put(nextActId, tStart + duration);
                    
                    // Consume resources for the duration of the activity
                    for (int t = tStart; t < tStart + duration; t++) {
                        for (int r = 0; r < numResources; r++)
                            usage[t][r] += act.demandAt(r);
                    }
                    scheduled.add(nextActId);
                    progress = true;
                    // Once an activity is scheduled, restart the search through the priority list
                    break; // Pick next based on priority list again
                }
            }
            if (!progress)
                break; // Should not happen
        }

        // If not all activities were scheduled, the instance is infeasible
        boolean feasible = (scheduled.size() == n);
        Integer finish = feasible ? activityFinishes.get(instance.getSink()) : null;
        int makespan = (finish != null) ? finish : -1;
        return new Schedule(startTimesMap, makespan, feasible);
    }

    /**
     * Tournament Selection.
     * Get the best among the subset to be chosen for breeding.
     */
    private Individual tournamentSelection(List<Individual> population) {
        Individual best = population.get(random.nextInt(populationSize));
        for (int i = 0; i < 3; i++) {
            Individual competitor = population.get(random.nextInt(populationSize));
            if (competitor.getMakespan(this) < best.getMakespan(this))
                best = competitor;
        }
        return best;
    }

    /**
     * Preserves a subsequence from Parent 1 and fills the remaining slots using the 
     * relative order of activities in Parent 2. 
     * This is ideal for permutations as it prevents duplicate/missing genes.
     */
    private int[] crossover(int[] p1, int[] p2) {
        int n = p1.length;
        int[] child = new int[n];
        Arrays.fill(child, -1);
        int start = random.nextInt(n), end = random.nextInt(n);
        // Copy subsequence from parent 1
        for (int i = Math.min(start, end); i <= Math.max(start, end); i++)
            child[i] = p1[i];

        // fill up the rest with parent 2
        int cursor = 0;
        for (int val : p2) {
            // if child already has it then continue iteration to not have duplicate
            if (contains(child, val))
                continue;
            // if current slot in child is already filled
            while (cursor < n && child[cursor] != -1)
                cursor++;
            // fill up child until its full
            if (cursor < n)
                child[cursor] = val;
        }
        return child;
    }

    /**
     * Mutation: Swaps two random activities in the priority list.
     */
    private void mutate(int[] ind) {
        if (random.nextDouble() < mutationRate) {
            int i = random.nextInt(ind.length), j = random.nextInt(ind.length);
            int temp = ind[i];
            ind[i] = ind[j];
            ind[j] = temp;
        }
    }

    // Utility to check if a value is present in a portion of the array
    private boolean contains(int[] arr, int val) {
        for (int x : arr)
            if (x == val)
                return true;
        return false;
    }

    // Pre-calculates the reverse mapping of successors for faster precedence lookups
    private Map<Integer, List<Integer>> calculatePredecessors(RCPSPInstance inst) {
        Map<Integer, List<Integer>> preds = new HashMap<>();
        for (int id : inst.getActivities().keySet())
            preds.put(id, new ArrayList<>());
        for (Activity act : inst.getActivities().values()) {
            for (int succ : act.getSuccessors()) {
                preds.get(succ).add(act.getId());
            }
        }
        return preds;
    }
}