package ac.navro.proxy.prediction.environment;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.common.data.FluidState;
import ac.navro.proxy.common.data.block.NetworkBlockState;
import ac.navro.proxy.prediction.compensated.world.base.CompensatedWorld;
import java.util.ArrayList;
import java.util.List;


public final class HistoricalFluidQuery {
    private HistoricalFluidQuery() { }
    public record Layer(NetworkBlockState state) {
        public static final Layer UNKNOWN = new Layer(null);
        public boolean known() { return state != null; }
    }
    private enum Material { AIR, WATER, LAVA, BLOCKING, NONBLOCKING, UNKNOWN }
    private record Cell(Layer main, Layer extra) { }
    public record Callback(int layer, FluidState fluid) { }
    public record Callbacks(List<Callback> entries, boolean complete) {
        public Callbacks { entries = List.copyOf(entries); }
    }
    public record Flow(Vec3 vector, boolean complete) {
        public static final Flow UNKNOWN = new Flow(null, false);
    }

    private static Material material(Layer layer) {
        if (!layer.known()) return Material.UNKNOWN;
        var state = layer.state();
        if (state.is("minecraft:air")) return Material.AIR;
        if (state.is("minecraft:water") || state.is("minecraft:flowing_water")) return Material.WATER;
        if (state.is("minecraft:lava") || state.is("minecraft:flowing_lava")) return Material.LAVA;




        if (state.is("minecraft:stone") || state.is("minecraft:grass")
                || state.is("minecraft:dirt") || state.is("minecraft:cobblestone")
                || state.is("minecraft:planks") || state.is("minecraft:sand")
                || state.is("minecraft:gravel")) return Material.BLOCKING;


        if (state.is("minecraft:ladder") || state.is("minecraft:vine")
                || state.is("minecraft:scaffolding")) return Material.NONBLOCKING;
        return Material.UNKNOWN;
    }
    private static Cell cell(CompensatedWorld world, int x, int y, int z, int dimension) {
        return new Cell(world.fluidLayerAt(x, y, z, dimension, 0),
                world.fluidLayerAt(x, y, z, dimension, 1));
    }
    private static int depth(Layer layer) {
        return layer.state().intProperty("liquid_depth", layer.state().blockData());
    }
    private static boolean validDepth(Layer layer) { return depth(layer) >= 0 && depth(layer) <= 15; }
    private static FluidState water(Layer layer) {
        int depth = depth(layer);
        return new FluidState(FluidState.Type.WATER,
                depth == 0 || depth >= 8 ? 8F / 9F : (8F - depth) / 9F, depth);
    }

    public static Callbacks waterCallbacks(CompensatedWorld world, int x, int y, int z, int dimension) {
        var cell = cell(world, x, y, z, dimension);
        var entries = new ArrayList<Callback>(2);
        boolean complete = true;
        for (int layer = 0; layer < 2; layer++) {
            Layer state = layer == 0 ? cell.main() : cell.extra();
            Material material = material(state);
            if (material == Material.UNKNOWN) complete = false;
            if (material == Material.WATER) {
                if (!validDepth(state)) complete = false;
                else entries.add(new Callback(layer, water(state)));
            }
        }
        return new Callbacks(entries, complete);
    }


    private static Layer liquid(Cell cell) {
        Material extra = material(cell.extra());
        if (extra == Material.UNKNOWN) return Layer.UNKNOWN;
        return extra == Material.AIR ? cell.main() : cell.extra();
    }
    private static int waterDepth(Layer layer) {
        if (material(layer) != Material.WATER) return -1;
        int depth = depth(layer);
        return depth > 7 ? 0 : depth;
    }
    private static boolean supported(Cell cell) {
        return material(cell.main()) != Material.UNKNOWN && material(cell.extra()) != Material.UNKNOWN
                && material(cell.main()) != Material.LAVA && material(cell.extra()) != Material.LAVA
                && (material(cell.main()) != Material.WATER || validDepth(cell.main()))
                && (material(cell.extra()) != Material.WATER || validDepth(cell.extra()));
    }

    public static boolean controlsComplete(CompensatedWorld world, int x, int y, int z, int dimension) {
        var cell = cell(world, x, y, z, dimension);

        return supported(cell) && (material(cell.extra()) == Material.AIR || material(cell.extra()) == Material.WATER);
    }


    public static Flow waterFlow(CompensatedWorld world, int x, int y, int z, int dimension) {
        Cell source = cell(world, x, y, z, dimension);
        if (!supported(source)) return Flow.UNKNOWN;
        Layer sourceLiquid = liquid(source);
        if (!sourceLiquid.known()) return Flow.UNKNOWN;
        int decay = waterDepth(sourceLiquid);
        Vec3 flow = new Vec3(0, 0, 0);

        int[][] directions = {{0, 1}, {-1, 0}, {0, -1}, {1, 0}};
        for (int[] direction : directions) {
            int nx = x + direction[0], nz = z + direction[1];
            Cell next = cell(world, nx, y, nz, dimension);
            if (!supported(next)) return Flow.UNKNOWN;


            Layer nextLiquid = liquid(next);
            if (!nextLiquid.known()) return Flow.UNKNOWN;
            int nextDecay = waterDepth(nextLiquid);
            if (nextDecay >= 0) {
                int difference = nextDecay - decay;
                flow = flow.add(direction[0] * difference, 0, direction[1] * difference);
            } else if (material(next.main()) != Material.BLOCKING) {

                Cell below = cell(world, nx, y - 1, nz, dimension);
                if (!supported(below)) return Flow.UNKNOWN;
                Layer belowLiquid = liquid(below);
                if (!belowLiquid.known()) return Flow.UNKNOWN;
                int belowDecay = waterDepth(belowLiquid);
                if (belowDecay >= 0) {
                    int difference = belowDecay + 8 - decay;
                    flow = flow.add(direction[0] * difference, 0, direction[1] * difference);
                }
            }
        }
        float length = flow.length();
        return new Flow(length >= 0.0001F ? flow.divide(length) : Vec3.ZERO, true);
    }
}
