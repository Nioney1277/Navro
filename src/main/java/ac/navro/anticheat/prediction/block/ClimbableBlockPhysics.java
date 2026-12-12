package ac.navro.anticheat.prediction.block;

import ac.navro.anticheat.collision.PlayerCollisionWorld;
import ac.navro.anticheat.collision.ScaffoldingCollision;
import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.data.block.NavroBlockState;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;

public final class ClimbableBlockPhysics {
    private ClimbableBlockPhysics() { }
    private static int floor(float value){return (int)Math.floor(value);}


    public static boolean usesHistoricalClimbing(int protocol) {
        return protocol == 282 || protocol == 291 || protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361;
    }

    public static NavroBlockState blockAtFeet(PlayerSimulation player, PlayerCollisionWorld world) {
        final int x = floor(player.position.x);
        final int y = floor(player.boundingBox.minY);
        final int z = floor(player.position.z);
        return world.isChunkLoaded(x, z) ? world.getBlockState(x, y, z, 0) : null;
    }

    public static boolean isClimbing(PlayerSimulation player) {
        return isClimbing(player, player.compensatedWorld);
    }

    static boolean isClimbing(PlayerSimulation player, PlayerCollisionWorld world) {
        if (player.getFlagTracker().has("WALLCLIMBING")) return true;
        if (!player.getFlagTracker().has("CAN_CLIMB")) return false;
        final NavroBlockState feet = blockAtFeet(player, world);
        if (usesHistoricalClimbing(player.livePlayer.protocolVersion())) {
            return isLegacyClimbing(true, false, feet == null ? null : feet.getNetworkState().identifier());
        }
        return feet != null && feet.hasClimbableProperty();
    }

    public static boolean hasClimbHaltAtFeet(PlayerSimulation player) {
        final NavroBlockState feet = blockAtFeet(player, player.compensatedWorld);
        return feet != null && feet.hasClimbHaltProperty();
    }

    public static Vec3 clampDownwardMovement(PlayerSimulation player, Vec3 velocity) {
        if (usesHistoricalClimbing(player.livePlayer.protocolVersion())) {
            boolean climbing = isClimbing(player);
            if (climbing) player.fallDistance = 0;
            return clampDownwardMovement(player.livePlayer.protocolVersion(), velocity, climbing, false,
                    player.getFlagTracker().has("SNEAKING"), false);
        }
        final NavroBlockState feet = blockAtFeet(player, player.compensatedWorld);
        final boolean powderSnow = feet != null && isPowderSnow(feet)
                && player.canStandOnSnow();
        return clampDownwardMovement(velocity, isClimbing(player), powderSnow,
                player.getFlagTracker().has("SNEAKING"),
                feet != null && feet.hasClimbHaltProperty());
    }


    public static boolean isLegacyClimbing(boolean canClimb, boolean wallClimbing, String block) {
        return wallClimbing || canClimb && ("minecraft:ladder".equals(block) || "minecraft:vine".equals(block));
    }

    public static Vec3 clampDownwardMovement(int protocol, Vec3 velocity, boolean climbing,
                                             boolean powderSnow, boolean sneaking, boolean haltAtFeet) {
        if (!usesHistoricalClimbing(protocol)) {
            return clampDownwardMovement(velocity, climbing, powderSnow, sneaking, haltAtFeet);
        }
        if (!climbing) return velocity;

        float y = protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361
                ? (velocity.y < -0.2F ? -0.2F : velocity.y)
                : (velocity.y < -0.15D ? -0.15F : velocity.y);
        if (sneaking && y < 0) y = 0;
        return new Vec3(velocity.x, y, velocity.z);
    }

    static Vec3 clampDownwardMovement(Vec3 velocity, boolean climbing, boolean powderSnow,
                                     boolean sneaking, boolean haltAtFeet) {
        if (!climbing && !powderSnow) return velocity;
        float y = Math.max(velocity.y, -0.2F);
        if (y < 0 && sneaking && haltAtFeet) y = 0;
        return new Vec3(velocity.x, y, velocity.z);
    }


    public static void applyAutoClimb(PlayerSimulation player) {
        if (player.horizontalCollision && isClimbing(player)) player.velocity.y = 0.2F;
    }

    public static boolean isJumping(PlayerSimulation player) {
        return !player.getFlagTracker().isFlying()
                && (player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING)
                || player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.AUTO_JUMPING_IN_WATER)
                || player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.ASCEND_BLOCK));
    }

    static boolean isAscending(PlayerSimulation player) {
        return isJumping(player)
                && !player.getFlagTracker().has(ScaffoldingCollision.DESCEND_THROUGH_BLOCK_FLAG)
                && (player.getFlagTracker().has("IN_SCAFFOLDING")
                || player.getFlagTracker().has("IN_ASCENDABLE_BLOCK"));
    }



    private static boolean usesHistoricalScaffoldingLifecycle(int protocol) {
        return protocol == 313;
    }

    public static Vec3 applyBlockJump(PlayerSimulation player, Vec3 velocity, boolean climbing) {

        if (MovementPhysics.usesLegacyMovement(player.livePlayer.protocolVersion())) return null;

        if (player.livePlayer.protocolVersion() == 340 && !isAscending(player)) return null;
        if (usesHistoricalScaffoldingLifecycle(player.livePlayer.protocolVersion())) {

            return canAscendHistoricalScaffolding(player)
                    ? new Vec3(velocity.x, 0.15F, velocity.z) : null;
        }
        if ((player.livePlayer.protocolVersion() == 354 || player.livePlayer.protocolVersion() == 361) && climbing
                && !player.getFlagTracker().isFlying()
                && player.vehicleData == null && !player.getFlagTracker().has("RIDING")
                && (player.hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.START_JUMPING)
                || player.hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING))) {


            return new Vec3(velocity.x, .2F, velocity.z);
        }
        if (!isJumping(player)) return null;
        if (isAscending(player)) return new Vec3(velocity.x, 0.15F, velocity.z);


        if (climbing && player.livePlayer.protocolVersion() != 332) return new Vec3(velocity.x, 0.2F, velocity.z);
        return null;
    }

    public static void recordAcceptedJump(PlayerSimulation player) {
        if (MovementPhysics.usesLegacyMovement(player.livePlayer.protocolVersion())) return;
        if (usesHistoricalScaffoldingLifecycle(player.livePlayer.protocolVersion())) {


            return;
        }
        if (isAscending(player)) player.climbJumpDelay = 10;
    }

    public static void recordAcceptedJump(PlayerSimulation player, Vec3 beforeJump, Vec3 afterJump) {
        if (usesHistoricalScaffoldingLifecycle(player.livePlayer.protocolVersion()) && beforeJump != afterJump
                && afterJump.y == 0.15F && canAscendHistoricalScaffolding(player)) {
            player.climbJumpDelay = 10;
        }
    }

    public static boolean canAscendHistoricalScaffolding(boolean flying, boolean riding,
                                                          boolean jumping, boolean inScaffolding,
                                                          boolean fallThrough) {
        return !flying && !riding && jumping && inScaffolding && !fallThrough;
    }

    private static boolean canAscendHistoricalScaffolding(PlayerSimulation player) {
        return canAscendHistoricalScaffolding(player.getFlagTracker().isFlying(),
                player.vehicleData != null || player.getFlagTracker().has("RIDING"),
                player.hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING)
                        || player.hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.START_JUMPING),
                player.getFlagTracker().has("IN_SCAFFOLDING"),
                player.getFlagTracker().has(ScaffoldingCollision.DESCEND_THROUGH_BLOCK_FLAG));
    }

    public static void refreshFlags(PlayerSimulation player) {
        refreshFlags(player, player.compensatedWorld, player.canStandOnSnow());
    }

    static void refreshFlags(PlayerSimulation player, PlayerCollisionWorld world, boolean canStandOnSnow) {
        final Box box = player.boundingBox;
        final int inY = floor(box.minY);
        final int overY = floor(box.minY - 1.0F);
        if (usesHistoricalScaffoldingLifecycle(player.livePlayer.protocolVersion())) {
            player.getFlagTracker().set("IN_SCAFFOLDING", historicalScaffoldingAtHeight(world, box, inY));
            player.getFlagTracker().set("OVER_SCAFFOLDING", historicalScaffoldingAtHeight(world, box, overY));
            player.getFlagTracker().set("IN_ASCENDABLE_BLOCK", false);
            player.getFlagTracker().set("OVER_DESCENDABLE_BLOCK", false);
            return;
        }
        player.getFlagTracker().set("IN_SCAFFOLDING",
                anyBlock(world, box, inY, false, canStandOnSnow));
        player.getFlagTracker().set("OVER_SCAFFOLDING",
                anyBlock(world, box, overY, false, canStandOnSnow));
        player.getFlagTracker().set("IN_ASCENDABLE_BLOCK",
                anyBlock(world, box, inY, true, canStandOnSnow));
        player.getFlagTracker().set("OVER_DESCENDABLE_BLOCK",
                anyBlock(world, box, overY, true, canStandOnSnow));
    }

    private static boolean historicalScaffoldingAtHeight(PlayerCollisionWorld world, Box box, int y) {

        for (int x = floor(box.minX); x < (int) Math.ceil(box.maxX); x++) {
            for (int z = floor(box.minZ); z < (int) Math.ceil(box.maxZ); z++) {
                if (!world.isChunkLoaded(x, z)) continue;
                if (!world.getBlockState(x, y, z, 0).isScaffolding()) continue;
                final NavroBlockState below = world.getBlockState(x, y - 1, z, 0);
                String identity = below.getNetworkState().identifier();
                if (!"minecraft:air".equals(identity)
                        && !"minecraft:water".equals(identity)
                        && !"minecraft:flowing_water".equals(identity)) return true;
            }
        }
        return false;
    }

    private static boolean anyBlock(PlayerCollisionWorld world, Box box, int y,
                                    boolean ascendable, boolean canStandOnSnow) {
        for (int x = floor(box.minX); x <= floor(box.maxX); x++) {
            for (int z = floor(box.minZ); z <= floor(box.maxZ); z++) {
                if (!world.isChunkLoaded(x, z)) continue;
                final NavroBlockState state = world.getBlockState(x, y, z, 0);
                if (ascendable && isPowderSnow(state)) {
                    if (canStandOnSnow) return true;
                    continue;
                }
                if (!state.isScaffolding()) continue;
                if (!ascendable) return true;
                final NavroBlockState below = world.getBlockState(x, y - 1, z, 0);
                if (!below.isAir() && !below.isWater()
                        && !NavroBlockState.isWater(below.nativeId())
                        && !below.getNetworkState().is("minecraft:water")
                        && !below.getNetworkState().is("minecraft:flowing_water")) return true;
            }
        }
        return false;
    }

    private static boolean isPowderSnow(NavroBlockState state) {
        return state.nativeId() == NativeIds.BlockID.POWDER_SNOW
                || state.getNetworkState().is("minecraft:powder_snow");
    }
}
