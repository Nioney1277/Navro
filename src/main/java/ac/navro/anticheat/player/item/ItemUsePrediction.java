package ac.navro.anticheat.player.item;

import static ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields;

import ac.navro.anticheat.data.ItemUseTracker;
import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.data.inventory.NativeItemDecoder;
import ac.navro.anticheat.data.inventory.NativePredictionItems;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.player.data.tracker.FlagTracker;
import ac.navro.anticheat.prediction.PredictionState;
import ac.navro.anticheat.util.ItemUtil;
import ac.navro.anticheat.util.diagnostics.ItemUseDiagnostics;
import java.util.*;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.packet.*;

public final class ItemUsePrediction
    implements ItemUseTracker.Context<ItemData>,
        FlagTracker.Context<ItemData>,
        ac.navro.anticheat.validator.inventory.ItemTransactionValidator.TransactionContext,
        ac.navro.anticheat.validator.inventory.ItemTransactionValidator.ClickAirContext<ItemData>,
        ac.navro.anticheat.validator.inventory.ItemTransactionValidator.ReleaseContext<ItemData> {
  private final PlayerSession session;
  private final ItemUseTracker<ItemData> tracker = new ItemUseTracker<>(this);
  private final ItemUseDiagnostics diagnostics;
  private final FlagTracker<ItemData> flags;
  private boolean serverUsing;
  private long heldInventoryRevision, useInventoryRevision;
  private int sinceTridentUse;

  public ItemUsePrediction(PlayerSession session) {
    this.session = session;
    this.diagnostics = new ItemUseDiagnostics(session, tracker);
    this.flags = session.player().trackedFlags();
  }

  public ItemUseTracker<ItemData> getItemUseTracker() {
    return tracker;
  }

  public void onHotbarSlotChanged(ItemData item) {
    if (ItemUseDiagnostics.enabled()) diagnostics.event("hotbar_change_before", "newItem", ItemUseDiagnostics.item(item));
    if (session.player().isPositionOnlyInput()) tracker.onHeldItemChanged(nativeItem(item));
    else tracker.onHotbarSlotChanged(nativeItem(item));
    if (ItemUseDiagnostics.enabled()) diagnostics.event("hotbar_change_after");
  }

  public ItemData airItem() {
    return ItemData.AIR;
  }

  private NativePredictionItems.Traits traits(ItemData item) {
    return NativePredictionItems.resolve(session.player().protocolVersion(), item);
  }

  public String identifier(ItemData item) {
    return ItemUtil.identifier(nativeItem(item));
  }

  public boolean sameDefinition(ItemData a, ItemData b) {
    return ItemUtil.sameDefinition(nativeItem(a), nativeItem(b));
  }

  public boolean isNull(ItemData item) {
    return item == null || item.getCount() <= 0 || traits(item).positiveNull();
  }

  public int nativeItemId(ItemData item) {
    return traits(item).nativeId();
  }

  public boolean canRelease(ItemData item) {
    return traits(item).canRelease();
  }

  public int useDuration(ItemData item) {
    var t = traits(item);
    rethrow(t.durationError());
    return t.duration();
  }

  public Object foodByRelative(ItemData item) {
    if (item == null) return null;
    var t = traits(item);
    rethrow(t.foodError());
    return t.food() ? Boolean.TRUE : null;
  }

  private static void rethrow(String error) {
    if (error.isEmpty()) return;
    int split = error.indexOf('\n');
    String type = error.substring(0, split), message = error.substring(split + 1);
    switch (type) {
      case "java.lang.IllegalArgumentException" -> throw new IllegalArgumentException(message);
      case "java.lang.NullPointerException" -> throw new NullPointerException(message);
      default -> throw new IllegalStateException(error);
    }
  }

  public ItemData cloneItem(ItemData item) {
    return ItemUtil.copy(item);
  }

  public long playerTick() {
    return session.player().tick();
  }

  public boolean serverUsingItem() {
    return serverUsing;
  }

  @Override
  public boolean transactionDrivenUse() {
    if (!ac.navro.proxy.network.protocol.BedrockProtocolCapabilities
        .usesTransactionBlockBreakPrediction(session.player().protocolVersion())) return false;
    var profile = session.backendProfile();
    return profile != null
        && (profile.authoritativeMovement()
                == org.cloudburstmc.protocol.bedrock.data.AuthoritativeMovementMode.CLIENT
            || profile.authoritativeMovement() == null
                && ac.navro.proxy.network.protocol.BedrockProtocolCapabilities
                    .hasImplicitClientAuthority(session.player().protocolVersion()));
  }

  @Override
  public boolean acknowledgedItemUse() {
    return session.player().protocolVersion() >= 428 && !session.player().isPositionOnlyInput();
  }

  @Override
  public boolean authInputUseRestart() {
    return session.backendType() == ac.navro.proxy.network.protocol.BackendType.NAVRO;
  }

  @Override
  public int crossbowChargeDuration(ItemData item) {
    return 25 - 5 * Math.max(0,
        ac.navro.anticheat.compensated.CompensatedInventory.getEnchantmentLevel(item, 35));
  }

  @Override
  public boolean continuesUseAfterConsumption(ItemData item) {
    var held = nativeItem(session.inventory().inventoryContainer.getHeldItemData());
    return item != null
        && item.getCount() > 1
        && !isNull(held)
        && sameDefinition(item, held)
        && foodByRelative(item) != null;
  }

  @Override
  public ItemData itemAfterConsumption(ItemData item) {
    return ItemUtil.copy(item).toBuilder().count(item.getCount() - 1).build();
  }

  @Override
  public float predictionItemMovementFactor() {
    int protocol = session.player().protocolVersion();
    if (protocol != 282 && protocol != 291 && protocol != 313 && protocol != 332 && protocol != 340)
      return ItemUseTracker.Context.super.predictionItemMovementFactor();



    return session.player().vehicleData == null ? .35F : 1F;
  }

  public boolean hasFlag(int flag) {
    return flags.has(flag);
  }

  public void setFlag(int flag, boolean value) {
    flags.set(flag, value);
  }

  public Set<Integer> cloneFlags() {
    return flags.cloneFlags();
  }

  public int sinceTridentUse() {
    return sinceTridentUse;
  }

  public void sinceTridentUse(int value) {
    sinceTridentUse = value;
  }

  public void stage(String name, Object... details) {}

  public void event(String name, Object... details) {
    if (ItemUseDiagnostics.enabled()) diagnostics.event(name, details);
  }


  public void traceClientPacket(BedrockPacket packet) {
    if (!ItemUseDiagnostics.enabled()) return;
    if (packet instanceof InventoryTransactionPacket transaction) {
      if (transaction.getTransactionType() != InventoryTransactionType.ITEM_USE
          && transaction.getTransactionType() != InventoryTransactionType.ITEM_RELEASE) return;
      diagnostics.event("client_transaction", "type", String.valueOf(transaction.getTransactionType()),
          "action", transaction.getActionType(), "claimedSlot", transaction.getHotbarSlot(),
          "claimedItem", ItemUseDiagnostics.item(transaction.getItemInHand()));
    } else if (packet instanceof PlayerActionPacket action) {
      String name = String.valueOf(action.getAction());
      if (name.contains("USE") || name.contains("SPRINT"))
        diagnostics.event("client_action", "action", name);
    } else if (packet instanceof MobEquipmentPacket equipment) {
      diagnostics.event("client_equipment", "runtimeId", equipment.getRuntimeEntityId(),
          "containerId", equipment.getContainerId(), "claimedSlot", equipment.getHotbarSlot(),
          "claimedItem", ItemUseDiagnostics.item(equipment.getItem()));
    }
  }

  public boolean hasUseDurationComponent(ItemData item) {
    if (item == null || item.getDefinition() == null) return false;
    NbtMap root = item.getDefinition().getComponentData();
    if (root == null) return false;
    Object data = root.get("components");
    if (!(data instanceof NbtMap components)) return false;
    if (components.containsKey("minecraft:use_duration")) return true;
    Object modifiers = components.get("minecraft:use_modifiers");
    if (modifiers instanceof NbtMap map && map.containsKey("use_duration")) return true;
    Object properties = components.get("item_properties");
    return properties instanceof NbtMap map && map.containsKey("use_duration");
  }

  private final Map<Integer, ItemData> serverInventory = new HashMap<>();
  private final Map<Integer, ItemData> serverArmor = new HashMap<>();
  private final Map<String, org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition>
      backendItems = new HashMap<>();
  private final Map<Integer, org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition>
      backendItemsById = new HashMap<>();

  public org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition backendItemDefinition(
      String name) {
    return backendItems.get(name);
  }

  private void registerBackendItem(
      org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition definition) {
    var previous = backendItemsById.put(definition.getRuntimeId(), definition);
    if (previous != null) backendItems.remove(previous.getIdentifier(), previous);
    backendItems.put(definition.getIdentifier(), definition);
  }

  private boolean serverGliding;

  public void observeInventory(BedrockPacket packet) {
    var before = serverInventory.get(session.inventory().heldItemSlot);
    if (packet instanceof StartGamePacket start && !start.getItemDefinitions().isEmpty()) {
      backendItems.clear();
      backendItemsById.clear();
      for (var definition : start.getItemDefinitions()) registerBackendItem(definition);
    } else if (packet instanceof ItemComponentPacket components) {
      for (var definition : components.getItems()) registerBackendItem(definition);
    }
    if (packet instanceof InventoryContentPacket content) {
      Map<Integer, ItemData> slots =
          content.getContainerId() == 0
              ? serverInventory
              : content.getContainerId() == 120 ? serverArmor : null;
      if (slots != null) {
        slots.clear();
        for (int i = 0; i < content.getContents().size(); i++)
          slots.put(i, ItemUtil.copy(content.getContents().get(i)));
      }
    } else if (packet instanceof InventorySlotPacket slot) {
      Map<Integer, ItemData> slots =
          slot.getContainerId() == 0
              ? serverInventory
              : slot.getContainerId() == 120 ? serverArmor : null;
      if (slots != null) slots.put(slot.getSlot(), ItemUtil.copy(slot.getItem()));
    }
    var after = serverInventory.get(session.inventory().heldItemSlot);
    if (!Objects.equals(before, after)) {
      heldInventoryRevision++;
      if (ItemUseDiagnostics.enabled()) diagnostics.event("server_held_item_changed",
          "previousServerItem", ItemUseDiagnostics.item(before),
          "serverItem", ItemUseDiagnostics.item(after), "inventoryRevision", heldInventoryRevision);
    }
    if (packet instanceof SetEntityDataPacket metadata
        && metadata.getRuntimeEntityId() == session.player().runtimeId()
        && metadata.getMetadata().isFlagPresent(EntityFlag.GLIDING))
      serverGliding = metadata.getMetadata().getFlag(EntityFlag.GLIDING);
  }

  public boolean nativeFirework(ItemData held) {
    return nativeItemId(held) == 401;
  }

  public boolean serverGliding() {
    return serverGliding;
  }

  public boolean serverChestIsElytra() {
    ItemData chest = serverArmor.get(1);
    return chest != null && nativeItemId(chest) == 444;
  }

  public boolean compensatedGliding() {
    return session.player().predictionFlag(EntityFlag.GLIDING);
  }

  public boolean nativeIsNull(ItemData item) {
    return isNull(item);
  }

  public int nativeFireworkFlight(ItemData item) {
    item = nativeItem(item);
    Object fireworks = item.getTag() == null ? null : item.getTag().get("Fireworks");
    return fireworks instanceof NbtMap tag
        ? ac.navro.anticheat.util.NbtUtil.getByte(tag, "Flight")
        : 0;
  }

  public boolean usingItemFlag() {
    return flags.has(-1);
  }

  public ItemUseTracker<ItemData> tracker() {
    return tracker;
  }

  public ItemData nativeItem(ItemData item) {
    return NativeItemDecoder.decode(
        session.player().protocolVersion(),
        item,
        NativeItemDecoder.Format.INVENTORY,
        session.world()::networkBlockState);
  }

  public ItemData serverHeldItem() {
    return nativeItem(serverInventory.getOrDefault(session.inventory().heldItemSlot, ItemData.AIR));
  }

  public InventoryTransactionPacket releaseItemData(InventoryTransactionPacket packet) {
    return packet;
  }

  public int riptideLevel(ItemData item) {
    return item != null && !isNull(item) && nativeItemId(item) == 455
        ? ac.navro.anticheat.compensated.CompensatedInventory.getEnchantmentLevel(
            nativeItem(item), NativeIds.Enchantment.ID_TRIDENT_RIPTIDE)
        : 0;
  }

  public void setDirtyRiptide(int since, ItemData item) {
    if (since < 10 || riptideLevel(item) <= 0) return;
    var p = session.authInputPackets().simulation();
    p.riptideItem = ItemUtil.copy(nativeItem(item));
    p.dirtyRiptide = true;
  }

  public ac.navro.anticheat.util.math.Vec3 position() {
    return session.player().position();
  }

  public boolean validate(ItemData predicted, ItemData claimed) {
    return ItemUtil.sameDefinition(
        nativeItem(predicted),
        NativeItemDecoder.decode(
            session.player().protocolVersion(),
            claimed,
            NativeItemDecoder.Format.TRANSACTION,
            session.world()::networkBlockState));
  }

  @Override
  public void validatorDecision(InventoryTransactionPacket packet, String reason) {
    traceTransaction(packet, "validator", reason);
  }

  public void traceTransaction(InventoryTransactionPacket packet, String source, String result) {
    var type = packet.getTransactionType();
    if (type != InventoryTransactionType.ITEM_USE && type != InventoryTransactionType.ITEM_RELEASE)
      return;
    if (ItemUseDiagnostics.enabled()) diagnostics.event("transaction_result", "source", source,
        "result", result, "type", type.name(), "action", packet.getActionType(),
        "claimedSlot", packet.getHotbarSlot(), "claimedItem", ItemUseDiagnostics.item(packet.getItemInHand()));
    if (session.player().worldDiagnostics() == null) return;
    traceUse(
        "item_use_transaction",
        fields(
            "source",
            source,
            "result",
            result,
            "type",
            type.name(),
            "action",
            packet.getActionType(),
            "claimedSlot",
            packet.getHotbarSlot(),
            "claimedItem",
            describeItem(packet.getItemInHand()),
            "actionCount",
            packet.getActions().size()));
  }

  private void traceUse(String event, Map<String, Object> details) {
    var trace = session.player().worldDiagnostics();
    if (trace == null) return;
    try {
      int slot = session.inventory().heldItemSlot;
      var pending =
          session.inventoryResponseSync().pending().stream()
              .filter(entry -> entry.slot() == slot)
              .filter(
                  entry ->
                      switch (entry.type()) {
                        case HOTBAR, HOTBAR_AND_INVENTORY, INVENTORY -> true;
                        default -> false;
                      })
              .map(
                  entry ->
                      fields(
                          "requestId",
                          entry.requestId(),
                          "count",
                          entry.count(),
                          "stackId",
                          entry.stackId()))
              .toList();
      details.put("heldSlot", slot);
      details.put(
          "cachedItem", describeItem(session.inventory().inventoryContainer.getHeldItemData()));
      details.put("backendItem", describeItem(session.backendInventories().slot(0, slot)));
      details.put("pendingIdentity", pending);
      details.put("usedItem", describeItem(tracker.getUsedItem()));
      details.put("dirtyUsing", tracker.getDirtyUsing().name());
      details.put("usingItem", usingItemFlag());
      details.put("serverUsingItem", serverUsing);
      details.put("awaitingMetadata", tracker.isAwaitingMetadataStartConfirmation());
      details.put("slowdownConfirmed", tracker.isSlowdownConfirmed());
      details.put("pendingUseConfirmation", tracker.hasPendingUseConfirmation());
      details.put("slowdown", tracker.getPredictionItemSlowdownFactor());
      trace.event(event, details);
    } catch (RuntimeException ignored) {

    }
  }

  private static Map<String, Object> describeItem(ItemData item) {
    if (item == null) return null;
    var definition = item.getDefinition();
    return fields(
        "identifier",
        definition == null ? null : definition.getIdentifier(),
        "runtimeId",
        definition == null ? null : definition.getRuntimeId(),
        "count",
        item.getCount(),
        "damage",
        item.getDamage());
  }

  public boolean handleClickBlock(InventoryTransactionPacket data) {
    throw new IllegalStateException("Block transactions use their own complete dispatcher");
  }

  public boolean handleClickAir(InventoryTransactionPacket data) {
    if (ItemUseDiagnostics.enabled()) diagnostics.event("click_air_before");
    boolean accepted = session.transactionValidator().handleClickAir(data, this);
    if (ItemUseDiagnostics.enabled()) diagnostics.event("click_air_after", "accepted", accepted);
    if (accepted
        && transactionDrivenUse()
        && usingItemFlag()
        && data.getHotbarSlot() == session.inventory().heldItemSlot
        && data.getItemInHand() != null
        && validate(
            session.inventory().inventoryContainer.getHeldItemData(), data.getItemInHand())) {
      var claimed = nativeItem(data.getItemInHand());
      var backend = serverHeldItem();

      if (!isNull(claimed)
          && sameDefinition(claimed, backend)
          && claimed.getCount() == backend.getCount()) tracker.setUsedItem(cloneItem(claimed));

      useInventoryRevision = heldInventoryRevision;
    }
    return accepted;
  }

  public boolean handleRelease(InventoryTransactionPacket packet) {
    if (ItemUseDiagnostics.enabled()) diagnostics.event("release_before", "action", packet.getActionType());
    boolean accepted = session.transactionValidator().handleRelease(packet, this);
    if (ItemUseDiagnostics.enabled()) diagnostics.event("release_after", "action", packet.getActionType(), "accepted", accepted);
    return accepted;
  }

  public boolean handleBreakBlock(InventoryTransactionPacket packet) {
    return session.blockBreakPrediction().handle(packet);
  }






  public void observeDeferredLegacyUse(InventoryTransactionPacket packet) {
    if (!ac.navro.proxy.network.protocol.BedrockProtocolCapabilities
        .usesTransactionBlockBreakPrediction(session.player().protocolVersion())) return;
    if (packet.getHotbarSlot() != session.inventory().heldItemSlot) return;
    var claimed = packet.getItemInHand();
    var held = session.inventory().inventoryContainer.getHeldItemData();
    if (claimed == null || !validate(held, claimed)) return;


    if (packet.getTransactionType() == InventoryTransactionType.ITEM_RELEASE) {
      if (packet.getActionType() != 0
          && !(packet.getActionType() == 1 && (session.player().protocolVersion() == 282 || session.player().protocolVersion() == 291))) return;
      handleRelease(packet);
      traceTransaction(packet, "deferred_state_observation", "ACCEPTED");
      return;
    }
    var position = packet.getBlockPosition();
    if (position == null
        || !Float.isFinite(position.getX())
        || !Float.isFinite(position.getY())
        || !Float.isFinite(position.getZ())) return;
    var delta =
        new ac.navro.anticheat.util.math.Vec3(position.getX(), position.getY(), position.getZ())
            .subtract(session.player().position());
    if (delta.lengthSquared() > 144F && position.getX() + position.getY() + position.getZ() != 0)
      return;
    if (packet.getTransactionType() == InventoryTransactionType.ITEM_USE
        && packet.getActionType() == 1) {
      var item = nativeItem(held);
      if (isNull(item)) return;
      handleClickAir(packet);
      traceTransaction(packet, "deferred_state_observation", "ACCEPTED");
    }
  }

  public void observeMetadata(SetEntityDataPacket packet) {
    if (session.player().vehicleData != null) return;
    if (packet.getRuntimeEntityId() != session.player().runtimeId()
        || !ac.navro.anticheat.util.EntityMetadataUtil.hasBaseFlags(packet.getMetadata())) return;
    boolean using = packet.getMetadata().getFlag(EntityFlag.USING_ITEM);
    boolean wasUsing = serverUsing;
    boolean trace = ItemUseDiagnostics.enabled()
        && (using || wasUsing || usingItemFlag() || tracker.getUsedItem() != ItemData.AIR);
    serverUsing = using;
    var acknowledgment = tracker.onMovementMetadataSent(using, wasUsing);
    if (trace) diagnostics.event("metadata_sent", "metadataUsing", using, "previousServerUsing", wasUsing,
        "sentTick", acknowledgment.sentTick());
    session
        .player()
        .queueAcknowledgment(
            packet,
            () -> {
              tracker.onMovementMetadataAcknowledged(acknowledgment);
              if (trace) diagnostics.event("metadata_ack", "metadataUsing", using,
                  "sentTick", acknowledgment.sentTick());
            });
  }

  public void predict(Runnable prediction) {
    predictInventoryStop(prediction);
  }

  private void predictInventoryStop(Runnable prediction) {
    var p = session.authInputPackets().simulation();
    var used = tracker.getUsedItem();
    var backend = serverHeldItem();
    int protocol = session.player().protocolVersion();
    boolean audited = protocol == 282 || protocol == 291 || protocol == 313 || protocol == 332 || protocol == 340;
    boolean countChanged =
        audited
            && heldInventoryRevision > useInventoryRevision
            && transactionDrivenUse()
            && session.player().isPositionOnlyInput()
            && p.vehicleData == null
            && tracker.isUseButtonLatched()
            && p.usingItem.hasPredictionItemSlowdown()
            && !isNull(used)
            && !isNull(backend)
            && sameDefinition(used, backend)
            && used.getDamage() == backend.getDamage()
            && Objects.equals(used.getTag(), backend.getTag())
            && used.getCount() != backend.getCount();
    if (!countChanged) {
      prediction.run();
      return;
    }
    var start = PredictionState.capture(p);
    var use = tracker.snapshot();
    prediction.run();
    float error = Math.max(p.inputPositionDistance(p.position), p.missingInputResidual);
    if (Float.isFinite(error) && error < p.maxOffset) return;
    var ordinary = PredictionState.capture(p);
    start.restore(p);
    tracker.release();
    tracker.snapshotPredictionUseState();
    p.usingItem.snapshot(1F);
    prediction.run();
    error = Math.max(p.inputPositionDistance(p.position), p.missingInputResidual);
    if (Float.isFinite(error) && error < p.maxOffset) {
      useInventoryRevision = heldInventoryRevision;
      traceUse(
          "item_use_inventory_stop_selected",
          fields(
              "inventoryRevision",
              heldInventoryRevision,
              "usedCount",
              used.getCount(),
              "backendCount",
              backend.getCount()));
      return;
    }
    ordinary.restore(p);
    tracker.restore(use);
  }

  public void beginInput(PlayerAuthInputPacket packet) {
    diagnostics.beginInput(packet);
    if (transactionDrivenUse())
      tracker.onHeldItemChanged(
          nativeItem(session.inventory().inventoryContainer.getHeldItemData()));
    if (!flags.has(-1)) sinceTridentUse = 0;
    boolean start = packet.getInputData().contains(PlayerAuthInputData.START_USING_ITEM);
    var before = tracker.getDirtyUsing();
    float previousSlowdown = tracker.getPredictionItemSlowdownFactor();
    String decision = "no_start_edge";
    if (acknowledgedItemUse()) {


      tracker.resolvePendingConsumeClick(start,
          nativeItem(session.inventory().inventoryContainer.getHeldItemData()));
      if (start) tracker.restartReleasedUse(
          nativeItem(session.inventory().inventoryContainer.getHeldItemData()));
      decision = start ? "transaction_state" : "no_start_edge";
    }
    var iterator = packet.getInputData().iterator();
    while (!acknowledgedItemUse() && iterator.hasNext()) {
      var action = iterator.next();
      if (action != PlayerAuthInputData.START_USING_ITEM) continue;
      ItemData item = nativeItem(session.inventory().inventoryContainer.getHeldItemData());
      if (NativeItemDecoder.usesBackendDefinition(session.player().protocolVersion(), item)) {
        decision = "backend_item";
        break;
      }
      if (tracker.getDirtyUsing() == ItemUseTracker.DirtyUsing.NONE) {
        if (tracker.resumeLatchedUse(item)) {
          decision = "resumed";
          break;
        }
        decision = "no_pending_use";
        iterator.remove();
        continue;
      }
      if (isNull(item)) {
        decision = "cached_item_empty";
        iterator.remove();
        continue;
      }
      tracker.use(item, nativeItemId(item), true);
      boolean await = tracker.isAwaitingMetadataStartConfirmation();
      tracker.applyPredictedUseStart();
      if (!await) tracker.setDirtyUsing(ItemUseTracker.DirtyUsing.NONE);
      decision = await ? "waiting_for_metadata" : "started";
    }
    tracker.finishAuthInput(start);
    var dirty = tracker.getDirtyUsing();
    if (dirty != ItemUseTracker.DirtyUsing.NONE
        && dirty == ItemUseTracker.DirtyUsing.METADATA
        && !flags.has(-1)) {
      flags.set(-1, false);
      tracker.setDirtyUsing(ItemUseTracker.DirtyUsing.NONE);
    }
    tracker.snapshotPredictionUseState();
    if (session.player().worldDiagnostics() != null
        && (start || previousSlowdown != tracker.getPredictionItemSlowdownFactor())) {
      traceUse(
          "item_use_input",
          fields(
              "inputTick",
              packet.getTick(),
              "decision",
              decision,
              "startReceived",
              start,
              "startKept",
              packet.getInputData().contains(PlayerAuthInputData.START_USING_ITEM),
              "dirtyBefore",
              before.name(),
              "previousSlowdown",
              previousSlowdown,
              "motion",
              String.valueOf(packet.getMotion()),
              "rawMoveVector",
              String.valueOf(packet.getRawMoveVector())));
    }
    tracker.preTick();
  }

  public void finishInput() {
    tracker.postTick();
    diagnostics.finishInput();
  }
}
