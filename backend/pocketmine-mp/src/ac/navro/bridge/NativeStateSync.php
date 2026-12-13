<?php

declare(strict_types=1);

namespace ac\navro\bridge;

use pocketmine\event\EventPriority;
use pocketmine\event\inventory\InventoryTransactionEvent;
use pocketmine\event\player\PlayerJoinEvent;
use pocketmine\event\server\DataPacketDecodeEvent;
use pocketmine\event\server\DataPacketReceiveEvent;
use pocketmine\event\server\DataPacketSendEvent;
use pocketmine\inventory\Inventory;
use pocketmine\inventory\transaction\action\SlotChangeAction;
use pocketmine\nbt\BigEndianNbtSerializer;
use pocketmine\nbt\tag\CompoundTag;
use pocketmine\nbt\tag\ListTag;
use pocketmine\nbt\TreeRoot;
use pocketmine\network\mcpe\NetworkSession;
use pocketmine\network\mcpe\protocol\ProtocolInfo;
use pocketmine\network\mcpe\protocol\ScriptMessagePacket;
use pocketmine\network\mcpe\protocol\StartGamePacket;
use pocketmine\network\mcpe\protocol\UpdateBlockPacket;
use pocketmine\network\mcpe\protocol\UpdateSubChunkBlocksPacket;
use pocketmine\scheduler\ClosureTask;
use pocketmine\Server;
use WeakMap;

final class NativeStateSync{
    private const CHANNEL = "navro:backend_sync_v1";
    private const MAX_ALERT_BYTES = 4096;
    private const MAX_PALETTE_BYTES = 512 * 1024;
    private const PALETTE_PART_BYTES = 30_000;


    private WeakMap $sessions;

    private WeakMap $palettes;

    public function __construct(private readonly NavroBridge $plugin){
        $this->sessions = new WeakMap();
        $this->palettes = new WeakMap();
    }

    public function register() : void{
        $plugin = $this->plugin;
        $server = $plugin->getServer();
        $manager = $server->getPluginManager();
        $manager->registerEvent(DataPacketDecodeEvent::class, $this->allowBridgePacket(...), EventPriority::HIGH, $plugin, true);
        $manager->registerEvent(DataPacketReceiveEvent::class, $this->receiveBridgePacket(...), EventPriority::HIGHEST, $plugin);
        $manager->registerEvent(InventoryTransactionEvent::class, $this->rememberSlots(...), EventPriority::MONITOR, $plugin, true);
        $manager->registerEvent(PlayerJoinEvent::class, $this->syncCommandsAfterJoin(...), EventPriority::MONITOR, $plugin);
        $manager->registerEvent(DataPacketSendEvent::class, $this->beforeWorldPacket(...), EventPriority::MONITOR, $plugin);
        $plugin->getScheduler()->scheduleRepeatingTask(new ClosureTask(function() use ($server) : void{
            $this->tick($server);
        }), 1);
    }

    public function hasSession(NetworkSession $session) : bool{
        return isset($this->sessions[$session]);
    }

    private function syncCommandsAfterJoin(PlayerJoinEvent $event) : void{
        $session = $event->getPlayer()->getNetworkSession();
        if(!$this->plugin->trusts($session)){
            return;
        }
        $this->plugin->getScheduler()->scheduleDelayedTask(new ClosureTask(function() use ($session) : void{
            if($session->isConnected()){
                $session->syncAvailableCommands();
            }
        }), 1);
    }

    private function allowBridgePacket(DataPacketDecodeEvent $event) : void{

        if($event->getPacketId() === ScriptMessagePacket::NETWORK_ID && $event->getOrigin()->getPlayer() !== null &&
            $this->plugin->trusts($event->getOrigin())){
            $buffer = $event->getPacketBuffer();
            if(strlen($buffer) <= 8192 && str_contains($buffer, self::CHANNEL)){
                $event->uncancel();
            }
        }
    }

    private function receiveBridgePacket(DataPacketReceiveEvent $event) : void{
        $packet = $event->getPacket();
        if(!$packet instanceof ScriptMessagePacket || $packet->getMessageId() !== self::CHANNEL){
            return;
        }
        $event->cancel();
        $session = $event->getOrigin();
        $player = $session->getPlayer();
        if($player === null || !$this->plugin->trusts($session)){
            return;
        }
        $message = $packet->getValue();
        $state = $this->sessions[$session] ?? null;
        if($state !== null && str_starts_with($message, "commands|{$state->nonce}|")){
            $mode = substr($message, strlen("commands|{$state->nonce}|"));
            if(in_array($mode, ["proxy", "bridge"], true)){
                $state->commandSource = $mode;
                $session->syncAvailableCommands();
            }
            return;
        }
        if($state !== null && str_starts_with($message, "command_reply|{$state->nonce}|")){
            if($state->commandSource !== "bridge"){ return; }
            $fields = explode("|", $message, 4);
            if(count($fields) !== 4 || !in_array($fields[2], ["debug", "debug2", "reload", "proxyping"], true) ||
                !$player->hasPermission($fields[2] === "reload" ? "navrobridge.reload" : ($fields[2] === "proxyping" ? "navrobridge.proxyping" : "navrobridge.debug"))){ return; }
            $text = base64_decode($fields[3], true);
            if($text !== false && strlen($text) <= 4096){ $player->sendMessage($text); }
            return;
        }
        if($state !== null && str_starts_with($message, "alert|{$state->nonce}|")){
            $alert = substr($message, strlen("alert|{$state->nonce}|"));
            if(strlen($alert) <= self::MAX_ALERT_BYTES){
                $this->plugin->displayAlert($alert);
            }
            return;
        }
        if(preg_match('/\Ahello\|([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\z/', $message, $match) !== 1){
            return;
        }
        $state = new BackendPlayerSync($match[1]);
        $this->sessions[$session] = $state;
        $session->sendDataPacket(ScriptMessagePacket::create(self::CHANNEL, "pm_ready|{$state->nonce}"));
        $this->sendTick($session, $state, $player->getServer()->getTick());
        $session->sendDataPacket(ScriptMessagePacket::create(self::CHANNEL, "commands_ready|{$state->nonce}"));
    }

    public function bridgeCommands(NetworkSession $session) : bool{
        return ($this->sessions[$session]->commandSource ?? "proxy") === "bridge";
    }

    public function command(NetworkSession $session, string $action, string $target) : bool{
        $state = $this->sessions[$session] ?? null;
        if($state === null || $state->commandSource !== "bridge"){ return false; }
        return $session->sendDataPacket(ScriptMessagePacket::create(self::CHANNEL,
            "command|{$state->nonce}|" . $state->commandSequence++ . "|$action|" . base64_encode($target)));
    }

    private function rememberSlots(InventoryTransactionEvent $event) : void{
        $transaction = $event->getTransaction();
        $session = $transaction->getSource()->getNetworkSession();
        $state = $this->sessions[$session] ?? null;
        if($state === null){
            return;
        }
        foreach($transaction->getActions() as $action){
            if($action instanceof SlotChangeAction){
                $state->slotsDue ??= $transaction->getSource()->getServer()->getTick() + 1;
                $inventory = $action->getInventory();
                $slot = $action->getSlot();
                $state->slots[spl_object_id($inventory) . ":" . $slot] = [$inventory, $slot];
            }
        }
    }

    private function beforeWorldPacket(DataPacketSendEvent $event) : void{
        $targets = $event->getTargets();
        if(count($targets) === 1){
            $session = $targets[array_key_first($targets)];
            if($this->bridgeCommands($session)){
                $event->setPackets(array_map(static fn($packet) => $packet instanceof \pocketmine\network\mcpe\protocol\AvailableCommandsPacket
                    ? CommandHints::apply($packet) : $packet, $event->getPackets()));
            }
        }
        foreach($event->getPackets() as $packet){

            if($packet instanceof StartGamePacket && !$packet->blockNetworkIdsAreHashes){
                foreach($targets as $session){
                    if($this->plugin->trusts($session)){
                        $this->sendRuntimePalette($session);
                    }
                }
            }
            if($packet instanceof UpdateBlockPacket || $packet instanceof UpdateSubChunkBlocksPacket){
                foreach($targets as $session){
                    $state = $this->sessions[$session] ?? null;
                    $player = $session->getPlayer();
                    if($state !== null && $player !== null){
                        $this->sendTick($session, $state, $player->getServer()->getTick());
                    }
                }
                return;
            }
        }
    }

    private function sendRuntimePalette(NetworkSession $session) : void{
        $dictionary = $session->getTypeConverter()->getBlockTranslator()->getBlockStateDictionary();
        $protocol = method_exists($session, "getProtocolId") ? $session->getProtocolId() : ProtocolInfo::CURRENT_PROTOCOL;
        $states = $dictionary->getStates();
        $cached = $this->palettes[$dictionary][$protocol] ?? null;
        $message = $cached["message"] ?? "";
        if($cached === null || $cached["states"] !== $states){
            try{
                $ordered = $states;
                ksort($ordered, SORT_NUMERIC);
                if(!array_is_list($ordered) || count($ordered) > 131072){
                    throw new \RuntimeException("Invalid runtime block state table");
                }
                $serialized = array_map(static fn($entry) => $entry->generateStateData()->toNbt(), $ordered);
                $root = CompoundTag::create()->setInt("protocol", $protocol)->setTag("states", new ListTag($serialized));
                $compressed = gzencode((new BigEndianNbtSerializer())->write(new TreeRoot($root)));
                if($compressed === false){
                    throw new \RuntimeException("Could not compress runtime block palette");
                }
                $message = "palette|" . base64_encode($compressed);
                if(strlen($message) > self::MAX_PALETTE_BYTES){
                    throw new \RuntimeException("Runtime block palette exceeds the bridge limit");
                }
            }catch(\Throwable $error){
                $this->plugin->getLogger()->warning("Could not send the runtime block palette: " . $error->getMessage());
                $message = "";
            }
            $entries = $this->palettes[$dictionary] ?? [];
            $entries[$protocol] = ["states" => $states, "message" => $message];
            $this->palettes[$dictionary] = $entries;
        }
        if($message === ""){
            return;
        }
        if(strlen($message) <= self::PALETTE_PART_BYTES){
            $session->sendDataPacket(ScriptMessagePacket::create(self::CHANNEL, $message));
            return;
        }
        $parts = str_split($message, self::PALETTE_PART_BYTES);
        foreach($parts as $index => $part){
            if(!$session->sendDataPacket(ScriptMessagePacket::create(
                self::CHANNEL, "palette_part|" . $index . "|" . count($parts) . "|" . $part
            ))){
                break;
            }
        }
    }

    private function tick(Server $server) : void{
        $tick = $server->getTick();
        foreach($this->sessions as $session => $state){
            if(!$session->isConnected()){
                unset($this->sessions[$session]);
                continue;
            }
            $this->sendTick($session, $state, $tick);
            if($state->slotsDue === null || $state->slotsDue > $tick){
                continue;
            }
            $slots = $state->slots;
            $state->slots = [];
            $state->slotsDue = null;
            $manager = $session->getInvManager();
            if($manager === null){
                continue;
            }
            foreach($slots as [$inventory, $slot]){

                if($inventory->slotExists($slot) && $manager->getItemStackInfo($inventory, $slot) !== null){
                    $item = $session->getTypeConverter()->coreItemStackToNet($inventory->getItem($slot));
                    $manager->syncSlot($inventory, $slot, $item);
                }
            }
        }
    }

    private function sendTick(NetworkSession $session, BackendPlayerSync $state, int $tick) : void{
        if($state->lastTick === $tick){
            return;
        }
        $state->lastTick = $tick;
        $session->sendDataPacket(ScriptMessagePacket::create(
            self::CHANNEL,
            "tick|{$state->nonce}|{$state->sequence}|$tick"
        ));
        ++$state->sequence;
    }
}

final class BackendPlayerSync{
    public int $sequence = 0;
    public ?int $lastTick = null;
    public ?int $slotsDue = null;

    public array $slots = [];
    public string $commandSource = "proxy";
    public int $commandSequence = 0;

    public function __construct(public readonly string $nonce){}
}
