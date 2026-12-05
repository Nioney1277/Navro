package ac.navro.proxy.prediction.collision;

import ac.navro.anticheat.util.math.Box;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class EntityCollisionHistory {
    private static final int MAX_ENTITIES = 3;
    private static final int MAX_COMBINATIONS = 64;

    private EntityCollisionHistory() { }

    public static List<Map<Long, Box>> candidateSets(List<EntityCollisionPhysics.Actor> actors, Box sweep,
                                                      Box proximity, long excludedRuntimeId, int dimension,
                                                      boolean targetStackable) {
        return candidateSets(actors, sweep, proximity, excludedRuntimeId, dimension, targetStackable, false);
    }

    public static List<Map<Long, Box>> candidateSets(List<EntityCollisionPhysics.Actor> actors, Box sweep,
                                                      Box proximity, long excludedRuntimeId, int dimension,
                                                      boolean targetStackable, boolean targetBoat) {
        if (sweep == null || !sweep.isValid() || proximity == null || !proximity.isValid()) return List.of();
        List<EntityCollisionPhysics.Actor> relevant = new ArrayList<>();
        List<List<Box>> choices = new ArrayList<>();
        for (var actor : actors) {
            if (actor.runtimeId() == excludedRuntimeId || actor.dimension() != dimension
                    || !(actor.boat() || actor.happyGhast())
                    || !EntityCollisionPhysics.canCollide(actor, targetStackable, targetBoat)) continue;
            Box current = actor.current();
            List<Box> actorChoices = new ArrayList<>();
            boolean hasPast = false;
            boolean intersects = current != null && current.isValid()
                    && sweep.intersects(current) && proximity.intersects(current);
            for (Box box : actor.history()) {
                if (box == null || !box.isValid()) continue;
                intersects |= sweep.intersects(box) && proximity.intersects(box);
                if (current == null || !current.equals(box)) hasPast = true;
                addDistinct(actorChoices, box);
            }
            if (!hasPast || !intersects) continue;
            if (current != null && current.isValid())
                addDistinct(actorChoices, current);
            if (actorChoices.isEmpty()) continue;
            relevant.add(actor);
            choices.add(actorChoices);
            if (relevant.size() > MAX_ENTITIES) return List.of();
        }
        if (relevant.isEmpty()) return List.of();

        int perEntityLimit = 1;
        while (perEntityLimit < 64 && powerAtMost(perEntityLimit + 1, relevant.size(), MAX_COMBINATIONS))
            perEntityLimit++;
        for (int i = 0; i < choices.size(); i++) choices.set(i, sample(choices.get(i), perEntityLimit));

        List<Map<Long, Box>> result = new ArrayList<>();
        enumerate(relevant, choices, 0, new LinkedHashMap<>(), result);
        return List.copyOf(result);
    }

    private static void addDistinct(List<Box> boxes, Box candidate) {
        if (boxes.stream().noneMatch(candidate::equals)) boxes.add(candidate);
    }

    private static boolean powerAtMost(int value, int exponent, int limit) {
        long result = 1;
        for (int i = 0; i < exponent; i++) {
            result *= value;
            if (result > limit) return false;
        }
        return true;
    }

    private static List<Box> sample(List<Box> choices, int limit) {
        if (choices.size() <= limit) return choices;
        if (limit <= 1) return List.of(choices.get(choices.size() - 1));
        List<Box> selected = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            int index = (int) Math.round((double) i * (choices.size() - 1) / (limit - 1));
            addDistinct(selected, choices.get(index));
        }
        return selected;
    }

    private static void enumerate(List<EntityCollisionPhysics.Actor> actors, List<List<Box>> choices,
                                  int index, Map<Long, Box> selected, List<Map<Long, Box>> result) {
        if (result.size() >= MAX_COMBINATIONS) return;
        if (index == actors.size()) {
            result.add(Map.copyOf(selected));
            return;
        }
        long runtimeId = actors.get(index).runtimeId();
        for (Box box : choices.get(index)) {
            selected.put(runtimeId, box);
            enumerate(actors, choices, index + 1, selected, result);
            if (result.size() >= MAX_COMBINATIONS) break;
        }
        selected.remove(runtimeId);
    }
}
