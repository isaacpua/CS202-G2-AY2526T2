package rcpsp.io;

import rcpsp.model.Activity;
import rcpsp.model.RCPSPInstance;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Parser for PSPLIB SM-format (.SCH) files used by the sm_j10 and sm_j20 benchmarks.
 *
 * File layout (all values whitespace-separated):
 * <pre>
 *   &lt;n_real_activities&gt;  &lt;n_resources&gt;
 *   -- precedence section (n_real + 2 lines, one per activity 0..sink) --
 *   &lt;act_id&gt;  &lt;n_successors&gt;  [succ_id...]
 *   ...
 *   -- resource section (n_real + 2 lines) --
 *   &lt;act_id&gt;  &lt;duration&gt;  [resource_demand...]
 *   ...
 *   -- capacity line --
 *   &lt;cap_r1&gt;  &lt;cap_r2&gt;  ...  &lt;cap_rK&gt;
 * </pre>
 *
 * Activity 0 is the source dummy (duration 0, no predecessors).
 * Activity {@code n_real + 1} is the sink dummy (duration 0, no successors).
 */
public final class SchParser {

    private SchParser() {
    }

    /**
     * Parse a single .SCH file and return the corresponding {@link RCPSPInstance}.
     *
     * @param path path to the .SCH file
     * @return parsed instance
     * @throws IOException          if the file cannot be read
     * @throws IllegalStateException if the file is malformed
     */
    public static RCPSPInstance parse(Path path) throws IOException {
        List<String[]> tokens = tokenize(path);
        int row = 0;

        // --- header ---
        String[] header = tokens.get(row++);
        int nReal = Integer.parseInt(header[0]);
        int nResources = Integer.parseInt(header[1]);
        int nTotal = nReal + 2; // source + nReal + sink
        int sinkId = nReal + 1;

        // --- precedence section ---
        int[][] successorTable = new int[nTotal][];
        for (int i = 0; i < nTotal; i++) {
            String[] line = tokens.get(row++);
            int nSucc = Integer.parseInt(line[1]);
            int[] succs = new int[nSucc];
            for (int s = 0; s < nSucc; s++) {
                succs[s] = Integer.parseInt(line[2 + s]);
            }
            successorTable[i] = succs;
        }

        // --- resource section ---
        int[] durations = new int[nTotal];
        int[][] demands = new int[nTotal][nResources];
        for (int i = 0; i < nTotal; i++) {
            String[] line = tokens.get(row++);
            int actId = Integer.parseInt(line[0]);
            durations[actId] = Integer.parseInt(line[1]);
            for (int r = 0; r < nResources; r++) {
                demands[actId][r] = Integer.parseInt(line[2 + r]);
            }
        }

        // --- capacity line ---
        String[] capLine = tokens.get(row);
        int[] capacities = new int[nResources];
        for (int r = 0; r < nResources; r++) {
            capacities[r] = Integer.parseInt(capLine[r]);
        }

        // --- build activity map ---
        Map<Integer, Activity> activities = new HashMap<>(nTotal);
        for (int id = 0; id < nTotal; id++) {
            activities.put(id, new Activity(id, durations[id], successorTable[id], demands[id]));
        }

        String name = stripExtension(path.getFileName().toString());
        return new RCPSPInstance(name, nReal, nResources, activities, capacities, sinkId);
    }

    /**
     * Parse all .SCH files in {@code dir}, sorted by file name, and return the list of instances.
     *
     * @param dir directory containing .SCH files
     * @return list of parsed instances, sorted by file name
     * @throws IOException if the directory cannot be read or any file fails to parse
     */
    public static List<RCPSPInstance> parseAllInDirectory(Path dir) throws IOException {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.SCH")) {
            for (Path p : stream) {
                files.add(p);
            }
        }
        files.sort(Comparator.comparing(p -> p.getFileName().toString()));

        List<RCPSPInstance> instances = new ArrayList<>(files.size());
        for (Path f : files) {
            instances.add(parse(f));
        }
        return instances;
    }

    // --- helpers ---

    private static List<String[]> tokenize(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path);
        List<String[]> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed.split("\\s+"));
            }
        }
        return result;
    }

    private static String stripExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot >= 0 ? filename.substring(0, dot) : filename;
    }
}
