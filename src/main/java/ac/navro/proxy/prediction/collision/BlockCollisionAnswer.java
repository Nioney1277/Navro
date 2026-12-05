package ac.navro.proxy.prediction.collision;

import java.util.List;


public record BlockCollisionAnswer(List<CollisionShapeEntry> entries, List<Unknown> unknowns) {
    public enum Reason {
        INVALID_QUERY, MISSING_CELL, MISSING_IDENTITY, MISSING_SHAPE,
        MISSING_ACTOR_CONTEXT, MISSING_BLOCK_ACTOR, MISSING_NEIGHBOR, MOVING_BLOCK,
        REPLAY_COMPLETENESS_UNRECORDED
    }
    public record Unknown(Integer x, Integer y, Integer z, Reason reason) { }
    public BlockCollisionAnswer {
        entries = List.copyOf(entries);
        unknowns = List.copyOf(unknowns);
    }
    public boolean shapesKnown() { return unknowns.isEmpty(); }
}
