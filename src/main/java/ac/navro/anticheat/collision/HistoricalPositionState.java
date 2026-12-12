package ac.navro.anticheat.collision;

import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;


public final class HistoricalPositionState {
    public record Snapshot(boolean known, Box physicalBox, Vec3 nativePosition,
                           float heightOffset, float persistentStepOffset,
                           boolean reconstructedPosition, float lastReconstructionStepOffset) {
        public Snapshot {
            physicalBox = physicalBox == null ? null : physicalBox.clone();
            nativePosition = nativePosition == null ? null : nativePosition.clone();
        }
        @Override public Box physicalBox() { return physicalBox == null ? null : physicalBox.clone(); }
        @Override public Vec3 nativePosition() { return nativePosition == null ? null : nativePosition.clone(); }
    }

    private Snapshot frame = unknown();
    private static Snapshot unknown() { return new Snapshot(false, null, null, 0, 0, false, 0); }
    public Snapshot snapshot() { return frame; }
    public void restore(Snapshot saved) { frame = saved == null ? unknown() : saved; }
    public boolean known() { return frame.known(); }
    public void invalidate() { frame = unknown(); }


    public void initializeConstructed(Box physicalBox, float nativeHeightOffset) {
        frame = reconstruct(physicalBox, nativeHeightOffset, 0, false);
    }


    public boolean ordinaryMove(Box finalPhysicalBox, LegacyCollisionSolver.StepTrace step,
                                boolean eligibleLocalIdentity) {
        return ordinaryMove(313, finalPhysicalBox, step, eligibleLocalIdentity);
    }


    public boolean ordinaryMove(int protocol, Box finalPhysicalBox, LegacyCollisionSolver.StepTrace step,
                                boolean eligibleLocalIdentity) {
        if (!known() || step == null) return false;
        float offset = frame.persistentStepOffset();
        if (step.accepted() && eligibleLocalIdentity) offset += protocol == 361 || HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol)
                ? step.stepOffsetIncrement() : step.actualUpY();
        frame = reconstruct(finalPhysicalBox, frame.heightOffset(), offset, true);
        return true;
    }


    public boolean noCollisionMove(Box finalPhysicalBox) {
        if (!known()) return false;
        frame = reconstruct(finalPhysicalBox, frame.heightOffset(), frame.persistentStepOffset(), false);
        return true;
    }


    public void missingWorldReturn() { }






    public boolean setPosition(Vec3 nativePosition, Box rebuiltPhysicalBox) {
        if (!known()) return false;
        frame = new Snapshot(true, rebuiltPhysicalBox, nativePosition, frame.heightOffset(),
                frame.persistentStepOffset(), false, 0);
        return true;
    }


    public boolean setHeightOffset(float heightOffset, Box rebuiltPhysicalBox) {
        if (!known()) return false;
        frame = new Snapshot(true, rebuiltPhysicalBox, frame.nativePosition(), heightOffset,
                frame.persistentStepOffset(), false, 0);
        return true;
    }


    public boolean setSize(Box rebuiltPhysicalBox) {
        if (!known()) return false;
        frame = new Snapshot(true, rebuiltPhysicalBox, frame.nativePosition(), frame.heightOffset(),
                frame.persistentStepOffset(), frame.reconstructedPosition(), frame.lastReconstructionStepOffset());
        return true;
    }


    public boolean resetFromActualRidingHandler() {
        if (!known()) return false;
        frame = new Snapshot(true, frame.physicalBox(), frame.nativePosition(), frame.heightOffset(),
                0, frame.reconstructedPosition(), frame.lastReconstructionStepOffset());
        return true;
    }

    private static Snapshot reconstruct(Box box, float height, float usedOffset, boolean damp) {
        Vec3 position = new Vec3((box.maxX + box.minX) * .5F,
                (height + box.minY) - usedOffset, (box.maxZ + box.minZ) * .5F);
        float nextOffset = damp ? usedOffset * .4F : usedOffset;
        return new Snapshot(true, box, position, height, nextOffset, true, usedOffset);
    }
}
