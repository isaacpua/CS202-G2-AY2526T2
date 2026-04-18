package rcpsp.model;

import java.util.Collections;
import java.util.Map;

public final class RCPSPInstance {
    private final String name;
    private final int nActivities;
    private final int nResources;
    private final Map<Integer, Activity> activities;
    private final int[] resourceCapacities;
    private final int sink;

    public RCPSPInstance(
            String name,
            int nActivities,
            int nResources,
            Map<Integer, Activity> activities,
            int[] resourceCapacities,
            int sink
    ) {
        this.name = name;
        this.nActivities = nActivities;
        this.nResources = nResources;
        this.activities = Collections.unmodifiableMap(activities);
        this.resourceCapacities = resourceCapacities;
        this.sink = sink;
    }

    public String getName() {
        return name;
    }

    /** Number of real (non-dummy) activities. */
    public int getNActivities() {
        return nActivities;
    }

    public int getNResources() {
        return nResources;
    }

    /** All activities including source (id=0) and sink. */
    public Map<Integer, Activity> getActivities() {
        return activities;
    }

    public int[] getResourceCapacities() {
        return resourceCapacities;
    }

    /** Id of the sink (end dummy) activity. */
    public int getSink() {
        return sink;
    }

    @Override
    public String toString() {
        return "RCPSPInstance{name='" + name + '\''
                + ", nActivities=" + nActivities
                + ", nResources=" + nResources
                + ", sink=" + sink
                + '}';
    }
}
