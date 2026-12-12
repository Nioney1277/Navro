package ac.navro.anticheat.prediction.fluid;

import ac.navro.anticheat.compensated.world.CompensatedWorld;
import ac.navro.anticheat.data.FluidState;
import ac.navro.anticheat.data.FluidState.Type;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.ArrayList;
import java.util.List;
import org.cloudburstmc.math.vector.Vector3i;

public final class LiquidPhysics {
    public static final float WATER_PUSH = 0.014F;
    public static final float LAVA_PUSH = 0.0035F;
    private static final float MIN_FLOW_LENGTH_SQUARED = 0.0001F * 0.0001F;
    private LiquidPhysics() { }

    public interface WorldAccess {
        boolean hasChunksAt(int minX, int minZ, int maxX, int maxZ);
        FluidState fluidAt(int x, int y, int z);
        boolean isAirAt(int x, int y, int z);
        Vec3 flowAt(int x, int y, int z, FluidState state);
        default HistoricalFluidQuery.Callbacks waterCallbacksAt(int x, int y, int z) {
            FluidState fluid = fluidAt(x, y, z);
            return new HistoricalFluidQuery.Callbacks(fluid.type() == Type.WATER
                    ? List.of(new HistoricalFluidQuery.Callback(-1, fluid)) : List.of(), true);
        }
        default HistoricalFluidQuery.Flow waterFlowAt(int x, int y, int z, FluidState fluid) {
            return new HistoricalFluidQuery.Flow(flowAt(x, y, z, fluid), true);
        }
    }

    public static Result sample(CompensatedWorld world, Box actor, boolean flying, int dimension) {
        return sampleLiquids(actor, flying, new WorldAccess() {
            public boolean hasChunksAt(int minX,int minZ,int maxX,int maxZ) {
                return world.hasChunksAt(minX,minZ,maxX,maxZ,dimension);
            }
            public FluidState fluidAt(int x,int y,int z) { return world.fluidAt(x,y,z,dimension); }
            public boolean isAirAt(int x,int y,int z) { return world.isAirAt(x,y,z,dimension); }
            public Vec3 flowAt(int x,int y,int z,FluidState fluid) { return world.flowAt(x,y,z,dimension); }
            public HistoricalFluidQuery.Callbacks waterCallbacksAt(int x,int y,int z) {
                return HistoricalFluidQuery.waterCallbacks(world,x,y,z,dimension);
            }
            public HistoricalFluidQuery.Flow waterFlowAt(int x,int y,int z,FluidState fluid) {
                return HistoricalFluidQuery.waterFlow(world,x,y,z,dimension);
            }
        }, world.protocolVersion());
    }

    public static Result sampleLiquids(Box actor, boolean flying, WorldAccess world) {
        return sampleLiquids(actor, flying, world, -1);
    }

    public static Result sampleLiquids(Box actor, boolean flying, WorldAccess world, int protocol) {
        final Sample lava = sample(actor, world, Type.LAVA, LAVA_PUSH, 0.1F, 0.4F, false);
        final Sample water = protocol == 313 ? sampleWater313(actor, world)
                : sample(actor, world, Type.WATER, WATER_PUSH, 0.001F, 0.401F, false);
        final Type selected = lava.touching() ? Type.LAVA
                : water.touching() ? Type.WATER : Type.EMPTY;
        final Vec3 push = !water.flowComplete() ? null : flying ? Vec3.ZERO
                : selected == Type.LAVA ? lava.appliedPush()
                : selected == Type.WATER ? water.appliedPush() : Vec3.ZERO;
        return new Result(water, lava, selected, push);
    }

    public enum Contact { YES, NO, UNKNOWN }
    public record WaterCallback(int x, int y, int z, int layer, FluidState fluid) { }

    private static Sample sampleWater313(Box actor, WorldAccess world) {
        Box region = actor.expand(1);
        Box box = contractedQueryBox(actor, 0.001F, 0.401F);
        if (!world.hasChunksAt((int) Math.floor(region.minX), (int) Math.floor(region.minZ),
                (int) Math.ceil(region.maxX), (int) Math.ceil(region.maxZ)))
            return new Sample(false, 0, false, Vec3.ZERO, null, box,
                    Contact.UNKNOWN, false, List.of(), "fluid_column_unknown");
        Box scan = flooredQueryBox(box, 0F, 1F);
        var callbacks = new ArrayList<WaterCallback>();
        boolean contactComplete = true, flowComplete = true, downward = false;
        float surface = 0F;
        Vec3 accumulated = new Vec3(0, 0, 0);
        for (int x = (int) scan.minX; x < (int) scan.maxX; x++)
            for (int y = (int) scan.minY; y < (int) scan.maxY; y++)
                for (int z = (int) scan.minZ; z < (int) scan.maxZ; z++) {
                    var layers = world.waterCallbacksAt(x, y, z);
                    contactComplete &= layers.complete();
                    flowComplete &= layers.complete();
                    for (var callback : layers.entries()) {
                        callbacks.add(new WaterCallback(x, y, z, callback.layer(), callback.fluid()));
                        surface = Math.max(surface, y + 1F);
                        var flow = world.waterFlowAt(x, y, z, callback.fluid());
                        if (!flow.complete()) { flowComplete = false; continue; }

                        accumulated = accumulated.add(flow.vector().multiply(0.5F));
                        downward |= flow.vector().y < 0F;
                    }
                }
        Contact contact = !callbacks.isEmpty() ? Contact.YES : contactComplete ? Contact.NO : Contact.UNKNOWN;
        float length = accumulated.length();
        Vec3 push = !flowComplete ? null : length >= .0001F
                ? accumulated.divide(length).multiply(WATER_PUSH) : Vec3.ZERO;
        return new Sample(contact == Contact.YES, surface, downward, accumulated, push, box,
                contact, flowComplete, callbacks, flowComplete ? null : "fluid_layer_or_flow_unknown");
    }

    private static Sample sample(Box actor, WorldAccess world, Type type,
                                 float strength, float horizontal, float vertical, boolean nativeScanBounds) {
        final Box region = actor.expand(1);
        if (!world.hasChunksAt((int) Math.floor(region.minX), (int) Math.floor(region.minZ),
                (int) Math.ceil(region.maxX), (int) Math.ceil(region.maxZ))) return Sample.EMPTY;
        final Box box = contractedQueryBox(actor, horizontal, vertical);


        final Box scan = nativeScanBounds ? flooredQueryBox(box, 0.0F, 1.0F) : box;
        final int minX = (int) Math.floor(scan.minX), maxX = nativeScanBounds
                ? (int) scan.maxX : (int) Math.floor(box.maxX + 1.0D);
        final int minY = (int) Math.floor(scan.minY), maxY = nativeScanBounds
                ? (int) scan.maxY : (int) Math.floor(box.maxY + 1.0D);
        final int minZ = (int) Math.floor(scan.minZ), maxZ = nativeScanBounds
                ? (int) scan.maxZ : (int) Math.floor(box.maxZ + 1.0D);
        boolean touching = false, downwardFlow = false, hasPositiveDepth = false;
        float highestSurface = -Float.MAX_VALUE;
        final List<Vector3i> cells = new ArrayList<>();
        for (int x = minX; x < maxX; x++) {
            for (int y = minY; y < maxY; y++) {
                for (int z = minZ; z < maxZ; z++) {
                    final FluidState fluid = world.fluidAt(x, y, z);
                    if (fluid.type() != type) continue;
                    touching = true;
                    highestSurface = Math.max(highestSurface, y + 1.0F);
                    cells.add(Vector3i.from(x, y, z));
                    hasPositiveDepth |= fluid.level() > 0
                            || positiveDepth(world, type, x - 1, y, z)
                            || positiveDepth(world, type, x + 1, y, z)
                            || positiveDepth(world, type, x, y, z - 1)
                            || positiveDepth(world, type, x, y, z + 1);
                }
            }
        }
        Vec3 accumulatedFlow = Vec3.ZERO;
        if (hasPositiveDepth) {
            for (Vector3i cell : cells) {
                final FluidState fluid = world.fluidAt(cell.getX(), cell.getY(), cell.getZ());
                final Vec3 flow = world.flowAt(cell.getX(), cell.getY(), cell.getZ(), fluid);

                accumulatedFlow = accumulatedFlow.add(nativeScanBounds ? flow.multiply(0.5F) : flow);
                downwardFlow |= flow.y < 0;
            }
        }
        final float lengthSquared = accumulatedFlow.lengthSquared();
        final Vec3 applied;
        if (nativeScanBounds) {

            final float length = (float) Math.sqrt(lengthSquared);
            applied = touching && length >= 0.0001F
                    ? accumulatedFlow.divide(length).multiply(strength) : Vec3.ZERO;
        } else {
            applied = touching && lengthSquared >= MIN_FLOW_LENGTH_SQUARED
                    ? accumulatedFlow.multiply(strength / (float) Math.sqrt(lengthSquared)) : Vec3.ZERO;
        }
        return new Sample(touching, touching ? highestSurface : 0, downwardFlow,
                accumulatedFlow, applied, box);
    }

    private static boolean positiveDepth(WorldAccess world, Type type, int x, int y, int z) {
        final FluidState fluid = world.fluidAt(x, y, z);
        return fluid.type() == type && fluid.level() > 0;
    }


    public static Box flooredQueryBox(Box source, float minOffset, float maxOffset) {
        return Box.fromNativeBounds((float) Math.floor(source.minX + minOffset),
                (float) Math.floor(source.minY + minOffset),
                (float) Math.floor(source.minZ + minOffset),
                (float) Math.floor(source.maxX + maxOffset),
                (float) Math.floor(source.maxY + maxOffset),
                (float) Math.floor(source.maxZ + maxOffset));
    }

    static Box contractedQueryBox(Box source, float horizontal, float vertical) {
        float minX = source.minX + horizontal, maxX = source.maxX - horizontal;
        float minY = source.minY + vertical, maxY = source.maxY - vertical;
        float minZ = source.minZ + horizontal, maxZ = source.maxZ - horizontal;
        if (minX > maxX) minX = maxX = (source.minX + source.maxX) * 0.5F;
        if (minY > maxY) minY = maxY = (source.minY + source.maxY) * 0.5F;
        if (minZ > maxZ) minZ = maxZ = (source.minZ + source.maxZ) * 0.5F;
        return new Box(minX, minY, minZ, maxX, maxY, maxZ);
    }

    public record Sample(boolean touching, float surfaceHeight, boolean downwardFlow,
                         Vec3 accumulatedFlow, Vec3 appliedPush, Box queryBox,
                         Contact contact, boolean flowComplete, List<WaterCallback> callbacks, String unknownReason) {
        public Sample { callbacks = List.copyOf(callbacks); }
        public Sample(boolean touching, float surfaceHeight, boolean downwardFlow,
                      Vec3 accumulatedFlow, Vec3 appliedPush, Box queryBox) {
            this(touching, surfaceHeight, downwardFlow, accumulatedFlow, appliedPush, queryBox,
                    touching ? Contact.YES : Contact.NO, true, List.of(), null);
        }
        public static final Sample EMPTY = new Sample(false, 0, false, Vec3.ZERO, Vec3.ZERO, Box.EMPTY);
    }
    public record Result(Sample water, Sample lava, Type selectedType, Vec3 selectedPush,
                         boolean controlsComplete, String unknownReason) {
        public Result(Sample water, Sample lava, Type selectedType, Vec3 selectedPush) {
            this(water, lava, selectedType, selectedPush, true, water.unknownReason());
        }
        public boolean modelAvailable() {
            return controlsComplete && water.contact() != Contact.UNKNOWN && water.flowComplete();
        }
        public Result unknownControls(String reason) { return new Result(water, lava, selectedType, null, false, reason); }
        public static final Result EMPTY = new Result(Sample.EMPTY, Sample.EMPTY, Type.EMPTY, Vec3.ZERO);
    }

    public static void requireModel(int protocol, Result result) {
        if (protocol == 313 && (result == null || !result.modelAvailable()))
            throw new LiquidPhysics.ModelUnavailable(result);
    }

    public static final class ModelUnavailable extends RuntimeException {
        private final LiquidPhysics.Result result;
        public ModelUnavailable(LiquidPhysics.Result result) {
            super(result == null || result.unknownReason() == null ? "fluid_model_unknown" : result.unknownReason());
            this.result = result;
        }
        public LiquidPhysics.Result result() { return result; }
    }

}
