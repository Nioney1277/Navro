package ac.navro.proxy.nethernet;
import ac.navro.anticheat.data.block.NetworkBlockStateRegistry.RuntimePalette;
import ac.navro.anticheat.packets.other.NetworkLatencyPackets;
import ac.navro.anticheat.packets.other.PacketCheckRunner;
import ac.navro.anticheat.packets.server.ServerChunkPackets;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.proxy.command.NavroCommand;
import ac.navro.proxy.network.protocol.ProtocolDefinitions;
import ac.navro.proxy.network.protocol.SupportedCodecs;
import ac.navro.proxy.permission.ProtocolPermissions;
import io.netty.buffer.Unpooled;
import io.netty.util.ReferenceCountUtil;
import java.io.*;
import java.net.InetAddress;
import java.security.*;
import java.security.PrivateKey;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;
import org.cloudburstmc.protocol.bedrock.codec.*;
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm;
import org.cloudburstmc.protocol.bedrock.data.auth.AuthType;
import org.cloudburstmc.protocol.bedrock.packet.*;
import org.cloudburstmc.protocol.bedrock.util.EncryptionUtils;
import org.cloudburstmc.protocol.common.util.VarInts;

public final class NetherNetBatchSession implements AutoCloseable {
    public static final int MAX_BATCH=16*1024*1024;
    public record Result(byte[] forwarded,List<byte[]> clientbound,List<byte[]> backendbound,
                         List<String> packets,boolean authenticated) { }
    private final PlayerSession state;
    private final ac.navro.proxy.network.backend.bds.BdsCorrectionAcknowledgments correctionAcknowledgments = new ac.navro.proxy.network.backend.bds.BdsCorrectionAcknowledgments();
    private final ProtocolDefinitions definitions=new ProtocolDefinitions();
    private final ProtocolPermissions permissions=new ProtocolPermissions();
    private final ac.navro.anticheat.ack.BatchAcknowledgmentTransport acknowledgments =
            new ac.navro.anticheat.ack.BatchAcknowledgmentTransport();
    private final Map<BedrockPacket, List<Runnable>> staged = new IdentityHashMap<>();
    private record ClientBatch(byte[] payload, List<Runnable> acknowledgments) { }
    private record PublishedMarker(long id, boolean ours, List<Runnable> acknowledgments) { }
    private final List<ClientBatch> clientQueue = new ArrayList<>();
    private final ac.navro.anticheat.ack.EstimatedStateQueue localEstimates =
            new ac.navro.anticheat.ack.EstimatedStateQueue();
    private final List<byte[]> backendQueue=new ArrayList<>();
    private final java.util.Queue<String> messages=new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final java.util.Queue<BedrockPacket> backendSyncQueue=new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final PublicKey transportKey;
    private final KeyPair backendKey;
    private final PrivateKey backendProxySigningKey;
    private final ac.navro.proxy.network.protocol.RakNetBackendEncryption rakNetEncryption;
    private ac.navro.proxy.network.protocol.RakNetBackendEncryption.BatchCipher rakNetCipher;
    private final boolean rakNetFrontend;
    private ac.navro.proxy.network.protocol.RakNetBackendEncryption.BatchCipher frontendCipher;
    private ac.navro.proxy.network.protocol.RakNetBackendEncryption.BatchCipher pendingFrontendCipher;
    private byte[] pendingFrontendLogin;
    private long backendHandshakeDeadline;
    private final List<byte[]> pendingBackendGame = new ArrayList<>();
    private int pendingBackendGameBytes;
    private final long frontendLoginDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
    private final InetAddress forwardedPeer;
    private final boolean detect;
    private BedrockCodec codec;
    private BedrockCodec backendCodec;
    private final ac.navro.proxy.network.protocol.LoginChainValidator loginChainValidator = EncryptionUtils::validatePayload;
    private Map<Integer, RuntimePalette> runtimePalettes = Map.of();
    private BedrockCodecHelper clientHelper,backendHelper;
    private boolean compressed,authenticated,closed;
    private ConnectionBatchSession.Encoding legacyFrontendEncoding, legacyBackendEncoding;
    private boolean operatorCommandTable;
    private boolean commandTableVisible;
    private Set<String> proxyCommandNames = NavroCommand.NAMES;
    private byte[] withheldCommandTable;
    private String backendDisconnect;
    private UUID identity;
    private final Consumer<String> alertRecipient=this::sendProxyAlert;
    private final Map<String,Long> counts=new TreeMap<>();
    public NetherNetBatchSession(PublicKey transportKey){this(transportKey,null,false);}
    public NetherNetBatchSession(PublicKey transportKey,KeyPair backendKey){this(transportKey,backendKey,false);}
    public NetherNetBatchSession(PublicKey transportKey,KeyPair backendKey,boolean detect){
        this(transportKey, backendKey, detect, ac.navro.proxy.network.protocol.BackendType.NAVRO);
    }
    public NetherNetBatchSession(PublicKey transportKey, KeyPair backendKey, boolean detect,
                                 ac.navro.proxy.network.protocol.BackendType backendType) {
        this(transportKey, backendKey, detect, backendType, false);
    }
    public NetherNetBatchSession(PublicKey transportKey, KeyPair backendKey, boolean detect,
                                 ac.navro.proxy.network.protocol.BackendType backendType, boolean smoothSetback) {
        this(transportKey, backendKey, detect, backendType, smoothSetback, true);
    }
    NetherNetBatchSession(PublicKey transportKey, KeyPair backendKey, boolean detect,
                          ac.navro.proxy.network.protocol.BackendType backendType, boolean smoothSetback,
                          boolean backendStateSync) {
        this(transportKey, backendKey, detect, backendType, smoothSetback, backendStateSync, null);
    }

    NetherNetBatchSession(PublicKey transportKey, KeyPair backendKey, boolean detect,
                          ac.navro.proxy.network.protocol.BackendType backendType, boolean smoothSetback,
                          boolean backendStateSync, InetAddress forwardedPeer) {
        this(transportKey, backendKey, detect, backendType, smoothSetback, backendStateSync, forwardedPeer, false);
    }

    NetherNetBatchSession(PublicKey transportKey, KeyPair backendKey, boolean detect,
                          ac.navro.proxy.network.protocol.BackendType backendType, boolean smoothSetback,
                          boolean backendStateSync, InetAddress forwardedPeer, boolean rakNetBackend) {
        this(transportKey, backendKey, detect, backendType, smoothSetback, backendStateSync, forwardedPeer, rakNetBackend, false, null);
    }

    NetherNetBatchSession(PublicKey transportKey, KeyPair backendKey, boolean detect,
                          ac.navro.proxy.network.protocol.BackendType backendType, boolean smoothSetback,
                          boolean backendStateSync, InetAddress forwardedPeer, boolean rakNetBackend,
                          PrivateKey backendProxySigningKey) {
        this(transportKey, backendKey, detect, backendType, smoothSetback, backendStateSync, forwardedPeer,
                rakNetBackend, false, backendProxySigningKey);
    }

    private NetherNetBatchSession(PublicKey transportKey, KeyPair backendKey, boolean detect,
                                 ac.navro.proxy.network.protocol.BackendType backendType, boolean smoothSetback,
                                 boolean backendStateSync, InetAddress forwardedPeer, boolean rakNetBackend,
                                 boolean rakNetFrontend, PrivateKey backendProxySigningKey) {
        this.rakNetFrontend = rakNetFrontend;
        this.forwardedPeer = forwardedPeer;
        this.backendProxySigningKey = backendProxySigningKey;
        this.rakNetEncryption = rakNetBackend
                ? new ac.navro.proxy.network.protocol.RakNetBackendEncryption(backendProxySigningKey) : null;
        this.state = new PlayerSession(backendType);
        state.setSmoothSetback(smoothSetback);
        this.transportKey=transportKey;this.backendKey=backendKey;this.detect=detect;
        state.setDetectionEnabled(detect);
        if (backendStateSync || detect && NetherNetAlerts.commands().commandSource()==ac.navro.anticheat.config.CommandSource.BRIDGE)
            state.setBackendSyncTransport(backendSyncQueue::add);
        if (backendType == ac.navro.proxy.network.protocol.BackendType.BDS)
            state.setBdsCorrectionAcknowledgmentDispatcher(correctionAcknowledgments::defer);
        state.player().setTransportAcknowledgment((packet,task)-> {
            if (state.player().usesEstimatedClientState()) acknowledgments.markPending(task);
            else staged.computeIfAbsent(packet, ignored -> new ArrayList<>()).add(task);
        });
        state.player().setPendingEstimatedState(() -> acknowledgments.snapshotPending().stream().anyMatch(ac.navro.anticheat.ack.EstimatedStateUpdate::blocksInput)
                || clientQueue.stream().flatMap(entry -> entry.acknowledgments().stream()).anyMatch(ac.navro.anticheat.ack.EstimatedStateUpdate::blocksInput)
                || localEstimates.hasPendingEstimatedState());
        if(detect){
            state.player().setFormattedAlertSink(message -> {
                NetherNetAlerts.ALERTS.formattedAlert(message);
                state.forwardBackendAlert(message);
            });
            state.player().setAlertSink(message -> state.player().formattedAlert(NetherNetAlerts.ALERTS.getPrefix() + "§3" + message));
            state.player().setDisconnectSink(this::kick);
            state.player().setCorrectionRequestSink(message->System.out.println("[NetherNet] "+message));
            state.player().setMaxBalanceAdvantageMs(8500);
            state.setTeleportTransport(packet->{
                if(!ready())return false;
                state.onProxyTeleport(packet);queueClient(packet);return true;
            });
            state.setPredictionMotionTransport(packet->{if(!ready())return false;queueClient(packet);return true;});
            state.setBackendVehicleExitTransport(packet->{
                if(!ready())return false;
                backendSyncQueue.add(packet);return true;
            });
            state.setVehicleHardCorrectionTransport(packets->{
                if(!ready())return false;
                try {
                    var batch=Unpooled.buffer();
                    try {
                        for(var packet:packets) {
                            byte[] frame=encodeFrame(packet);VarInts.writeUnsignedInt(batch,frame.length);batch.writeBytes(frame);
                        }
                        byte[] bytes=new byte[batch.readableBytes()];batch.readBytes(bytes);
                        var tasks = new ArrayList<Runnable>();
                        for (var packet : packets) tasks.addAll(takeAcknowledgments(packet));
                        if (state.player().usesEstimatedClientState()) tasks.addAll(acknowledgments.drainPending());
                        clientQueue.add(new ClientBatch(bytes, List.copyOf(tasks)));
                    } finally {batch.release();}
                } catch(Exception e) {throw new IllegalStateException("Cannot encode NetherNet vehicle hard reset",e);}
                return true;
            });
            state.setSoftCorrectionTransport(packet->{
                if(!ready() || !state.supportsPredictionCorrection())return false;
                state.onProxyPredictionCorrection(packet);queueClient(packet);return true;
            });
            state.player().setTimerTeleport(()->state.teleports().teleport(state.teleports().getLastKnowValid()));
            state.setClientStateCorrectionTransport(this::queueClient);
            state.setBlockCorrectionTransport((position,blocks)->ac.navro.anticheat.util.block.BlockUtil.restoreCorrectBlock(
                    packet->{state.onProxyBlockCorrection(packet);queueClient(packet);},position,
                    definitions.blockDefinition(blocks.layerZero()),definitions.blockDefinition(blocks.layerOne())));
            state.blockPlacementHandler().setTransports(packet->{
                state.onClientPacketForwarded(packet);queueBackend(packet);return true;
            },this::queueClient);
            if (ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.enabled())
                state.player().setWorldDiagnostics(new ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics(
                    state.player(),state.world(),UUID.randomUUID().toString(),
                    ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fileSink()));
        }
    }
    static NetherNetBatchSession forRakNetFrontend(KeyPair backendKey,
            ac.navro.proxy.network.protocol.BackendType backendType, boolean smoothSetback, boolean backendStateSync) {
        Objects.requireNonNull(backendKey, "RakNet frontend requires a private NetherNet backend key");
        return new NetherNetBatchSession(null, backendKey, true, backendType, smoothSetback,
                backendStateSync, null, false, true, null);
    }

    private boolean ready(){return !closed&&codec!=null&&state.player().runtimeId()>=0;}
    public PlayerSession state(){return state;}
    public Map<String,Long> counts(){return Map.copyOf(counts);}
    public boolean authenticated(){return authenticated;}
    public String backendDisconnect(){return backendDisconnect;}
    public String mode(){return detect?"DETECT":"INSPECT";}
    void setRuntimePalettes(Map<Integer, RuntimePalette> palettes) { runtimePalettes = palettes; }
    void setOperatorCommandTable(boolean restrict) { operatorCommandTable = restrict; }
    private void protocol(int version)throws IOException{
        installProtocol(version, SupportedCodecs.forProtocol(version));
    }
    void prepareLegacyProtocol(ConnectionBatchSession.Initial initial) throws IOException {
        if (codec != null || initial.encoding()==ConnectionBatchSession.Encoding.PREFIXED
                || !ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerPackets.supportsObservations(initial.protocol()))
            throw new IOException("Unsupported or already initialized legacy detection protocol");
        legacyFrontendEncoding = initial.encoding();
        legacyBackendEncoding = rakNetEncryption != null
                ? initial.encoding()==ConnectionBatchSession.Encoding.ZLIB ? ConnectionBatchSession.Encoding.ZLIB : ConnectionBatchSession.Encoding.RAW
                : ConnectionBatchSession.Encoding.NONE;
        installProtocol(initial.protocol(), SupportedCodecs.forProtocol(initial.protocol()));
    }
    private void installProtocol(int version, BedrockCodec selected) throws IOException {
        if(selected==null)throw new IOException("Unsupported NetherNet Bedrock protocol "+version);
        codec=selected;
        backendCodec=SupportedCodecs.forBackend(version,state.backendType());
        definitions.setProtocolVersion(version);
        state.setProtocolVersion(version);state.player().setProtocolVersion(version);
        state.player().configureClientSynchronization();
        state.setRuntimeBlockPalette(runtimePalettes.get(version));
        clientHelper=codec.createHelper();backendHelper=backendCodec.createHelper();
        definitions.configure(clientHelper,false);definitions.configure(backendHelper,true);
    }
    public Result process(boolean backend,byte[] batch)throws Exception{
        long started=System.nanoTime();
        try { return processBatch(backend,batch); }
        finally {state.forwardingLatency().record(backend,System.nanoTime()-started);}
    }
    private Result processBatch(boolean backend,byte[] batch)throws Exception{
        if(closed)throw new IOException("Session closed");
        checkHandshakeTimeouts();
        localEstimates.drain();
        if(state.player().disconnectRequested())throw new IOException("Player disconnected by Navro punishment");
        if (backend && rakNetCipher != null) batch = rakNetCipher.decrypt(batch);
        if (!backend && frontendCipher != null) batch = frontendCipher.decrypt(batch);
        byte[] payload=legacyFrontendEncoding==null?unpack(batch):ConnectionBatchSession.unpack(batch,backend?legacyBackendEncoding:legacyFrontendEncoding);
        var stream=Unpooled.wrappedBuffer(payload);var kept=Unpooled.buffer();
        var names=new ArrayList<String>();boolean changed=false;
        boolean gameData = false;
        var batchAcknowledgments = new ArrayList<Runnable>();
        var publications = new ArrayList<PublishedMarker>();
        var localPublications = new ArrayList<List<Runnable>>();
        byte[] forwarded;
        try{
            while(stream.isReadable()){
                if(state.player().disconnectRequested()){changed=true;break;}
                int size=VarInts.readUnsignedInt(stream);
                if(size<=0||size>stream.readableBytes())throw new IOException("Invalid NetherNet packet frame size");
                var frame=stream.readSlice(size);var original=frame.duplicate();boolean keep=true;
                byte[] replacement=null, commandTableUpdate=null;
                int header=VarInts.readUnsignedInt(frame),id=header&1023;
                if((header>>>10)!=0)throw new IOException("NetherNet subclients are not supported yet");
                if(codec==null){
                    if(backend||id!=193||frame.readableBytes()!=4)throw new IOException("Expected RequestNetworkSettings first");
                    protocol(frame.getInt(frame.readerIndex()));
                }
                var packet=(backend?backendCodec:codec).tryDecode(backend?backendHelper:clientHelper,frame,id);
                try{
                    if(frame.isReadable())throw new IOException("Trailing bytes in "+packet.getClass().getSimpleName());
                    names.add(packet.getClass().getSimpleName());
                    counts.merge((backend?"backend:":"client:")+packet.getClass().getSimpleName(),1L,Long::sum);
                    if(backend&&rakNetEncryption!=null&&backendHandshakeDeadline!=0
                            &&!(packet instanceof ServerToClientHandshakePacket)
                            &&!(packet instanceof NetworkSettingsPacket)&&!(packet instanceof DisconnectPacket))
                        throw new IOException("Backend game packet arrived before encryption completed");
                    if (rakNetFrontend && !backend && packet instanceof ClientToServerHandshakePacket) {
                        if (pendingFrontendLogin == null || frontendCipher == null || authenticated)
                            throw new IOException("Unexpected RakNet frontend encryption confirmation");
                        authenticated = true;
                        beginBackendHandshake();
                        backendQueue.add(wrapFrame(pendingFrontendLogin,true));
                        pendingFrontendLogin = null;
                        keep = false;
                    }else if (!backend && !authenticated
                            && !(packet instanceof LoginPacket) && !(packet instanceof RequestNetworkSettingsPacket)) {
                        throw new IOException("Game packet received before authenticated frontend login completed");
                    }else if(ac.navro.proxy.network.backend.BackendStateSync.privatePacket(packet)
                            || ac.navro.proxy.network.protocol.BackendBridgeCodec.unsupportedClientPacket(codec,packet)) {
                        if(backend)state.consumeBackendSync(packet);
                        keep=false;
                    }else if (backend && rakNetEncryption != null && packet instanceof ServerToClientHandshakePacket handshake) {
                        if (!authenticated || rakNetCipher != null || backendHandshakeDeadline==0) throw new IOException("Unexpected RakNet encryption handshake");
                        rakNetCipher = rakNetEncryption.completeBatchHandshake(handshake.getJwt());
                        backendHandshakeDeadline = 0;
                        queueBackend(new ClientToServerHandshakePacket());
                        backendQueue.addAll(pendingBackendGame);pendingBackendGame.clear();pendingBackendGameBytes=0;
                        keep = false;
                    }else if(backend){
                        if(state.suppressVehicleMount(packet)){changed=true;continue;}
                        if (rakNetFrontend && !authenticated && !(packet instanceof NetworkSettingsPacket)
                                && !(packet instanceof DisconnectPacket))
                            throw new IOException("NetherNet backend sent game packets before frontend login completed");
                        if (rakNetFrontend && packet instanceof ServerToClientHandshakePacket)
                            throw new IOException("NetherNet backend must use its transport encryption");
                        if (packet instanceof StartGamePacket start && !runtimePalettes.isEmpty()
                                && !start.isBlockNetworkIdsHashed() && (start.getBlockPalette() == null || start.getBlockPalette().isEmpty())
                                && !runtimePalettes.containsKey(state.world().protocolVersion()) && !state.backendSync().hasRuntimePalette())
                            throw new IOException("No runtime block palette for protocol " + state.world().protocolVersion());
                        String violation=state.validateBackend(packet);
                        if(violation!=null)throw new IOException("Invalid backend packet: "+violation);
                        if(packet instanceof DisconnectPacket disconnect)
                            backendDisconnect=String.valueOf(disconnect.getReason())+": "+disconnect.getKickMessage();
                        if(packet instanceof NetworkSettingsPacket settings){
                            if(settings.getCompressionAlgorithm()!=PacketCompressionAlgorithm.ZLIB)
                                throw new IOException("NetherNet adapter requires ZLIB compression");
                            compressed=true;
                        }
                        if (packet instanceof NetworkStackLatencyPacket latency
                                && ac.navro.proxy.network.protocol.ClientSynchronization.supportsResponseBarrier(state.player().protocolVersion())
                                && ac.navro.proxy.network.protocol.ClientSynchronization.isLatencyBarrier(state.player().protocolVersion(), latency.isFromServer())) {
                            latency.setFromServer(true);
                        }
                        definitions.observeBackend(packet);
                        PacketCheckRunner.onPacketSent(state.player(),packet);
                        state.observeBackend(packet);state.onBackendPacketQueued(packet);
                        commandTableUpdate = observeCommandPermissions(packet);
                        if (packet instanceof AvailableCommandsPacket commands) {
                            if (detect) proxyCommandNames = state.proxyCommands()
                                    ? NavroCommand.advertise(commands) : Set.of();
                            if (operatorCommandTable && state.proxyCommands()) {
                                keep = permissions.isOperator();
                                commandTableVisible = keep;
                                if (!keep) withheldCommandTable = encodeFrame(commands);
                            }
                        }
                        if(keep&&(packet instanceof NetworkStackLatencyPacket||detect&&(
                                packet instanceof AvailableCommandsPacket && state.proxyCommands()
                                ||ac.navro.anticheat.prediction.vehicle.BoatParameters.boatPacket(state,packet)
                                ||state.vehicleHardSetback().guardingMounts()&&(packet instanceof AddEntityPacket||packet instanceof AddPlayerPacket)
                                ||
                                packet instanceof MovePlayerPacket move&&move.getRuntimeEntityId()==state.player().runtimeId()
                                ||packet instanceof SetEntityMotionPacket motion&&motion.getRuntimeEntityId()==state.player().runtimeId()
                                ||packet instanceof MovementEffectPacket effect&&effect.getEntityRuntimeId()==state.player().runtimeId())))
                            replacement=encodeFrame(packet);
                    }else{
                        if(forwardedPeer!=null&&!authenticated&&!(packet instanceof LoginPacket)
                                &&!(packet instanceof RequestNetworkSettingsPacket))
                            throw new IOException("NetherNet packet received before frontend login");




                        if (packet instanceof ClientCacheStatusPacket cache) {
                            cache.setSupported(false);
                            replacement=encodeFrame(packet);
                        }
                        if(packet instanceof LoginPacket login){
                            if (rakNetFrontend && !compressed && legacyFrontendEncoding==null) throw new IOException("RakNet login received before network settings");
                            var translated=verifyLogin(login);if(translated!=null)replacement=encodeFrame(translated);
                            if(!rakNetFrontend) {
                                beginBackendHandshake();
                            }
                        }
                        boolean ownLatency=packet instanceof NetworkStackLatencyPacket latency&&NetworkLatencyPackets.onPacket(state.player(),latency);
                        if(packet instanceof ServerboundLoadingScreenPacket loading)ServerChunkPackets.finishLoadingScreen(state.player(),loading);
                        if(detect){
                            keep=state.receiveClient(packet,8500)&&!ownLatency;
                            if(keep&&state.proxyCommands()&&packet instanceof CommandRequestPacket command&&identity!=null){
                                keep=!NavroCommand.handle(command.getCommand(),new NavroCommand.Sender(){
                                    public UUID identity(){return identity;}
                                    public String name(){return state.player().getName();}
                                    public boolean hasPermission(String node){return NetherNetAlerts.PERMISSIONS.hasPermission(identity,node,permissions.isOperator());}
                                    public void sendMessage(String message){NetherNetBatchSession.this.sendMessage(message);}
                                },NetherNetAlerts.ALERTS,NetherNetAlerts.commands(),proxyCommandNames);
                            }
                            if(state.player().disconnectRequested())keep=false;
                            if(keep){
                                state.onClientPacketForwarded(packet);
                                if(packet instanceof PlayerAuthInputPacket||packet instanceof InventoryTransactionPacket
                                        ||legacyFrontendEncoding!=null&&packet instanceof MovePlayerPacket)replacement=encodeFrame(packet);
                            }
                        }else{state.observeClient(packet);keep=!ownLatency;}
                        if (rakNetFrontend && packet instanceof LoginPacket login) {
                            if ((!compressed && legacyFrontendEncoding==null) || replacement == null)
                                throw new IOException("RakNet login requires negotiated settings and a private backend");
                            pendingFrontendLogin = replacement;
                            authenticated = false;
                            keep = false;
                        }
                    }
                }finally{ReferenceCountUtil.safeRelease(packet);}
                if(replacement!=null)changed=true;
                if(!keep){staged.remove(packet);changed=true;continue;}
                if (backend) {
                    batchAcknowledgments.addAll(takeAcknowledgments(packet));
                    if (packet instanceof NetworkStackLatencyPacket latency) {
                        if (ac.navro.proxy.network.protocol.ClientSynchronization.supportsResponseBarrier(state.player().protocolVersion())
                                && ac.navro.proxy.network.protocol.ClientSynchronization.isLatencyBarrier(state.player().protocolVersion(), latency.isFromServer())) {
                            publications.add(new PublishedMarker(NetworkLatencyPackets.sentId(state.player(), latency.getTimestamp()), false, List.of()));
                        }
                    } else gameData = true;
                }
                if(!backend&&(detect||rakNetEncryption!=null&&packet instanceof LoginPacket)){


                    byte[] bytes=replacement;
                    if(bytes==null){bytes=new byte[size];original.readBytes(bytes);}
                    queueBackendFrame(wrapFrame(bytes,true),packet instanceof LoginPacket);changed=true;
                }else{
                    VarInts.writeUnsignedInt(kept,replacement==null?size:replacement.length);
                    if(replacement==null)kept.writeBytes(original);else kept.writeBytes(replacement);
                    if (commandTableUpdate != null) {
                        VarInts.writeUnsignedInt(kept, commandTableUpdate.length);
                        kept.writeBytes(commandTableUpdate);
                        changed = true;
                    }
                }
            }
            if(state.player().disconnectRequested())backendQueue.clear();
            correctionAcknowledgments.commit();
            if (backend && ready() && (gameData || !batchAcknowledgments.isEmpty() || acknowledgments.hasPending())) {
                for (var acknowledgment : batchAcknowledgments) acknowledgments.markPending(acknowledgment);
                batchAcknowledgments = new ArrayList<>(acknowledgments.drainPending());
                if (state.player().usesEstimatedClientState()) {
                    if (!batchAcknowledgments.isEmpty()) localPublications.add(List.copyOf(batchAcknowledgments));
                } else {
                    appendClosingMarker(kept, batchAcknowledgments, publications);
                    changed = true;
                }
            }
            if(!changed && (legacyFrontendEncoding==null || legacyFrontendEncoding==legacyBackendEncoding))forwarded=batch;
            else if(!kept.isReadable())forwarded=null;
            else forwarded=wrapPayload(kept,!backend);
        }finally{stream.release();kept.release();}
        if (backend && forwarded != null && frontendCipher != null)
            forwarded = frontendCipher.encrypt(forwarded);
        if (!backend && forwarded != null && rakNetEncryption != null && rakNetCipher == null && backendHandshakeDeadline!=0) {
            queueBackendFrame(forwarded,false);forwarded=null;
        }
        if (!backend && forwarded != null && rakNetCipher != null)
            forwarded = rakNetCipher.encrypt(forwarded);
        return flush(forwarded,names,false, publications, localPublications);
    }
    private void sendDebugMessage(String message) {
        if(state.proxyCommands()) {
            if(NetherNetAlerts.PERMISSIONS.hasPermission(identity,"navro.debug",permissions.isOperator()))sendMessage(message);
        } else state.backendSync().sendDebugMessage(message);
    }

    private void sendProxyAlert(String message) { if(state.proxyCommands())sendMessage(message); }

    private byte[] observeCommandPermissions(BedrockPacket packet) throws Exception {
        boolean wasOperator = permissions.isOperator();
        permissions.observe(state.player(), packet);
        if (!operatorCommandTable || !state.proxyCommands()) return null;
        if (packet instanceof StartGamePacket) {
            withheldCommandTable = null;
            commandTableVisible = false;
            return null;
        }
        boolean isOperator = permissions.isOperator();
        if (isOperator == wasOperator) return null;
        if (isOperator && withheldCommandTable != null) {
            byte[] table = withheldCommandTable;
            withheldCommandTable = null;
            commandTableVisible = true;
            return table;
        }
        if (!isOperator && commandTableVisible) {
            commandTableVisible = false;
            return encodeFrame(new AvailableCommandsPacket());
        }
        return null;
    }


    public Result tick()throws Exception{
        checkHandshakeTimeouts();
        if(closed)throw new IOException("Session closed");
        localEstimates.drain();
        if(state.player().disconnectRequested())throw new IOException("Player disconnected by Navro punishment");
        if(detect&&authenticated&&ready()) state.placementTick();
        if(detect&&authenticated&&ready()&&!state.player().usesEstimatedClientState()) {
            var latency = state.player().getLatencyTracker();
            if(latency.hasInFlight() && System.currentTimeMillis()-latency.prevAcceptedTime>state.maxLatencyWait())
                state.player().requestDisconnect(state.configuredMessage("disconnect-timeout",Map.of()));
        }
        boolean keepalive = detect && authenticated && ready()
                && !state.player().getLatencyTracker().hasInFlight()
                && !acknowledgments.hasPending() && clientQueue.isEmpty();
        return flush(null,List.of(),keepalive, new ArrayList<>(), new ArrayList<>());
    }
    private List<Runnable> takeAcknowledgments(BedrockPacket packet) {
        var tasks = staged.remove(packet);
        return tasks == null ? List.of() : tasks;
    }

    private void appendClosingMarker(io.netty.buffer.ByteBuf payload, List<Runnable> tasks,
                                     List<PublishedMarker> publications) throws Exception {
        long id = ac.navro.anticheat.ack.BatchAcknowledgmentTransport.nextId();
        var marker = new NetworkStackLatencyPacket();
        marker.setTimestamp(NetworkLatencyPackets.wireTimestamp(state.player(), id));
        marker.setFromServer(true);
        byte[] frame = encodeFrame(marker);
        VarInts.writeUnsignedInt(payload, frame.length);
        payload.writeBytes(frame);
        publications.add(new PublishedMarker(id, true, List.copyOf(tasks)));
    }

    private Result flush(byte[] forwarded, List<String> names, boolean keepalive,
                         List<PublishedMarker> publications, List<List<Runnable>> localPublications) throws Exception {
        var extra = new ArrayList<byte[]>();
        var payload = Unpooled.buffer();
        try {
            var tasks = new ArrayList<Runnable>();


            for (ClientBatch batch : clientQueue) {
                payload.writeBytes(batch.payload());
                tasks.addAll(batch.acknowledgments());
            }
            clientQueue.clear();
            for (String message; (message = messages.poll()) != null;) {
                var packet = new TextPacket();packet.setType(TextPacket.Type.RAW);packet.setMessage(message);packet.setNeedsTranslation(false);
                packet.setSourceName("");packet.setXuid("");packet.setPlatformChatId("");
                byte[] frame = encodeFrame(packet);
                VarInts.writeUnsignedInt(payload, frame.length);payload.writeBytes(frame);
            }
            tasks.addAll(acknowledgments.drainPending());
            if (payload.isReadable() || !tasks.isEmpty()) {
                if (ready() && !state.player().disconnectRequested()) {
                    if (state.player().usesEstimatedClientState()) {
                        if (!tasks.isEmpty()) localPublications.add(List.copyOf(tasks));
                    } else appendClosingMarker(payload, tasks, publications);
                }
                if (payload.isReadable()) extra.add(wrapPayload(payload, false));
            }
            if (keepalive && !state.player().usesEstimatedClientState() && extra.isEmpty()) {
                payload.clear();
                appendClosingMarker(payload, List.of(), publications);
                extra.add(wrapPayload(payload, false));
            }
        } finally { payload.release(); }
        for(BedrockPacket packet;(packet=backendSyncQueue.poll())!=null;) {
            if(!closed&&!state.player().disconnectRequested())queueBackend(packet);
        }
        var upstream=List.copyOf(backendQueue);backendQueue.clear();
        if (rakNetCipher != null) upstream = upstream.stream().map(rakNetCipher::encrypt).toList();
        if (frontendCipher != null) extra.replaceAll(frontendCipher::encrypt);
        if (pendingFrontendCipher != null) {
            frontendCipher = pendingFrontendCipher;
            pendingFrontendCipher = null;
        }
        var result = new Result(forwarded,List.copyOf(extra),upstream,List.copyOf(names),authenticated);


        for (PublishedMarker marker : publications) {
            if (marker.ours()) state.player().getLatencyTracker().queueWithAcks(marker.id(), marker.acknowledgments());
            else state.player().getLatencyTracker().queue(marker.id(), false);
        }
        for (var published : localPublications) {
            localEstimates.enqueue(-1, () -> state.player().acceptLocalObservation(
                    () -> published.forEach(Runnable::run)),
                    () -> published.stream().anyMatch(ac.navro.anticheat.ack.EstimatedStateUpdate::blocksInput));
        }
        return result;
    }

    private void queueClient(BedrockPacket packet) {
        try {
            byte[] frame = encodeFrame(packet);
            var payload = Unpooled.buffer();
            try {
                VarInts.writeUnsignedInt(payload, frame.length);payload.writeBytes(frame);
                clientQueue.add(new ClientBatch(io.netty.buffer.ByteBufUtil.getBytes(payload),
                        state.player().usesEstimatedClientState()
                                ? acknowledgments.drainPending() : List.copyOf(takeAcknowledgments(packet))));
            } finally { payload.release(); }
        } catch (Exception failure) { throw new IllegalStateException("Cannot encode NetherNet correction", failure); }
    }
    private void queueBackend(BedrockPacket packet){try{queueBackendFrame(wrapFrame(encodeFrame(packet),true),packet instanceof LoginPacket);}catch(Exception e){throw new IllegalStateException("Cannot encode deferred NetherNet transaction",e);}}
    private void beginBackendHandshake() {
        if(rakNetEncryption!=null)backendHandshakeDeadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
    }
    private void checkHandshakeTimeouts() throws IOException {
        long now=System.nanoTime();
        if(!authenticated&&now>frontendLoginDeadline)throw new IOException("Frontend login handshake timed out");
        if(backendHandshakeDeadline!=0&&now>backendHandshakeDeadline)throw new IOException("Backend encryption handshake timed out");
    }
    private void queueBackendFrame(byte[] bytes,boolean login) throws IOException {
        if(!login&&rakNetEncryption!=null&&rakNetCipher==null&&authenticated&&backendHandshakeDeadline!=0) {
            if(pendingBackendGame.size()>=128||bytes.length>4*1024*1024-pendingBackendGameBytes)
                throw new IOException("Too much game data before backend encryption completed");
            pendingBackendGame.add(bytes);pendingBackendGameBytes+=bytes.length;
        } else backendQueue.add(bytes);
    }
    private void sendMessage(String message){
        messages.add(message);
    }
    private void kick(String reason){
        var packet=new DisconnectPacket();
        packet.setReason(org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason.KICKED);
        packet.setMessageSkipped(false);packet.setKickMessage(reason);
        backendQueue.clear();backendSyncQueue.clear();clientQueue.clear();messages.clear();staged.clear();acknowledgments.drainPending();
        queueClient(packet);
    }
    private LoginPacket verifyLogin(LoginPacket login)throws Exception{
        var loginCodec=SupportedCodecs.forProtocol(login.getProtocolVersion());
        if(loginCodec==null||loginCodec.getProtocolVersion()!=codec.getProtocolVersion())
            throw new IOException("Login protocol differs from the selected codec");
        if(authenticated||pendingFrontendLogin!=null||(!rakNetFrontend&&transportKey==null)
                ||login.getAuthPayload()==null||login.getAuthPayload().getAuthType()==AuthType.GUEST)
            throw new IOException("NetherNet login has no authenticated transport identity");
        var chain=loginChainValidator.validate(login.getAuthPayload());
        if(!chain.signed())throw new IOException("Invalid NetherNet login signature");
        boolean legacyCertificate = login.getProtocolVersion() < 944
                && login.getAuthPayload() instanceof org.cloudburstmc.protocol.bedrock.data.auth.CertificateChainPayload;
        if (rakNetEncryption != null && ((!legacyCertificate && login.getAuthPayload().getAuthType() != AuthType.FULL)
                || chain.identityClaims().extraData.xuid == null || !chain.identityClaims().extraData.xuid.matches("[0-9]{1,20}"))) {
            throw new IOException("RakNet forwarding requires a verified Xbox login with an XUID");
        }
        var key=chain.identityClaims().parsedIdentityPublicKey();
        if(!rakNetFrontend&&!MessageDigest.isEqual(key.getEncoded(),transportKey.getEncoded()))throw new IOException("NetherNet transport public key differs from login key");
        byte[] clientData=EncryptionUtils.verifyClientData(login.getClientJwt(),key);
        if(clientData==null)throw new IOException("Invalid NetherNet client data signature");
        var verified=ac.navro.proxy.network.protocol.LoginIdentity.fromVerifiedChain(chain);
        identity=verified.uuid();state.player().setName(verified.displayName());authenticated=true;
        state.setExemptionPermission(() -> NetherNetAlerts.PERMISSIONS.hasPermission(identity,"navro.exempt",false));
        try{state.player().setDeviceOs(com.google.gson.JsonParser.parseString(new String(clientData,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject().get("DeviceOS").getAsInt());}
        catch(RuntimeException e){state.player().setDeviceOs(-1);}
        if(detect){NetherNetAlerts.register(identity,alertRecipient);NetherNetAlerts.commands().attach(identity,state,this::sendDebugMessage);}
        if (rakNetEncryption == null && backendKey == null) return null;
        if(forwardedPeer!=null){
            String xuid=chain.identityClaims().extraData.xuid;
            if(xuid==null||!xuid.matches("[0-9]{1,20}"))throw new IOException("Verified login is missing a valid XUID");
            var data=com.google.gson.JsonParser.parseString(new String(clientData,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            data.addProperty("Waterdog_XUID",xuid);
            data.addProperty("Waterdog_IP",forwardedPeer.getHostAddress());
            clientData=data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        var translated = rakNetEncryption != null
                ? rakNetEncryption.login(login.getProtocolVersion(),verified,chain.rawIdentityClaims(),clientData)
                : ac.navro.proxy.network.protocol.PrivateBackendLogin.encode(login.getProtocolVersion(),verified,
                        chain.rawIdentityClaims(),clientData,backendKey);
        if (rakNetFrontend) {
            var keys = EncryptionUtils.createKeyPair();
            byte[] salt = EncryptionUtils.generateRandomToken();
            var handshake = new ServerToClientHandshakePacket();
            handshake.setJwt(EncryptionUtils.createHandshakeJwt(keys, salt));
            queueClient(handshake);
            pendingFrontendCipher = new ac.navro.proxy.network.protocol.RakNetBackendEncryption.BatchCipher(
                    EncryptionUtils.getSecretKey(keys.getPrivate(), key, salt), state.player().protocolVersion()>=428);
        }
        return translated;
    }
    private byte[] unpack(byte[] batch)throws IOException,DataFormatException{
        if(batch.length==0||batch.length>MAX_BATCH)throw new IOException("Invalid NetherNet batch length");
        if(!compressed)return batch;
        if(state.player().protocolVersion()<649)return ConnectionBatchSession.unpack(batch,ConnectionBatchSession.Encoding.RAW);
        int type=Byte.toUnsignedInt(batch[0]);
        if(type==255)return Arrays.copyOfRange(batch,1,batch.length);
        if(type!=0)throw new IOException("Unsupported NetherNet compression prefix "+type);
        var inflater=new Inflater(true);inflater.setInput(batch,1,batch.length-1);
        try(var out=new ByteArrayOutputStream()){
            byte[] block=new byte[8192];
            while(!inflater.finished()){
                int n=inflater.inflate(block);if(n==0)throw new IOException("Truncated/invalid NetherNet compressed batch");
                if(out.size()+n>MAX_BATCH)throw new IOException("NetherNet decompressed batch exceeds limit");out.write(block,0,n);
            }
            if(inflater.getRemaining()!=0)throw new IOException("Trailing NetherNet compressed data");return out.toByteArray();
        }finally{inflater.end();}
    }
    public byte[] encode(BedrockPacket packet)throws Exception{return wrapFrame(encodeFrame(packet));}
    private byte[] wrapFrame(byte[] frame) throws IOException { return wrapFrame(frame,false); }
    private byte[] wrapFrame(byte[] frame,boolean backend) throws IOException {
        var batch=Unpooled.buffer();try{
            VarInts.writeUnsignedInt(batch,frame.length);batch.writeBytes(frame);
            return wrapPayload(batch,backend);
        }finally{batch.release();}
    }
    private byte[] wrapPayload(io.netty.buffer.ByteBuf payload,boolean backend) throws IOException {
        if(legacyFrontendEncoding!=null)return ConnectionBatchSession.pack(payload,backend?legacyBackendEncoding:legacyFrontendEncoding);
        if(!compressed)return io.netty.buffer.ByteBufUtil.getBytes(payload);
        if(state.player().protocolVersion()<649)return ConnectionBatchSession.pack(payload,ConnectionBatchSession.Encoding.RAW);
        byte[] prefixed=new byte[payload.readableBytes()+1];prefixed[0]=(byte)255;
        payload.getBytes(payload.readerIndex(),prefixed,1,payload.readableBytes());return prefixed;
    }
    private byte[] encodeFrame(BedrockPacket packet)throws Exception{
        var frame=Unpooled.buffer();try{
            VarInts.writeUnsignedInt(frame,backendCodec.getPacketDefinition(packet.getClass()).getId());backendCodec.tryEncode(backendHelper,frame,packet);
            byte[] result=new byte[frame.readableBytes()];frame.readBytes(result);return result;
        }finally{frame.release();}
    }
    @Override public void close(){
        localEstimates.close();
        closed=true;pendingFrontendLogin=null;pendingBackendGame.clear();pendingBackendGameBytes=0;backendHandshakeDeadline=0;frontendCipher=null;pendingFrontendCipher=null;withheldCommandTable=null;state.closeBackendWorld();state.player().getLatencyTracker().close();staged.clear();acknowledgments.drainPending();clientQueue.clear();backendQueue.clear();backendSyncQueue.clear();messages.clear();
        if(identity!=null&&detect){NetherNetAlerts.remove(identity,alertRecipient);NetherNetAlerts.commands().detach(identity,state);}
    }
}
