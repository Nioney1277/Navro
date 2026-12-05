package ac.navro.proxy.common.util.reach;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.compensated.cache.entity.state.CachedEntityState;

public class PositionInterpolator implements Cloneable {
    private final CachedEntityState entity;
    private Vec3 targetPos;
    private int step;

    public Vec3 getTargetPos() { return targetPos; }
    public int getStep() { return step; }

    public PositionInterpolator(CachedEntityState entity) {
        this.entity = entity;
    }

    public void refreshPositionAndAngles(Vec3 pow) {
        refreshPositionAndAngles(pow, 3);
    }

    public void refreshPositionAndAngles(Vec3 pow, int duration) {
        if (duration <= 0) {
            this.entity.setPos(pow);
            this.clear();
            return;
        }

        this.targetPos = pow;
        this.step = duration;
    }

    public boolean isInterpolating() {
        return this.step > 0;
    }

    public void tick() {
        if (!this.isInterpolating()) {
            this.clear();
            return;
        }

        if (this.step > 0 && this.targetPos != null) {
            if (this.step == 1) this.entity.setPos(this.targetPos.clone());
            else {
                float reciprocal = 1.0F / this.step;
                float x = this.entity.getPos().x + (this.targetPos.x - this.entity.getPos().x) * reciprocal;
                float y = this.entity.getPos().y + (this.targetPos.y - this.entity.getPos().y) * reciprocal;
                float z = this.entity.getPos().z + (this.targetPos.z - this.entity.getPos().z) * reciprocal;
                this.entity.setPos(new Vec3(x, y, z));
            }

            --this.step;
        }
    }

    public void clear() {
        this.step = 0;
        this.targetPos = null;
    }

    @Override
    public PositionInterpolator clone() {
        final PositionInterpolator clone = new PositionInterpolator(this.entity);
        clone.targetPos = this.targetPos;
        clone.step = this.step;
        return clone;
    }
}
