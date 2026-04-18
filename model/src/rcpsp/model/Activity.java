package rcpsp.model;

import java.util.Arrays;

public final class Activity {
    private final int id;
    private final int duration;
    private final int[] successors;
    private final int[] resourceDemands;

    public Activity(int id, int duration, int[] successors, int[] resourceDemands) {
        this.id = id;
        this.duration = duration;
        this.successors = successors;
        this.resourceDemands = resourceDemands;
    }

    public int getId() {
        return id;
    }

    public int getDuration() {
        return duration;
    }

    public int[] getSuccessors() {
        return successors;
    }

    public int demandAt(int resourceIndex) {
        return resourceDemands[resourceIndex];
    }

    @Override
    public String toString() {
        return "Activity{id=" + id
                + ", duration=" + duration
                + ", successors=" + Arrays.toString(successors)
                + ", demands=" + Arrays.toString(resourceDemands)
                + '}';
    }
}
