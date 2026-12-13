package ac.navro.anticheat.data;

import java.util.Locale;
import java.util.Set;

public class ItemUseTracker<I> {
    public static final int USING_ITEM = -1;
    public static final int ACTION_FLAG = 4;


    public interface Context<I> {
        I airItem();
        String identifier(I item);
        boolean sameDefinition(I predicted, I claimed);
        boolean isNull(I item);
        int nativeItemId(I item);
        boolean canRelease(I item);
        int useDuration(I item);
        boolean hasUseDurationComponent(I item);
        Object foodByRelative(I item);
        I cloneItem(I item);
        long playerTick();
        boolean serverUsingItem();

        default float predictionItemMovementFactor() { return 0.122499995F; }

        default boolean transactionDrivenUse() { return false; }

        default boolean acknowledgedItemUse() { return false; }

        default boolean authInputUseRestart() { return false; }
        default int crossbowChargeDuration(I item) { return 25; }
        default boolean continuesUseAfterConsumption(I item) { return false; }
        default I itemAfterConsumption(I item) { return item; }
        boolean hasFlag(int flag);
        void setFlag(int flag, boolean value);
        Set<Integer> cloneFlags();
        int sinceTridentUse();
        void sinceTridentUse(int value);
        void stage(String name, Object... details);
        void event(String name, Object... details);
        default boolean identifierEquals(I item, String expected) {
            final String identifier = identifier(item);
            return identifier != null && identifier.equalsIgnoreCase(expected);
        }
    }
    private static final Set<String> SPEARS = Set.of(
            "minecraft:wooden_spear", "minecraft:stone_spear", "minecraft:iron_spear",
            "minecraft:golden_spear", "minecraft:diamond_spear", "minecraft:netherite_spear"
    );

    private final Context<I> context;
    private final I airItem;

    private I usedItem;
    private int javaItemId = -1;
    private DirtyUsing dirtyUsing = DirtyUsing.NONE;
    private int useDuration;
    private boolean useButtonLatched;
    private boolean buttonReleasePending;






    private int pendingMetadataFalsePackets;
    private long lastMetadataTrueSentPlayerTick = Long.MIN_VALUE;
    private long lastMetadataFalseAckPlayerTick = Long.MIN_VALUE;

    private long metadataRevision;
    private long lastMetadataStopRevision;


    private Boolean lastAcknowledgedMetadataUsing;
    private boolean awaitingMetadataStartConfirmation;
    private boolean predictionUsingItem;
    private boolean predictionAction;
    private long predictionInputTick = Long.MIN_VALUE;


    private float predictionItemSlowdownFactor = 1F;
    private final ItemUseConfirmation confirmation = new ItemUseConfirmation();
    private boolean useFromTransaction;
    private long lastUseStateChangeTick = Long.MIN_VALUE;
    private long acceptedInputCount;
    private long useStartInputCount = -1;
    private long pendingConsumeClickTick = -1;
    private ReleasedUse<I> releasedUse;

    public ItemUseTracker(final Context<I> context) {
        this.context = context;
        this.airItem = context.airItem();
        this.usedItem = this.airItem;
    }

    public enum DirtyUsing {
        METADATA, INVENTORY_TRANSACTION, NONE
    }

    public boolean isUsingSpear() {
        final String identifier = context.identifier(this.usedItem);
        return identifier != null && SPEARS.contains(identifier.toLowerCase(Locale.ROOT));
    }

    public void preTick() {
        if (context.acknowledgedItemUse()) {
            ++this.acceptedInputCount;
            if (context.hasFlag(USING_ITEM) && this.useStartInputCount < 0) {
                this.useStartInputCount = this.acceptedInputCount;
            } else if (!context.hasFlag(USING_ITEM)) {
                this.useStartInputCount = -1;
            }
        }
        if (!context.hasFlag(USING_ITEM)) {
            return;
        }

        final Object food = context.foodByRelative(this.usedItem);
        if (food != null) {

        }

        if (this.javaItemId == 455) {
            context.sinceTridentUse(context.sinceTridentUse() + 1);
        }
    }

    public void postTick() {
        if (!context.hasFlag(USING_ITEM)) {




            if (!context.acknowledgedItemUse()
                    && (this.dirtyUsing == DirtyUsing.INVENTORY_TRANSACTION
                    || this.awaitingMetadataStartConfirmation)) {
                return;
            }
            if (this.usedItem != this.airItem || this.javaItemId != -1) {

                this.releaseState(false);
            }
            return;
        }

        if (this.usedItem == this.airItem || this.javaItemId == -1) {

            this.releaseState(false);
            return;
        }




    }

    public void onMetadataUseStateChanged(final boolean oldUsing, final boolean newUsing) {
        if (context.transactionDrivenUse() || context.acknowledgedItemUse()) return;
        context.stage("USE_METADATA_STATE_BEGIN", "oldUsing", oldUsing, "newUsing", newUsing);
        if (newUsing) {
            this.awaitingMetadataStartConfirmation = false;
        } else if (context.serverUsingItem()
                && this.usedItem != this.airItem && this.javaItemId != -1) {



            this.awaitingMetadataStartConfirmation = true;
            this.dirtyUsing = DirtyUsing.INVENTORY_TRANSACTION;
        }

        context.stage("USE_METADATA_STATE_END", "oldUsing", oldUsing, "newUsing", newUsing);
        if (oldUsing == newUsing) {
            return;
        }

    }

    public void onMovementMetadataSent(final boolean using) {
        ++this.metadataRevision;
        if (!using) this.lastMetadataStopRevision = this.metadataRevision;
        context.stage("USE_METADATA_SENT_BEGIN", "using", using,
                "lastMetadataTrueSentPlayerTick", this.lastMetadataTrueSentPlayerTick);
        if (using) {
            this.lastMetadataTrueSentPlayerTick = context.playerTick();
            context.stage("USE_METADATA_SENT_END", "using", using,
                    "lastMetadataTrueSentPlayerTick", this.lastMetadataTrueSentPlayerTick);
            return;
        }

        this.pendingMetadataFalsePackets++;




        context.stage("USE_METADATA_SENT_END", "using", using,
                "lastMetadataTrueSentPlayerTick", this.lastMetadataTrueSentPlayerTick);
    }

    public void onMovementMetadataAcknowledged(final boolean using) {
        context.stage("USE_METADATA_ACK_BEGIN", "using", using);
        this.lastAcknowledgedMetadataUsing = using;
        if (context.transactionDrivenUse()) {
            if (!using && this.pendingMetadataFalsePackets > 0) this.pendingMetadataFalsePackets--;
            return;
        }
        if (using) {
            this.awaitingMetadataStartConfirmation = false;
            context.stage("USE_METADATA_ACK_END", "using", using);
            return;
        }

        if (this.pendingMetadataFalsePackets > 0) {
            this.pendingMetadataFalsePackets--;
        }
        this.lastMetadataFalseAckPlayerTick = context.playerTick();

        if (context.serverUsingItem()
                && this.usedItem != this.airItem && this.javaItemId != -1) {
            this.awaitingMetadataStartConfirmation = true;
            this.dirtyUsing = DirtyUsing.INVENTORY_TRANSACTION;
        } else {
            this.awaitingMetadataStartConfirmation = false;
        }
        context.stage("USE_METADATA_ACK_END", "using", using);
    }

    public boolean usesAcknowledgedItemUse() {
        return context.acknowledgedItemUse();
    }

    public ItemUseConfirmation.Metadata onMovementMetadataSent(boolean using, boolean wasUsing) {
        var ack = new ItemUseConfirmation.Metadata(using, context.playerTick());
        this.onMovementMetadataSent(using);
        if (context.acknowledgedItemUse() && this.useFromTransaction) {
            if (!using && this.confirmation.isAwaitingReleaseStop()) {


                this.lastUseStateChangeTick = context.playerTick();
            }
            this.confirmation.sent(ack, wasUsing, this.pendingConsumeClickTick >= 0);
        }
        return ack;
    }

    public void onMovementMetadataAcknowledged(ItemUseConfirmation.Metadata ack) {
        if (!context.acknowledgedItemUse()) {
            this.onMovementMetadataAcknowledged(ack.using());
            return;
        }
        this.lastAcknowledgedMetadataUsing = ack.using();
        if (!ack.using()) {
            if (this.pendingMetadataFalsePackets > 0) --this.pendingMetadataFalsePackets;
            this.lastMetadataFalseAckPlayerTick = context.playerTick();
        }
        this.confirmation.acknowledged(ack);
    }

    public boolean preservePredictedUse(long sentTick, boolean metadataUsing) {
        return this.useFromTransaction && (this.lastUseStateChangeTick >= sentTick
                || !metadataUsing && this.confirmation.hasPending());
    }

    public boolean isSlowdownConfirmed() {
        return this.confirmation.isConfirmed();
    }

    public boolean hasPendingUseConfirmation() {
        return this.confirmation.hasPending();
    }

    public long getElapsedUseTicks() {
        return this.useStartInputCount < 0 ? 0 : this.acceptedInputCount - this.useStartInputCount + 1;
    }

    private boolean isConsumable() {
        return this.usedItem != this.airItem && !context.identifierEquals(this.usedItem, "minecraft:shield")
                && (context.foodByRelative(this.usedItem) != null || this.javaItemId == 373
                    || context.identifierEquals(this.usedItem, "minecraft:milk_bucket")
                    || context.identifierEquals(this.usedItem, "minecraft:honey_bottle")
                    || context.identifierEquals(this.usedItem, "minecraft:ominous_bottle"));
    }

    public boolean isPastConsumeDuration() {
        if (!context.hasFlag(USING_ITEM) || !this.isConsumable()) return false;
        int duration = context.identifierEquals(this.usedItem, "minecraft:dried_kelp") ? 16
                : context.identifierEquals(this.usedItem, "minecraft:honey_bottle") ? 40 : 32;
        return this.getElapsedUseTicks() >= duration;
    }

    public boolean hasReachedUseDuration() {
        return this.isPastConsumeDuration() || this.javaItemId == 471
                && this.useStartInputCount >= 0
                && this.getElapsedUseTicks() > context.crossbowChargeDuration(this.usedItem);
    }


    public boolean tryMarkConsumeClick(I heldItem) {
        if (!context.acknowledgedItemUse() || !this.isPastConsumeDuration()
                || !context.sameDefinition(heldItem, this.usedItem)) return false;
        if (this.pendingConsumeClickTick < 0) this.confirmation.continuingConsume();
        this.pendingConsumeClickTick = context.playerTick();
        return true;
    }

    public void resolvePendingConsumeClick(boolean started, I heldItem) {
        if (this.pendingConsumeClickTick < 0) return;
        if (started && context.playerTick() == this.pendingConsumeClickTick + 1
                && !context.isNull(heldItem) && context.sameDefinition(heldItem, this.usedItem)) {
            this.usedItem = heldItem;
            this.useStartInputCount = -1;
            this.pendingConsumeClickTick = -1;
            this.lastUseStateChangeTick = context.playerTick();
            context.setFlag(USING_ITEM, true);
            context.setFlag(ACTION_FLAG, true);
        } else {
            this.releaseState(true);
        }
    }


    public float movementFactor(float clientLength, float processedInputLength) {
        boolean forced = context.hasFlag(USING_ITEM) && !this.isUsingSpear()
                && this.isSlowdownConfirmed() && !this.hasReachedUseDuration();
        boolean unverified = context.hasFlag(USING_ITEM) && this.usedItem == this.airItem;
        boolean slow = forced;
        if ((unverified || !forced) && processedInputLength > 1.0E-4F) {
            slow = clientLength * .98F < processedInputLength * .5F;
        }
        return slow ? context.predictionItemMovementFactor() : 1F;
    }

    public void snapshotMovementFactor(float factor) {
        this.predictionItemSlowdownFactor = factor;
        this.predictionUsingItem = factor != 1F;
    }

    public void snapshotPredictionUseState() {
        context.stage("USE_PREDICTION_SNAPSHOT_BEGIN");
        if (context.transactionDrivenUse()) {

            boolean using = this.useButtonLatched && this.usedItem != this.airItem
                    && this.javaItemId != -1 && !context.isNull(this.usedItem);
            this.awaitingMetadataStartConfirmation = false;
            context.setFlag(USING_ITEM, using);
            context.setFlag(ACTION_FLAG, using);
        }
        this.predictionAction = context.hasFlag(ACTION_FLAG);
        this.predictionInputTick = context.playerTick();
        this.predictionUsingItem = context.hasFlag(USING_ITEM)
                && !this.awaitingMetadataStartConfirmation;
        this.predictionItemSlowdownFactor = this.predictionUsingItem && !this.isUsingSpear()
                ? context.predictionItemMovementFactor() : 1F;
        context.stage("USE_PREDICTION_SNAPSHOT_END");
    }


    public Set<Integer> snapshotPredictionFlags(final long inputTick) {
        final Set<Integer> flags = context.cloneFlags();
        if (this.predictionInputTick == inputTick) {
            if (this.predictionAction) flags.add(ACTION_FLAG);
            else flags.remove(ACTION_FLAG);
        }
        return flags;
    }


    public void applyPredictedUseStart() {
        final boolean using = !this.awaitingMetadataStartConfirmation;
        context.setFlag(USING_ITEM, using);
        if (using) {
            context.setFlag(ACTION_FLAG, true);
        }
    }

    public void release() {
        context.event("USE_RELEASE_BEGIN");
        var restart = this.releasedUse;
        if (context.acknowledgedItemUse() && context.authInputUseRestart()
                && this.usedItem != this.airItem && this.javaItemId != -1
                && !context.isNull(this.usedItem) && context.canRelease(this.usedItem)) {
            restart = new ReleasedUse<>(copy(this.usedItem), this.metadataRevision);
        }
        this.buttonReleasePending = this.useButtonLatched;
        this.releaseState(false);
        this.releasedUse = restart;
        context.event("USE_RELEASE_END");
    }


    public boolean restartReleasedUse(final I heldItem) {
        if (!context.acknowledgedItemUse() || !context.authInputUseRestart()
                || context.hasFlag(USING_ITEM) || this.releasedUse == null) return false;
        var released = this.releasedUse;
        if (heldItem == null || context.isNull(heldItem)
                || !context.sameDefinition(heldItem, released.item()) || !context.canRelease(heldItem)) {
            this.releasedUse = null;
            return false;
        }
        this.use(heldItem, context.nativeItemId(heldItem), false);
        boolean stopped = this.lastMetadataStopRevision > released.metadataRevision();
        this.confirmation.restartAfterRelease(stopped);
        context.event("USE_RESTARTED_FROM_AUTH_INPUT", "serverStopObserved", stopped);
        return true;
    }

    public void completeUse() {


        if (context.transactionDrivenUse() && this.useButtonLatched
                && context.serverUsingItem() && context.continuesUseAfterConsumption(this.usedItem)) {
            this.usedItem = context.itemAfterConsumption(this.usedItem);
            return;
        }
        this.release();
    }

    public void finishAuthInput(final boolean startUsingItemPresent) {
        context.stage("USE_FINISH_AUTH_INPUT", "startUsingItemPresent", startUsingItemPresent);
        if (!this.buttonReleasePending) {
            return;
        }

        this.buttonReleasePending = false;
        if (startUsingItemPresent) {

            return;
        }

        this.useButtonLatched = false;

    }

    private void releaseState(final boolean clearButtonLatch) {
        context.event("USE_CLEAR_STATE_BEGIN", "clearButtonLatch", clearButtonLatch);

        this.usedItem = this.airItem;
        this.releasedUse = null;
        this.javaItemId = -1;
        this.dirtyUsing = DirtyUsing.NONE;
        this.awaitingMetadataStartConfirmation = false;
        if (context.acknowledgedItemUse()) {
            this.useFromTransaction = false;
            this.lastUseStateChangeTick = context.playerTick();
            this.useStartInputCount = -1;
            this.pendingConsumeClickTick = -1;
            this.confirmation.reset();
        }


        if (clearButtonLatch || context.transactionDrivenUse() || context.acknowledgedItemUse()) {
            this.useButtonLatched = false;
            this.buttonReleasePending = false;
        }
        context.sinceTridentUse(0);
        context.setFlag(USING_ITEM, false);
        context.setFlag(ACTION_FLAG, false);
        context.event("USE_CLEAR_STATE_END", "clearButtonLatch", clearButtonLatch);

    }

    public boolean resumeLatchedUse(final I heldItem) {
        context.event("USE_RESUME_ATTEMPT");
        if (context.acknowledgedItemUse() || !this.useButtonLatched || heldItem == null || context.isNull(heldItem)
                || !canBeUse(heldItem, context.nativeItemId(heldItem))) {
            return false;
        }

        this.usedItem = heldItem;
        this.javaItemId = context.nativeItemId(heldItem);
        this.dirtyUsing = DirtyUsing.NONE;
        this.buttonReleasePending = false;
        context.sinceTridentUse(0);




        if (!context.hasFlag(USING_ITEM) && !context.transactionDrivenUse()
                && this.hasUnreplacedStopInCurrentInput()) {
            this.awaitingMetadataStartConfirmation = true;
        }
        if (!this.awaitingMetadataStartConfirmation) {
            this.applyPredictedUseStart();
        }

        context.event("USE_RESUMED");
        return true;
    }

    public Snapshot<I> snapshot() {
        return new Snapshot<>(copy(this.usedItem), this.javaItemId, this.dirtyUsing,
                this.useDuration, this.useButtonLatched, this.buttonReleasePending,
                this.awaitingMetadataStartConfirmation, this.predictionUsingItem,
                this.predictionAction, this.predictionInputTick,
                this.predictionItemSlowdownFactor,
                context.sinceTridentUse(), new ClientUseState<>(this.useFromTransaction,
                        this.lastUseStateChangeTick, this.acceptedInputCount,
                        this.useStartInputCount, this.pendingConsumeClickTick,
                        this.releasedUse == null ? null : new ReleasedUse<>(
                                copy(this.releasedUse.item()), this.releasedUse.metadataRevision())));
    }

    public void restore(final Snapshot<I> snapshot) {
        if (snapshot == null) {
            return;
        }
        context.stage("USE_RESTORE_BEGIN", "restoredPredictionUsingItem", snapshot.predictionUsingItem(),
                "restoredJavaItemId", snapshot.javaItemId(), "restoredAwaitingMetadata", snapshot.awaitingMetadataStartConfirmation());
        this.usedItem = copy(snapshot.usedItem());
        this.javaItemId = snapshot.javaItemId();
        this.dirtyUsing = snapshot.dirtyUsing();
        this.useDuration = snapshot.useDuration();
        this.useButtonLatched = snapshot.useButtonLatched();
        this.buttonReleasePending = snapshot.buttonReleasePending();
        this.awaitingMetadataStartConfirmation = snapshot.awaitingMetadataStartConfirmation();
        this.predictionUsingItem = snapshot.predictionUsingItem();
        this.predictionAction = snapshot.predictionAction();
        this.predictionInputTick = snapshot.predictionInputTick();
        this.predictionItemSlowdownFactor = snapshot.predictionItemSlowdownFactor();
        var state = snapshot.clientUseState();
        if (state != null) {
            this.useFromTransaction = state.fromTransaction();
            this.lastUseStateChangeTick = state.stateChangeTick();
            this.acceptedInputCount = state.inputCount();
            this.useStartInputCount = state.startInputCount();
            this.pendingConsumeClickTick = state.consumeClickTick();
            this.releasedUse = state.releasedUse() == null ? null : new ReleasedUse<>(
                    copy(state.releasedUse().item()), state.releasedUse().metadataRevision());
        } else {
            this.releasedUse = null;
        }
        context.sinceTridentUse(snapshot.sinceTridentUse());
        context.stage("USE_RESTORE_END");
    }

    private I copy(final I item) {
        return item == null || context.isNull(item) ? this.airItem : context.cloneItem(item);
    }

    public record Snapshot<I>(I usedItem, int javaItemId, DirtyUsing dirtyUsing,
                           int useDuration, boolean useButtonLatched,
                           boolean buttonReleasePending,
                           boolean awaitingMetadataStartConfirmation,
                           boolean predictionUsingItem,
                           boolean predictionAction,
                           long predictionInputTick,
                           float predictionItemSlowdownFactor,
                           int sinceTridentUse, ClientUseState<I> clientUseState) {
    }

    public record ClientUseState<I>(boolean fromTransaction, long stateChangeTick,
                                 long inputCount, long startInputCount, long consumeClickTick,
                                 ReleasedUse<I> releasedUse) { }

    public record ReleasedUse<I>(I item, long metadataRevision) { }


    public void onHotbarSlotChanged(final I newHeldItem) {
        if (context.transactionDrivenUse()) {
            this.onHeldItemChanged(newHeldItem);
            return;
        }
        this.releaseState(false);
    }

    public void onHeldItemChanged(final I newHeldItem) {
        context.stage("USE_HELD_ITEM_CHANGED");
        if (this.releasedUse != null && (newHeldItem == null || context.isNull(newHeldItem)
                || !context.sameDefinition(newHeldItem, this.releasedUse.item()))) {
            this.releasedUse = null;
        }
        if ((!context.hasFlag(USING_ITEM) && !(context.transactionDrivenUse() && this.useButtonLatched))
                || this.usedItem == this.airItem
                || context.sameDefinition(newHeldItem, this.usedItem)
                    && !(context.transactionDrivenUse() && context.isNull(newHeldItem))) {
            return;
        }




        this.releaseState(false);
    }

    public void use(final I usedItem, int itemId, boolean skip) {
        context.event("USE_REQUEST", "itemId", itemId, "validatedStartEdge", skip);
        if (!canBeUse(usedItem, itemId) && !skip) {
            context.event("USE_REJECTED", "itemId", itemId);
            return;
        }

        if (context.acknowledgedItemUse()) {
            if (context.isNull(usedItem) || !canBeUse(usedItem, itemId)) return;
            this.releasedUse = null;
            this.confirmation.reset();
            this.useFromTransaction = true;
            this.lastUseStateChangeTick = context.playerTick();
            this.useStartInputCount = -1;
            this.pendingConsumeClickTick = -1;
            this.usedItem = usedItem;
            this.javaItemId = itemId;
            this.awaitingMetadataStartConfirmation = false;
            this.dirtyUsing = DirtyUsing.NONE;
            context.setFlag(USING_ITEM, true);
            context.setFlag(ACTION_FLAG, true);
            context.sinceTridentUse(0);
            return;
        }
        this.usedItem = usedItem;
        this.javaItemId = itemId;
        this.dirtyUsing = DirtyUsing.INVENTORY_TRANSACTION;
        if (!skip) {




            this.awaitingMetadataStartConfirmation =
                    this.hasUnreplacedStopInCurrentInput();
        }
        if (skip || context.transactionDrivenUse()) {


            this.useButtonLatched = true;
            this.buttonReleasePending = false;
            }
        if (context.transactionDrivenUse()) {
            this.awaitingMetadataStartConfirmation = false;
            this.applyPredictedUseStart();
            this.dirtyUsing = DirtyUsing.NONE;
        }
        context.sinceTridentUse(0);
        context.event("USE_REQUEST_APPLIED", "itemId", itemId, "validatedStartEdge", skip);

    }

    public Context<I> getPlayer() {
        return this.context;
    }

    public I getUsedItem() {
        return this.usedItem;
    }

    public void setUsedItem(final I usedItem) {
        this.usedItem = usedItem;
        context.stage("USE_SETTER", "setter", "setUsedItem");
    }

    public int getJavaItemId() {
        return this.javaItemId;
    }

    public void setJavaItemId(final int javaItemId) {
        this.javaItemId = javaItemId;
        context.stage("USE_SETTER", "setter", "setJavaItemId");
    }

    public DirtyUsing getDirtyUsing() {
        return this.dirtyUsing;
    }

    public void setDirtyUsing(final DirtyUsing dirtyUsing) {
        this.dirtyUsing = dirtyUsing;
        context.stage("USE_SETTER", "setter", "setDirtyUsing");
    }

    public int getUseDuration() {
        return this.useDuration;
    }

    public void setUseDuration(final int useDuration) {
        this.useDuration = useDuration;
        context.stage("USE_SETTER", "setter", "setUseDuration");
    }

    public boolean isUseButtonLatched() {
        return this.useButtonLatched;
    }

    public void setUseButtonLatched(final boolean useButtonLatched) {
        this.useButtonLatched = useButtonLatched;
        context.stage("USE_SETTER", "setter", "setUseButtonLatched");
    }

    public boolean isButtonReleasePending() {
        return this.buttonReleasePending;
    }

    public void setButtonReleasePending(final boolean buttonReleasePending) {
        this.buttonReleasePending = buttonReleasePending;
    }

    public boolean isAwaitingMetadataStartConfirmation() {
        return this.awaitingMetadataStartConfirmation;
    }

    public boolean isPredictionUsingItem() {
        return this.predictionUsingItem;
    }

    public boolean isPredictionAction() {
        return this.predictionAction;
    }

    public long getPredictionInputTick() {
        return this.predictionInputTick;
    }

    public float getPredictionItemSlowdownFactor() {
        return this.predictionItemSlowdownFactor;
    }

    public boolean hasPredictionItemSlowdown() {
        return this.predictionItemSlowdownFactor != 1F;
    }

    public int getPendingMetadataFalsePackets() {
        return this.pendingMetadataFalsePackets;
    }

    public long getLastMetadataFalseAckPlayerTick() {
        return this.lastMetadataFalseAckPlayerTick;
    }

    public Boolean getLastAcknowledgedMetadataUsing() {
        return this.lastAcknowledgedMetadataUsing;
    }

    private boolean hasUnreplacedStopInCurrentInput() {


        return this.lastMetadataFalseAckPlayerTick == context.playerTick()
                && Boolean.FALSE.equals(this.lastAcknowledgedMetadataUsing);
    }

    private boolean canBeUse(final I usedItem, int itemId) {
        if (context.hasUseDurationComponent(usedItem)) {
            return true;
        }




        if (context.canRelease(usedItem) || context.useDuration(usedItem) > 0) {
            return true;
        }

        return itemId == 261 || itemId == 471
                || itemId == 455 || itemId == 381
                || itemId == 772 || itemId == 373
                || context.identifierEquals(usedItem, "minecraft:ominous_bottle");
    }
}
