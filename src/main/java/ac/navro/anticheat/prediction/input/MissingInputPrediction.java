package ac.navro.anticheat.prediction.input;

import ac.navro.anticheat.collision.CollisionPhysicsState;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.PredictionState;
import ac.navro.anticheat.prediction.data.OmittedEndState;
import ac.navro.anticheat.prediction.data.OmittedVelocityFrame;
import ac.navro.anticheat.prediction.data.VelocityType;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;


public final class MissingInputPrediction {

    private static final int MAX_HIDDEN_STEPS = 20;
    private static final int MAX_EXPANDED_STATES = 24;
    private static final int MAX_END_VELOCITIES = 8;
    private static final int MAX_TRANSITION_TRIALS = 1024;
    private static final Vec3[] DIRECTIONS = {
        new Vec3(0, 0, 0),
        new Vec3(1, 0, 0),
        new Vec3(0, 0, 1),
        new Vec3(-1, 0, 0),
        new Vec3(0, 0, -1),
        InputMath.bounded(new Vec3(1, 0, 1)),
        InputMath.bounded(new Vec3(1, 0, -1)),
        InputMath.bounded(new Vec3(-1, 0, 1)),
        InputMath.bounded(new Vec3(-1, 0, -1))
    };
    private static final Vec3[] LEGACY_BUTTON_DIRECTIONS = legacyButtonDirections();

    private static Vec3[] legacyButtonDirections() {
        var directions = new java.util.ArrayList<Vec3>(java.util.List.of(DIRECTIONS));



        for (int buttons = 0; buttons < 64; buttons++) {
            int forward =
                    (buttons & 1)
                            - ((buttons >> 1) & 1)
                            + ((buttons >> 4) & 1)
                            + ((buttons >> 5) & 1);
            int lateral =
                    ((buttons >> 2) & 1)
                            - ((buttons >> 3) & 1)
                            + ((buttons >> 4) & 1)
                            - ((buttons >> 5) & 1);
            float length = (float) Math.sqrt(lateral * lateral + forward * forward);
            var direction =
                    length == 0
                            ? new Vec3(0, 0, 0)
                            : new Vec3(lateral / length, 0, forward / length);
            if (directions.stream().noneMatch(v -> v.x == direction.x && v.z == direction.z))
                directions.add(direction);
        }
        return directions.toArray(Vec3[]::new);
    }

    static Vec3[] directions(int protocol) {
        return protocol == 282 || protocol == 291 || protocol == 313 || protocol == 332 || protocol == 340
                ? LEGACY_BUTTON_DIRECTIONS
                : DIRECTIONS;
    }

    private MissingInputPrediction() {}

    public static boolean needed(PlayerSimulation p) {
        return p.livePlayer.rawInputPosition() != null
                && p.livePlayer.movementInputSource() == InputMath.Source.NONE
                && p.vehicleData == null
                && (!p.livePlayer.isMovementExempted()
                        || ac.navro.anticheat.prediction.physics.FlightPhysics.usesHistoricalFlight(
                                        p.livePlayer.protocolVersion())
                                && !p.livePlayer.isExempted())
                && !p.doingInventoryAction;
    }

    @FunctionalInterface
    public interface Trial {
        void run(long tick, CollisionPhysicsState.Snapshot replay, boolean continuation);
    }

    public static void run(
            PlayerSimulation p, long tick, CollisionPhysicsState.Snapshot replay, Trial trial) {
        var initial = PredictionState.capture(p);
        var selectedEnd = endState(p);
        Vec3 lastSent = MovePlayerSendPolicy.spatialPosition(p);
        float yaw = p.yaw, pitch = p.pitch;
        var lastRotation = p.livePlayer.previousInputRotation();
        var observedRotation = p.livePlayer.rawInputRotation();
        boolean movePlayer = MovePlayerSendPolicy.supports(p);
        var terrainBefore =
                movePlayer
                        ? p.session
                                .blockBreakPrediction()
                                .terrainBeforeMovement(p.livePlayer.simulationFrame())
                        : java.util.Map.<org.cloudburstmc.math.vector.Vector3i, Integer>of();
        Set<PlayerAuthInputData> actions = Set.copyOf(p.inputData);
        boolean jumping = actions.contains(PlayerAuthInputData.START_JUMPING);
        var hiddenActions = new java.util.HashSet<>(actions);
        hiddenActions.remove(PlayerAuthInputData.START_JUMPING);
        Set<PlayerAuthInputData> observedActions =
                jumping ? Set.of(PlayerAuthInputData.START_JUMPING) : Set.of();
        boolean mayHide =
                movePlayer
                        && !p.livePlayer.hasClientVelocity()
                        && !p.livePlayer.hasClientCollisionFlags()
                        && lastRotation != null
                        && lastRotation.finite()
                        && observedRotation != null
                        && observedRotation.finite()
                        && !p.livePlayer.isMovementExempted()
                        && !actions.contains(PlayerAuthInputData.HANDLE_TELEPORT);
        boolean previousVelocities = mayHide && validPreviousVelocities(p);
        boolean retainVelocities =
                mayHide
                        && ordinaryGround(p)
                        && (p.horizontalCollision
                                || previousVelocities
                                || !terrainBefore.isEmpty()
                                || touchingWall(p))
                        && (actions.isEmpty() || jumping && actions.size() == 1)
                        && p.certainVelocity == null
                        && p.uncertainVelocity == null;
        var externalImpulse = p.certainVelocity;
        var ends = new ArrayList<End>();
        var pending = new ArrayList<Node>();
        var discreteSeeds = new ArrayList<Node>();
        pending.add(
                new Node(
                        initial,
                        0,
                        replay,
                        0,
                        !terrainBefore.isEmpty(),
                        0,
                        false,
                        null,
                        p.position.clone(),
                        p.velocity.clone()));
        int seedCount = 1;
        if (mayHide
                && externalImpulse != null
                && externalImpulse.getType() == VelocityType.VELOCITY)
            pending.add(
                    new Node(
                            initial,
                            0,
                            replay,
                            0,
                            !terrainBefore.isEmpty(),
                            seedCount++,
                            true,
                            null,
                            p.position.clone(),
                            p.velocity.clone()));
        Result best = null;
        var velocityBudget = new HiddenRotationPrediction.Budget(96);
        if (previousVelocities) {
            var frame = p.omittedVelocityFrame;
            var ranges = frame.ranges();
            EndVelocityUncertainty.Fit bestFit = null;
            for (var range : ranges)
                for (Vec3 direction : directions(p.livePlayer.protocolVersion())) {
                    var fitted =
                            EndVelocityUncertainty.fit(
                                    p,
                                    tick,
                                    initial,
                                    range,
                                    direction,
                                    yaw,
                                    pitch,
                                    actions,
                                    trial,
                                    velocityBudget);
                    if (fitted == null) continue;
                    if (bestFit == null || fitted.error() < bestFit.error()) bestFit = fitted;
                    if (retainVelocities && fitted.error() == 0) {
                        fitted.end().restore(p);
                        rememberEnd(p, ends, jumping);
                    }
                    if (fitted.error() == 0) break;
                }
            if (bestFit != null) {
                best = new Result(bestFit.error(), bestFit.end(), 0, seedCount);
                bestFit.start().restore(p);
                pending.add(
                        new Node(
                                bestFit.start(),
                                0,
                                null,
                                0,
                                !terrainBefore.isEmpty(),
                                seedCount++,
                                false,
                                null,
                                p.position.clone(),
                                p.velocity.clone()));
            }


            for (var end : frame.candidates()) {
                if (EndVelocityUncertainty.sameState(end, selectedEnd)) continue;
                initial.restore(p);
                p.velocity = end.velocity().clone();
                p.lastTickFinalVelocity = p.velocity.clone();
                p.afterCollision = end.afterCollision().clone();
                p.horizontalCollision = end.horizontal();
                p.verticalCollision = end.vertical();
                p.onGround = end.ground();
                p.livePlayer.setVelocity(p.velocity);
                p.livePlayer.setAfterCollision(p.afterCollision);
                p.livePlayer.setCollisionResult(
                        p.horizontalCollision, p.verticalCollision, p.onGround);
                p.collisionPhysics.restoreRuntimeSnapshot(end.collision());
                var seed =
                        new Node(
                                PredictionState.capture(p),
                                0,
                                null,
                                0,
                                !terrainBefore.isEmpty(),
                                seedCount++,
                                false,
                                null,
                                p.position.clone(),
                                p.velocity.clone());
                if (ranges.stream().anyMatch(range -> range.covers(end))) discreteSeeds.add(seed);
                else pending.add(seed);
            }
            initial.restore(p);
        }
        int expanded = 0;
        boolean limited = false;
        var rotationBudget = new HiddenRotationPrediction.Budget();
        var rotationBounds = mayHide ? HiddenRotationPrediction.bounds(lastRotation) : null;



        var observedChoices = new java.util.HashMap<Integer, List<Vec3>>();
        var hiddenChoices = new java.util.HashMap<Integer, List<Vec3>>();
        var refinedEdges = new java.util.HashSet<Edge>();
        var layer = new ArrayList<Node>(pending);

        while (!layer.isEmpty() && expanded < MAX_EXPANDED_STATES) {
            var nextLayer = new ArrayList<Node>();
            for (Node node : layer) {
                if (expanded >= MAX_EXPANDED_STATES) {
                    limited = true;
                    break;
                }
                expanded++;
                var collisions = node.replay;
                Vec3 closestDirection = null;
                float closestError = Float.POSITIVE_INFINITY;
                var rankedDirections = new ArrayList<DirectionError>();
                var choices =
                        node.hidden == 0 || !retainVelocities
                                ? java.util.Arrays.asList(
                                        directions(p.livePlayer.protocolVersion()))
                                : observedChoices.get(node.seed);
                for (Vec3 direction : choices) {
                    node.state.restore(p);
                    prepare(p, direction, yaw, pitch, node.hidden == 0 ? actions : observedActions);
                    if (node.impulsePending) p.certainVelocity = externalImpulse;
                    trial.run(tick, collisions, node.hidden != 0);
                    if (collisions == null) collisions = p.collisionPhysics.snapshot();
                    float error = residual(p);
                    if (best == null || error < best.error)
                        best =
                                new Result(
                                        error, PredictionState.capture(p), node.hidden, node.seed);
                    if (retainVelocities && error == 0) {
                        rememberEnd(p, ends, jumping);
                    }
                    if (error < closestError) {
                        closestDirection = direction;
                        closestError = error;
                    }
                    rankedDirections.add(new DirectionError(direction, error));
                }
                if (node.hidden == 0)
                    observedChoices.put(
                            node.seed,
                            rankedDirections.stream()
                                    .sorted(Comparator.comparingDouble(DirectionError::error))
                                    .limit(4)
                                    .map(DirectionError::direction)
                                    .toList());
                if (!mayHide || best.error == 0 && (!retainVelocities || distinguishableEnds(ends)))
                    continue;



                var expansion = new ArrayList<PredictionState>();
                expansion.add(node.state);
                if (node.edge != null
                        && !rotationBudget.limited
                        && closestDirection != null
                        && refinedEdges.add(node.edge)) {
                    Edge edge = node.edge;
                    Trial hiddenTrial =
                            edge.beforeBreak
                                    ? (frame, saved, continuation) ->
                                            p.session
                                                    .world()
                                                    .withLayerZeroQueries(
                                                            terrainBefore,
                                                            () ->
                                                                    trial.run(
                                                                            frame,
                                                                            null,
                                                                            continuation))
                                    : trial;
                    for (var finalDirection :
                            sameVector(edge.direction, closestDirection)
                                    ? List.of(edge.direction)
                                    : List.of(edge.direction, closestDirection)) {
                        var fitted =
                                HiddenRotationPrediction.refine(
                                        p,
                                        tick,
                                        edge.start,
                                        edge.replay,
                                        node.hidden > 1,
                                        edge.direction,
                                        finalDirection,
                                        lastSent,
                                        lastRotation,
                                        observedRotation,
                                        edge.actions,
                                        observedActions,
                                        hiddenTrial,
                                        trial,
                                        rotationBudget);
                        if (fitted != null) {
                            if (fitted.error() < best.error)
                                best =
                                        new Result(
                                                fitted.error(),
                                                fitted.observed(),
                                                node.hidden,
                                                node.seed);
                            if (retainVelocities && fitted.error() == 0) {
                                fitted.observed().restore(p);
                                rememberEnd(p, ends, jumping);
                            }
                            expansion.add(fitted.hidden());
                        }
                    }
                }
                if (node.hidden == MAX_HIDDEN_STEPS || expanded == MAX_EXPANDED_STATES) {
                    limited = true;
                    continue;
                }


                var possibleHidden =
                        node.hidden == 0 || !retainVelocities
                                ? java.util.Arrays.asList(
                                        directions(p.livePlayer.protocolVersion()))
                                : hiddenChoices.get(node.seed);
                var viable = node.hidden == 0 ? new ArrayList<Vec3>() : null;
                for (var state : expansion)
                    for (Vec3 direction : possibleHidden) {
                        for (boolean beforeBreak :
                                node.beforeBreak
                                        ? new boolean[] {false, true}
                                        : new boolean[] {false}) {
                            var bounds = rotationBounds;
                            float[] turns =
                                    direction.horizontalLengthSquared() == 0
                                            ? new float[] {0}
                                            : new float[] {0, bounds.min(), bounds.max()};
                            for (float turn : turns) {
                                state.restore(p);
                                var rotation = HiddenRotationPrediction.turned(lastRotation, turn);
                                Set<PlayerAuthInputData> stepActions =
                                        node.hidden == 0 ? hiddenActions : Set.of();
                                prepare(p, direction, rotation.y(), rotation.x(), stepActions);
                                if (node.impulsePending) p.certainVelocity = null;
                                if (beforeBreak)
                                    p.session
                                            .world()
                                            .withLayerZeroQueries(
                                                    terrainBefore,
                                                    () -> trial.run(tick, null, node.hidden != 0));
                                else
                                    trial.run(
                                            tick,
                                            node.hidden == 0 ? collisions : null,
                                            node.hidden != 0);
                                if (MovePlayerSendPolicy.wouldSend(
                                        MovePlayerSendPolicy.spatialPosition(p),
                                        lastSent,
                                        p.velocity,
                                        rotation,
                                        lastRotation)) continue;
                                if (viable != null && !viable.contains(direction))
                                    viable.add(direction);
                                var edge =
                                        node.impulsePending
                                                ? null
                                                : new Edge(
                                                        state,
                                                        node.hidden == 0 ? collisions : null,
                                                        direction,
                                                        stepActions,
                                                        beforeBreak);
                                var next =
                                        new Node(
                                                PredictionState.capture(p),
                                                node.hidden + 1,
                                                null,
                                                residual(p),
                                                beforeBreak,
                                                node.seed,
                                                node.impulsePending,
                                                edge,
                                                p.position.clone(),
                                                p.velocity.clone());
                                addDistinct(nextLayer, next);
                            }
                        }
                    }
                if (viable != null) hiddenChoices.put(node.seed, List.copyOf(viable));
            }
            if (best.error == 0
                    && (!retainVelocities
                            || distinguishableEnds(ends)
                            || layer.getFirst().hidden >= Math.max(2, best.hidden + 1))) break;


            layer = diverseLayer(nextLayer, Math.min(4, MAX_EXPANDED_STATES - expanded));
            limited |= layer.size() < nextLayer.size();
        }
        limited |= !layer.isEmpty() && best.error != 0;




        var durationBudget = new HiddenRotationPrediction.Budget(96);
        if (mayHide && retainVelocities && externalImpulse == null && p.uncertainVelocity == null) {
            var roots = new ArrayList<>(pending);
            final int selectedSeed = best.seed;
            roots.sort(Comparator.comparingInt(n -> n.seed == selectedSeed ? 0 : 1));
            for (var root : roots) {
                var choices = observedChoices.get(root.seed);
                Vec3 held =
                        choices.stream()
                                .filter(d -> d.horizontalLengthSquared() != 0)
                                .findFirst()
                                .orElse(null);
                if (held == null) continue;
                var finals = new ArrayList<>(List.of(held, Vec3.ZERO));
                finals.sort(Comparator.comparingInt(d -> sameVector(d, held) ? 1 : 0));
                Trial hiddenTrial =
                        !root.beforeBreak
                                ? trial
                                : (frame, saved, continuation) ->
                                        p.session
                                                .world()
                                                .withLayerZeroQueries(
                                                        terrainBefore,
                                                        () -> trial.run(frame, null, continuation));
                for (int steps = 1; steps <= MAX_HIDDEN_STEPS && !durationBudget.limited; steps++) {
                    for (var finalDirection : finals) {
                        var fitted =
                                HiddenRotationPrediction.refine(
                                        p,
                                        tick,
                                        root.state,
                                        root.replay,
                                        false,
                                        held,
                                        finalDirection,
                                        lastSent,
                                        lastRotation,
                                        observedRotation,
                                        hiddenActions,
                                        observedActions,
                                        hiddenTrial,
                                        trial,
                                        durationBudget,
                                        steps);
                        if (fitted == null) continue;
                        if (fitted.error() < best.error)
                            best = new Result(fitted.error(), fitted.observed(), steps, root.seed);
                        if (fitted.error() == 0) {
                            fitted.observed().restore(p);
                            rememberEnd(p, ends, jumping);
                        }
                    }
                }
                if (durationBudget.limited) break;
            }
        }
        limited |= durationBudget.limited;





        var endBudget = new HiddenRotationPrediction.Budget(96);
        if (retainVelocities
                && best.hidden > 0
                && externalImpulse == null
                && p.uncertainVelocity == null) {
            var roots = new ArrayList<>(pending);
            final int selectedSeed = best.seed;
            roots.sort(Comparator.comparingInt(n -> n.seed == selectedSeed ? 0 : 1));
            for (var root : roots) {
                var choices = observedChoices.get(root.seed);
                Vec3 held =
                        choices.stream()
                                .filter(d -> d.horizontalLengthSquared() != 0)
                                .findFirst()
                                .orElse(null);
                if (held == null) continue;
                Trial hiddenTrial =
                        !root.beforeBreak
                                ? trial
                                : (frame, saved, continuation) ->
                                        p.session
                                                .world()
                                                .withLayerZeroQueries(
                                                        terrainBefore,
                                                        () -> trial.run(frame, null, continuation));
                for (var finalDirection : List.of(held, Vec3.ZERO)) {
                    var model =
                            HiddenRotationPrediction.heldModel(
                                    p,
                                    tick,
                                    root.state,
                                    root.replay,
                                    held,
                                    finalDirection,
                                    lastSent,
                                    lastRotation,
                                    observedRotation,
                                    hiddenActions,
                                    observedActions,
                                    hiddenTrial,
                                    trial,
                                    endBudget);
                    if (model == null) continue;
                    for (int steps = MAX_HIDDEN_STEPS; steps >= 1; steps /= 2) {
                        var fitted =
                                HiddenRotationPrediction.refineHeld(
                                        p,
                                        tick,
                                        root.state,
                                        root.replay,
                                        held,
                                        finalDirection,
                                        lastSent,
                                        lastRotation,
                                        observedRotation,
                                        hiddenActions,
                                        observedActions,
                                        hiddenTrial,
                                        trial,
                                        endBudget,
                                        steps,
                                        model);
                        if (fitted == null) continue;
                        if (fitted.error() < best.error)
                            best = new Result(fitted.error(), fitted.observed(), steps, root.seed);
                        if (fitted.error() == 0) {
                            fitted.observed().restore(p);
                            rememberEnd(p, ends, jumping);
                        }
                    }
                    if (endBudget.limited) break;
                }
                if (endBudget.limited) break;
            }
        }
        limited |= endBudget.limited;



        var transitionBudget = new HiddenRotationPrediction.Budget(MAX_TRANSITION_TRIALS);
        if (retainVelocities
                && terrainBefore.isEmpty()
                && externalImpulse == null
                && p.uncertainVelocity == null) {
            var roots = new ArrayList<>(pending);
            roots.addAll(discreteSeeds);
            final int selectedSeed = best.seed;
            roots.sort(Comparator.comparingInt(n -> n.seed == selectedSeed ? 0 : 1));
            for (var root : roots) {
                var candidate =
                        HiddenInputTransitions.search(
                                p,
                                tick,
                                root.state,
                                root.replay,
                                lastSent,
                                lastRotation,
                                observedRotation,
                                hiddenActions,
                                observedActions,
                                trial,
                                transitionBudget,
                                () -> rememberEnd(p, ends, jumping));
                if (candidate != null && candidate.error() < best.error)
                    best = new Result(candidate.error(), candidate.state(), candidate.hidden(), root.seed);
                if (transitionBudget.limited) break;
            }
        }
        limited |= transitionBudget.limited;



        best.state.restore(p);


        p.inputData = actions;
        p.missingInputResidual = best.error;
        p.omittedMovementTicks = best.hidden;
        p.omittedVelocityFrame = null;
        if (retainVelocities && best.error == 0 && retainableEnd(p, jumping)) {
            var compatible = new ArrayList<OmittedEndState>();
            compatible.add(endState(p));
            for (var end : ends)
                if (sameBox(end.box, p.boundingBox)
                        && sameVector(end.position, p.position)
                        && compatible.stream()
                                .noneMatch(e -> EndVelocityUncertainty.sameState(e, end.state))
                        && compatible.size() < MAX_END_VELOCITIES) compatible.add(end.state);
            if (compatible.size() > 1)
                p.omittedVelocityFrame =
                        new OmittedVelocityFrame(
                                tick,
                                p.session.world().getBlockBreakEpoch(),
                                p.position,
                                p.boundingBox,
                                p.velocity,
                                compatible);
        }
        int retained =
                p.omittedVelocityFrame == null ? 0 : p.omittedVelocityFrame.candidates().size();
        if (p.livePlayer.worldDiagnostics() != null
                && (best.hidden != 0 || limited || retained > 1 || seedCount > 1))
            p.livePlayer
                    .worldDiagnostics()
                    .event(
                            "move_player_hidden_prediction",
                            ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                    "inputTick",
                                    tick,
                                    "hiddenTicks",
                                    best.hidden,
                                    "residual",
                                    best.error,
                                    "searchLimited",
                                    limited,
                                    "expandedStates",
                                    expanded,
                                    "rotationTrials",
                                    rotationBudget.trials + durationBudget.trials,
                                    "endVelocityTrials",
                                    endBudget.trials,
                                    "velocityRangeTrials",
                                    velocityBudget.trials,
                                    "inputTransitionTrials",
                                    transitionBudget.trials,
                                    "velocitySeeds",
                                    seedCount,
                                    "selectedVelocitySeed",
                                    best.seed,
                                    "retainedEndVelocities",
                                    retained));
    }

    private static boolean ordinaryGround(PlayerSimulation p) {
        if (!p.onGround
                || !p.verticalCollision
                || p.velocity.y != -.0784F
                || p.vehicleData != null
                || p.livePlayer.isMovementExempted()
                || p.usingItem.hasPredictionItemSlowdown()
                || p.flags.isFlying()
                || p.flags.has("GLIDING")
                || p.flags.has("SWIMMING")
                || p.fluidPrediction.wasInWater
                || p.fluidPrediction.waterTravel
                || p.fluidPrediction.headInWater
                || p.isInLava()
                || p.stuckSpeedMultiplier.lengthSquared() != 0
                || p.bounceGravityCorrection != null
                || p.thisTickSpinAttack
                || p.dirtyRiptide
                || ac.navro.anticheat.prediction.block.ClimbableBlockPhysics.isClimbing(p))
            return false;
        int floor =
                p.compensatedWorld
                        .getBlockState(p.getBlockPosBelowThatAffectsMyMovement(), 0)
                        .nativeId();
        return floor == 1 || floor == 2 || floor == 3;
    }

    private static boolean validPreviousVelocities(PlayerSimulation p) {
        var frame = p.omittedVelocityFrame;
        return frame != null
                && frame.tick() == p.tick - 1
                && frame.epoch() == p.session.world().getBlockBreakEpoch()
                && p.certainVelocity == null
                && p.uncertainVelocity == null
                && sameVector(frame.position(), p.position)
                && sameBox(frame.box(), p.boundingBox)
                && sameVector(frame.selected(), p.velocity)
                && p.collisionPhysics.snapshot().inputTick() == frame.tick();
    }

    private static boolean sameVector(Vec3 a, Vec3 b) {
        return a.x == b.x && a.y == b.y && a.z == b.z;
    }

    private static boolean touchingWall(PlayerSimulation p) {
        var box = p.boundingBox;


        var query =
                new ac.navro.anticheat.util.math.Box(
                        Math.nextDown(box.minX),
                        Math.nextUp(box.minY),
                        Math.nextDown(box.minZ),
                        Math.nextUp(box.maxX),
                        Math.nextDown(box.maxY),
                        Math.nextUp(box.maxZ));
        return p.session.collisionWorld().movementEntries(query).stream()
                .anyMatch(entry -> entry.shape().intersects(query));
    }

    private static boolean sameBox(
            ac.navro.anticheat.util.math.Box a, ac.navro.anticheat.util.math.Box b) {
        return a.minX == b.minX
                && a.minY == b.minY
                && a.minZ == b.minZ
                && a.maxX == b.maxX
                && a.maxY == b.maxY
                && a.maxZ == b.maxZ;
    }

    private static OmittedEndState endState(PlayerSimulation p) {
        return new OmittedEndState(
                p.velocity,
                p.afterCollision,
                p.horizontalCollision,
                p.verticalCollision,
                p.onGround,
                p.collisionPhysics.runtimeSnapshot());
    }

    private static boolean retainableEnd(PlayerSimulation p, boolean takingOff) {
        return ordinaryGround(p)
                || takingOff
                        && !p.onGround
                        && !p.verticalCollision
                        && p.velocity.y == (.42F - .08F) * .98F
                        && !p.fluidPrediction.waterTravel
                        && !p.isInLava()
                        && !p.flags.isFlying()
                        && !p.flags.has("GLIDING")
                        && !p.flags.has("SWIMMING");
    }

    private static void rememberEnd(PlayerSimulation p, List<End> ends, boolean takingOff) {
        if (!retainableEnd(p, takingOff)) return;
        var state = endState(p);
        if (ends.stream().noneMatch(e -> EndVelocityUncertainty.sameState(e.state, state))) {
            ends.add(new End(p.position.clone(), p.boundingBox.clone(), state));
            if (ends.size() > MAX_END_VELOCITIES) {


                var pool = new ArrayList<>(ends);
                ends.clear();
                ends.add(pool.removeFirst());
                while (ends.size() < MAX_END_VELOCITIES) {
                    var farthest =
                            pool.stream()
                                    .max(
                                            Comparator.<End>comparingInt(
                                                            candidate ->
                                                                    ends.stream()
                                                                                    .noneMatch(
                                                                                            saved ->
                                                                                                    EndVelocityUncertainty
                                                                                                            .samePhase(
                                                                                                                    saved.state,
                                                                                                                    candidate
                                                                                                                            .state))
                                                                            ? 1
                                                                            : 0)
                                                    .thenComparingDouble(
                                                            candidate ->
                                                                    ends.stream()
                                                                            .mapToDouble(
                                                                                    saved ->
                                                                                            candidate
                                                                                                    .state
                                                                                                    .velocity()
                                                                                                    .squaredDistanceTo(
                                                                                                            saved
                                                                                                                    .state
                                                                                                                    .velocity()))
                                                                            .min()
                                                                            .orElse(0)))
                                    .orElseThrow();
                    ends.add(farthest);
                    pool.remove(farthest);
                }
            }
        }
    }

    private static boolean distinguishableEnds(List<End> ends) {
        for (int i = 0; i < ends.size(); i++)
            for (int j = i + 1; j < ends.size(); j++) {
                End a = ends.get(i), b = ends.get(j);
                if (!sameVector(a.position, b.position) || !sameBox(a.box, b.box)) continue;
                Vec3 v = a.state.velocity(), w = b.state.velocity();



                if (Math.abs(v.x - w.x) > Math.ulp(a.position.x)
                        || Math.abs(v.z - w.z) > Math.ulp(a.position.z)) return true;
            }
        return false;
    }

    private record End(
            Vec3 position, ac.navro.anticheat.util.math.Box box, OmittedEndState state) {}

    private static float residual(PlayerSimulation p) {
        float error = p.inputPositionResidual(p.position).length();
        return Float.isFinite(error) ? error : Float.POSITIVE_INFINITY;
    }

    private static void addDistinct(List<Node> states, Node next) {

        for (Node state : states)
            if (state.seed == next.seed
                    && state.beforeBreak == next.beforeBreak
                    && state.impulsePending == next.impulsePending
                    && state.edge != null
                    && next.edge != null
                    && state.edge.start == next.edge.start
                    && sameVector(state.edge.direction, next.edge.direction)
                    && sameVector(state.position, next.position)
                    && sameVector(state.velocity, next.velocity)) return;
        states.add(next);
    }

    private static ArrayList<Node> diverseLayer(List<Node> states, int maximum) {
        var selected = new ArrayList<Node>();
        if (maximum <= 0 || states.isEmpty()) return selected;
        var pool = new ArrayList<>(states);
        selected.add(pool.stream().min(Comparator.comparingDouble(Node::residual)).orElseThrow());
        pool.remove(selected.getFirst());
        while (!pool.isEmpty() && selected.size() < maximum) {
            var next =
                    pool.stream()
                            .max(
                                    Comparator.comparingDouble(
                                            candidate ->
                                                    selected.stream()
                                                            .mapToDouble(
                                                                    saved ->
                                                                            candidate.position
                                                                                            .squaredDistanceTo(
                                                                                                    saved.position)
                                                                                    + candidate
                                                                                            .velocity
                                                                                            .squaredDistanceTo(
                                                                                                    saved.velocity))
                                                            .min()
                                                            .orElse(0)))
                            .orElseThrow();
            selected.add(next);
            pool.remove(next);
        }
        return selected;
    }

    static void prepare(
            PlayerSimulation p,
            Vec3 direction,
            float yaw,
            float pitch,
            Set<PlayerAuthInputData> actions) {
        p.input = direction.clone();
        p.livePlayer.acceptPredictionInput(direction);
        p.yaw = yaw;
        p.pitch = pitch;
        p.inputData = actions;
    }

    private record DirectionError(Vec3 direction, float error) {}

    private record Edge(
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            Vec3 direction,
            Set<PlayerAuthInputData> actions,
            boolean beforeBreak) {}

    private record Node(
            PredictionState state,
            int hidden,
            CollisionPhysicsState.Snapshot replay,
            float residual,
            boolean beforeBreak,
            int seed,
            boolean impulsePending,
            Edge edge,
            Vec3 position,
            Vec3 velocity) {}

    private record Result(float error, PredictionState state, int hidden, int seed) {}
}
