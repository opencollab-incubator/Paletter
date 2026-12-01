package dev.opencollab.paletter.tools.capture.client;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import org.cloudburstmc.netty.channel.nethernet.NetherNetChannelFactory;
import org.cloudburstmc.netty.channel.nethernet.config.NetherChannelOption;
import org.cloudburstmc.netty.channel.nethernet.signaling.NetherNetHTTPClientSignaling;
import org.cloudburstmc.netty.channel.raknet.RakChannelFactory;
import org.cloudburstmc.netty.channel.raknet.config.RakChannelOption;
import org.cloudburstmc.protocol.bedrock.BedrockClientSession;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.data.command.CommandOriginData;
import org.cloudburstmc.protocol.bedrock.data.command.CommandOriginType;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemVersion;
import org.cloudburstmc.protocol.bedrock.netty.initializer.BedrockClientInitializer;
import org.cloudburstmc.protocol.bedrock.packet.AvailableEntityIdentifiersPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacketHandler;
import org.cloudburstmc.protocol.bedrock.packet.BiomeDefinitionListPacket;
import org.cloudburstmc.protocol.bedrock.packet.ClientToServerHandshakePacket;
import org.cloudburstmc.protocol.bedrock.packet.CommandOutputPacket;
import org.cloudburstmc.protocol.bedrock.packet.CommandRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.CraftingDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.CreativeContentPacket;
import org.cloudburstmc.protocol.bedrock.packet.DisconnectPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryContentPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventorySlotPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemComponentPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.PacketViolationWarningPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetLocalPlayerAsInitializedPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestChunkRadiusPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackClientResponsePacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePackStackPacket;
import org.cloudburstmc.protocol.bedrock.packet.ResourcePacksInfoPacket;
import org.cloudburstmc.protocol.bedrock.packet.ServerToClientHandshakePacket;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.cloudburstmc.protocol.bedrock.packet.TrimDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateSubChunkBlocksPacket;
import org.cloudburstmc.protocol.bedrock.packet.VoxelShapesPacket;
import org.cloudburstmc.protocol.common.DefinitionRegistry;
import org.cloudburstmc.protocol.common.PacketSignal;

import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.UUID;

/**
 * A minimal headless Bedrock client: logs in (offline), accepts the resource pack negotiation without downloading
 * anything and records the registry packets the server sends after start game. It never spawns or moves.
 */
public final class CaptureClient {

    /** Everything recorded from one session. Packets are kept as decoded, nothing is post processed. */
    public static final class Result {
        public StartGamePacket startGame;
        public final List<ItemDefinition> items = new ArrayList<>();
        public CreativeContentPacket creative;
        public AvailableEntityIdentifiersPacket entityIdentifiers;
        public BiomeDefinitionListPacket biomes;
        public CraftingDataPacket crafting;
        public TrimDataPacket trim;
        /** The voxel shape registry (protocol 924 and later); BDS sends it before start game. */
        public VoxelShapesPacket voxelShapes;
        public ResourcePacksInfoPacket packsInfo;
        public ResourcePackStackPacket packStack;
        public final Map<String, Integer> packetCounts = new TreeMap<>();
        /**
         * Every packet of the session in the order it was received ({@code <- Name}) or sent ({@code -> Name}); sends are
         * listed when they are queued. What BDS sent in which order, not what a client requires (unverified, no client test).
         * This client never sends {@code SetLocalPlayerAsInitialized}, so the order after start game also depends on its chunk
         * radius and sub-chunk requests. One run of a one-off capture (BDS 1.26.63.1) gave, before start game:
         * NetworkSettings, ServerToClientHandshake, PlayStatus (login success), ResourcePacksInfo, ResourcePackStack,
         * LevelEventGeneric, PlayerList, SyncWorldClocks, JigsawStructureData, VoxelShapes; after it: 13 SyncEntityProperty,
         * ItemComponent, SetSpawnPosition, SyncWorldClocks, SetDifficulty, SetCommandsEnabled, UpdateAdventureSettings,
         * UpdateAbilities, GameRulesChanged, PlayerList, UpdateAbilities, BiomeDefinitionList, AvailableEntityIdentifiers,
         * PlayerFog, CameraPresets, CameraAimAssistPresets, CameraSpline, UpdateAttributes, CreativeContent, TrimData,
         * 4 InventoryContent, PlayerHotbar, CraftingData, AvailableCommands, 3 Respawn, NetworkChunkPublisherUpdate, then
         * the level chunks.
         */
        public final List<String> packetOrder = new java.util.concurrent.CopyOnWriteArrayList<>();
        /** The index of the start game packet in {@link #packetOrder}, or -1. */
        public volatile int startGameIndex = -1;
        /** What {@code /give} answered per requested identifier ({@link CaptureClient#give}); an identifier the server did not answer for is absent. */
        public final Map<String, GiveCapture.Given> gives = new ConcurrentHashMap<>();
        /** The gives were cut short (too many gives in a row without an answer, no spawn, or the deadline): the answers are partial. */
        public volatile boolean givesAborted;
        /**
         * With {@link CaptureClient#holdUntil}: the runtime id of the last block update of each position, layer 0 only (block update and
         * sub-chunk block update packets), by {@code "x y z"}.
         */
        public final Map<String, Integer> blockUpdates = new ConcurrentHashMap<>();
    }

    private final BedrockCodec codec;
    private final InetSocketAddress address;
    private final LoginChain login = new LoginChain("PaletterCapture");
    private final Result result = new Result();
    private final CompletableFuture<Result> done = new CompletableFuture<>();
    private final Map<Integer, ItemDefinition> itemsById = new ConcurrentHashMap<>();
    private volatile long completeAt = Long.MAX_VALUE;
    /** When start game, the item registry and the creative content were all there (0 before). */
    private volatile long readyAt;
    private static final long GIVE_ANSWER_MILLIS = 3000;
    private static final long GIVE_START_MILLIS = 10_000;
    private final Deque<String> giveQueue = new ArrayDeque<>();
    private static final int MAX_MISSES = 5;
    private String giving;
    /** The item the data says for a block identifier, to verify an answer against. */
    private Map<String, String> dataItems = Map.of();
    private long givingSince;
    private boolean clearing;
    private int misses;
    /** The items of the player's inventory slots as last seen: an answer is a slot that changed. */
    private final Map<Integer, ItemData> inventory = new java.util.HashMap<>();
    private boolean giveStarted;
    private Consumer<BedrockPacket> giveSender;
    private volatile boolean givesDone = true;

    private final boolean netherNet;
    /** With it, the client spawns and stays until it holds ({@link #holdUntil}); null for a capture of the join sequence only. */
    private volatile java.util.function.BooleanSupplier hold;

    public CaptureClient(BedrockCodec codec, InetSocketAddress address) {
        this(codec, address, false);
    }

    /**
     * @param netherNet connect over NetherNet (HTTP signaling on the address, then WebRTC) instead of RakNet
     */
    public CaptureClient(BedrockCodec codec, InetSocketAddress address, boolean netherNet) {
        this.codec = codec;
        this.address = address;
        this.netherNet = netherNet;
    }

    /**
     * Identifiers (blocks and items) to {@code /give @s} once the player has spawned, one at a time, recording the item of the inventory
     * slot packet that answers each, or that a command error answered ({@link GiveCapture.Given#rejected}) ({@link Result#gives}). The capture completes after the last answer; one that does not come within a few seconds
     * (or no spawn) leaves its block unanswered, it never fails the capture. The server must let the player run commands.
     */
    public CaptureClient give(List<String> identifiers) {
        return give(identifiers, Map.of());
    }

    /**
     * {@link #give(List)} with the item the data says for each block identifier: an answer is recorded only if its item is the
     * identifier given or that item; any other item (a late answer of an earlier give, say) is ignored, so the give stays unverified.
     */
    public CaptureClient give(List<String> identifiers, Map<String, String> blockItems) {
        giveQueue.addAll(identifiers);
        dataItems = blockItems;
        givesDone = identifiers.isEmpty();
        return this;
    }

    /**
     * Spawns the player and stays connected until {@code until} holds (something on the server side, such as a script that changes
     * the world around the player, is done), recording the block updates meanwhile ({@link Result#blockUpdates}). The capture then
     * completes after a short wait for the packets still under way.
     */
    public CaptureClient holdUntil(java.util.function.BooleanSupplier until) {
        this.hold = until;
        return this;
    }

    public Result run(long timeoutSeconds) throws Exception {
        EventLoopGroup group = new NioEventLoopGroup(1);
        try {
            Bootstrap bootstrap = new Bootstrap().group(group);
            if (netherNet) {
                bootstrap.channelFactory(NetherNetChannelFactory.client(NetherNetHTTPClientSignaling::new))
                    .option(NetherChannelOption.NETHER_CLIENT_HANDSHAKE_TIMEOUT_MS, 15_000)
                    // A self signed identity for the offer (BDS refuses unsigned offers with MultiplayerDisabled), with
                    // the login chain's key: BDS binds the chain to the transport identity (NOT_AUTHENTICATED otherwise)
                    .option(NetherChannelOption.NETHER_CLIENT_IDENTITY, NetherNet.identity(login.keyPair(), login.name()));
            } else {
                bootstrap.channelFactory(RakChannelFactory.client(NioDatagramChannel.class))
                    .option(RakChannelOption.RAK_PROTOCOL_VERSION, codec.getRaknetProtocolVersion())
                    .option(RakChannelOption.RAK_ORDERING_CHANNELS, 1)
                    .option(RakChannelOption.RAK_SESSION_TIMEOUT, 10_000L);
            }
            Channel channel = bootstrap
                .handler(new BedrockClientInitializer() {
                    @Override
                    protected void preInitChannel(Channel channel) throws Exception {
                        if (netherNet) {
                            NetherNet.preInitChannel(channel);
                        } else {
                            super.preInitChannel(channel);
                        }
                    }

                    @Override
                    protected void initPacketCodec(Channel channel) throws Exception {
                        if (netherNet) {
                            NetherNet.initPacketCodec(channel);
                        } else {
                            super.initPacketCodec(channel);
                        }
                    }

                    @Override
                    protected void postInitChannel(Channel channel) throws Exception {
                        super.postInitChannel(channel);
                        if (netherNet) {
                            NetherNet.postInitChannel(channel);
                        }
                    }

                    @Override
                    protected org.cloudburstmc.protocol.bedrock.BedrockPeer createPeer(Channel channel) {
                        return netherNet ? NetherNet.peer(channel, this::createSession) : super.createPeer(channel);
                    }

                    @Override
                    protected void initSession(BedrockClientSession session) {
                        session.setCodec(codec);
                        // A local BDS the tools started: no list or size limits, so a large add-on world (e.g. 10k+ command enum
                        // values) never fails a packet's decode
                        session.getPeer().getCodecHelper().setEncodingSettings(org.cloudburstmc.protocol.bedrock.data.EncodingSettings.UNLIMITED);
                        session.getPeer().getCodecHelper().setItemDefinitions(new ItemRegistry());
                        session.getPeer().getCodecHelper().setBlockDefinitions(new AnyBlockRegistry());
                        session.setPacketHandler(new Handler(session));
                        RequestNetworkSettingsPacket request = new RequestNetworkSettingsPacket();
                        request.setProtocolVersion(codec.getProtocolVersion());
                        send(session, request, true);
                    }
                })
                .connect(address)
                .syncUninterruptibly()
                .channel();

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
            while (!done.isDone()) {
                giveTimeouts(System.currentTimeMillis());
                if (hold != null && readyAt != 0 && completeAt == Long.MAX_VALUE && hold.getAsBoolean()) {
                    // The packets of the last changes may still be under way
                    completeAt = System.currentTimeMillis() + 3000;
                }
                if (System.currentTimeMillis() >= completeAt) {
                    done.complete(result);
                    break;
                }
                if (System.nanoTime() > deadline) {
                    if (readyAt != 0) {
                        // Only the gives are still going: what they answered so far is written, the rest stays unverified
                        System.out.println("  timed out with " + result.gives.size() + " gives answered");
                        result.givesAborted |= !givesDone;
                        done.complete(result);
                        break;
                    }
                    done.completeExceptionally(new TimeoutException("Timed out; received so far: " + result.packetCounts));
                    break;
                }
                Thread.sleep(50);
            }
            channel.close().awaitUninterruptibly(2, TimeUnit.SECONDS);
            return done.get();
        } finally {
            group.shutdownGracefully(0, 1, TimeUnit.SECONDS);
        }
    }

    private void send(BedrockClientSession session, BedrockPacket packet, boolean immediately) {
        result.packetOrder.add("-> " + packet.getClass().getSimpleName());
        if (immediately) {
            session.sendPacketImmediately(packet);
        } else {
            session.sendPacket(packet);
        }
    }

    private void checkComplete() {
        if (result.startGame != null && !result.items.isEmpty() && result.creative != null) {
            if (readyAt == 0) {
                readyAt = System.currentTimeMillis();
            }
            if (givesDone && hold == null && completeAt == Long.MAX_VALUE) {
                // Give the server a moment for the remaining packets of the join sequence (biomes, recipes, ...)
                completeAt = System.currentTimeMillis() + 3000;
            }
        }
    }

    /** Sends the next {@code /give}, or ends the gives. */
    private synchronized void giveNext() {
        giving = giveQueue.poll();
        if (giving == null) {
            givesDone = true;
            checkComplete();
            return;
        }
        givingSince = System.currentTimeMillis();
        CommandRequestPacket command = new CommandRequestPacket();
        command.setCommand("/give @s " + giving + " 1");
        command.setCommandOriginData(new CommandOriginData(CommandOriginType.PLAYER, UUID.randomUUID(), "", 0));
        giveSender.accept(command);
    }

    /** The player spawned: the gives start, with {@code sender} sending the packets. */
    synchronized void startGives(long runtimeEntityId, Consumer<BedrockPacket> sender) {
        if (givesDone || giveStarted) {
            return;
        }
        SetLocalPlayerAsInitializedPacket initialized = new SetLocalPlayerAsInitializedPacket();
        initialized.setRuntimeEntityId(runtimeEntityId);
        sender.accept(initialized);
        giveSender = sender;
        giveStarted = true;
        giveNext();
    }

    Result result() {
        return result;
    }

    /**
     * An inventory slot of the player, from a slot packet or from an inventory content packet (BDS answers a give with either): the
     * answer to the current give if the slot holds an item that differs from what it held before.
     */
    private void inventoryItem(int slot, ItemData item) {
        boolean changed = item.getDefinition() != null && item.getDefinition().getRuntimeId() != 0 && !same(item, inventory.get(slot));
        inventory.put(slot, item);
        // Slot changes while no give is current (after a timeout, until the clear is done) belong to an earlier give
        if (giving != null && changed) {
            String identifier = item.getDefinition().getIdentifier();
            if (identifier.equals(giving) || identifier.equals(dataItems.get(giving))) {
                answered(new GiveCapture.Given(identifier, slot));
            }
        }
    }

    private static boolean same(ItemData item, ItemData before) {
        return before != null && before.getDefinition() != null && before.getDefinition().getRuntimeId() == item.getDefinition().getRuntimeId()
            && before.getCount() == item.getCount();
    }

    synchronized void inventorySlot(InventorySlotPacket packet) {
        if (packet.getContainerId() == ContainerId.INVENTORY) {
            inventoryItem(packet.getSlot(), packet.getItem());
        }
    }

    synchronized void inventoryContent(InventoryContentPacket packet) {
        if (packet.getContainerId() == ContainerId.INVENTORY) {
            List<ItemData> contents = packet.getContents();
            for (int slot = 0; slot < contents.size(); slot++) {
                inventoryItem(slot, contents.get(slot));
            }
        }
    }

    /** The current give is answered: an item is cleared again (the inventory has 36 slots, there are hundreds of gives), a rejection is not. */
    private void answered(GiveCapture.Given given) {
        result.gives.put(giving, given);
        giving = null;
        misses = 0;
        if (given.rejected()) {
            giveNext();
        } else {
            sendClear();
        }
    }

    /** Clears the inventory; the output of the clear ends it ({@link #commandOutput}), and no give is current until then. */
    private void sendClear() {
        clearing = true;
        givingSince = System.currentTimeMillis();
        CommandRequestPacket command = new CommandRequestPacket();
        command.setCommand("/clear @s");
        command.setCommandOriginData(new CommandOriginData(CommandOriginType.PLAYER, UUID.randomUUID(), "", 0));
        giveSender.accept(command);
    }

    /** A command error is the answer to the current give: the server rejected the identifier. The output of the clear ends the clear. */
    synchronized void commandOutput(CommandOutputPacket packet) {
        if (clearing) {
            clearing = false;
            giveNext();
        } else if (giving != null && packet.getSuccessCount() == 0) {
            answered(GiveCapture.Given.REJECTED);
        }
    }

    /**
     * Gives up on a give or a clear that is not answered in time, on all the gives after {@link #MAX_MISSES} gives in a row without an
     * answer (the server does not answer them in a way this client knows), or on all of them if the player never spawned.
     */
    synchronized void giveTimeouts(long now) {
        if (givesDone) {
            return;
        }
        if (giveStarted) {
            if (now - givingSince > GIVE_ANSWER_MILLIS) {
                if (clearing) {
                    // The clear was not answered either: go on
                    clearing = false;
                    giveNext();
                } else {
                    // The give stays unanswered; its answer can still come, so clear and wait for the clear's output before the
                    // next give, with no give current meanwhile (a slot change in between is not recorded against the next one)
                    giving = null;
                    if (++misses >= MAX_MISSES) {
                        giveQueue.clear();
                        result.givesAborted = true;
                    }
                    sendClear();
                }
            }
        } else if (readyAt != 0 && now - readyAt > GIVE_START_MILLIS) {
            result.givesAborted = true;
            giveQueue.clear();
            givesDone = true;
            checkComplete();
        }
    }

    private final class Handler implements BedrockPacketHandler {
        private final BedrockClientSession session;

        Handler(BedrockClientSession session) {
            this.session = session;
        }

        @Override
        public PacketSignal handlePacket(BedrockPacket packet) {
            result.packetCounts.merge(packet.getClass().getSimpleName(), 1, Integer::sum);
            if (packet instanceof StartGamePacket) {
                result.startGameIndex = result.packetOrder.size();
            }
            result.packetOrder.add("<- " + packet.getClass().getSimpleName());
            try {
                return packet.handle(this);
            } catch (Exception e) {
                done.completeExceptionally(e);
                return PacketSignal.HANDLED;
            }
        }

        @Override
        public PacketSignal handle(NetworkSettingsPacket packet) {
            session.setCompression(packet.getCompressionAlgorithm());
            try {
                send(session, login.loginPacket(codec.getProtocolVersion(),
                    address.getHostString() + ":" + address.getPort(), codec.getMinecraftVersion()), true);
            } catch (Exception e) {
                done.completeExceptionally(e);
            }
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(ServerToClientHandshakePacket packet) {
            try {
                session.enableEncryption(login.handshakeKey(packet.getJwt()));
            } catch (Exception e) {
                done.completeExceptionally(e);
                return PacketSignal.HANDLED;
            }
            send(session, new ClientToServerHandshakePacket(), true);
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(PlayStatusPacket packet) {
            System.out.println("  play status " + packet.getStatus());
            if (packet.getStatus() == PlayStatusPacket.Status.PLAYER_SPAWN) {
                if (hold != null) {
                    // Spawned: the server's player spawn event fires
                    SetLocalPlayerAsInitializedPacket initialized = new SetLocalPlayerAsInitializedPacket();
                    initialized.setRuntimeEntityId(result.startGame.getRuntimeEntityId());
                    send(session, initialized, false);
                }
                startGives(result.startGame.getRuntimeEntityId(), toSend -> send(session, toSend, false));
            }
            if (packet.getStatus() != PlayStatusPacket.Status.LOGIN_SUCCESS && packet.getStatus() != PlayStatusPacket.Status.PLAYER_SPAWN) {
                done.completeExceptionally(new IllegalStateException("Login failed: " + packet.getStatus()));
            }
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(PacketViolationWarningPacket packet) {
            System.out.println("  server reports packet violation: " + packet);
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(DisconnectPacket packet) {
            done.completeExceptionally(new IllegalStateException("Disconnected: " + packet.getReason() + " " + packet.getKickMessage()));
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(ResourcePacksInfoPacket packet) {
            result.packsInfo = packet;
            // We have none of them, but claiming to have all skips the download
            ResourcePackClientResponsePacket response = new ResourcePackClientResponsePacket();
            response.setStatus(ResourcePackClientResponsePacket.Status.HAVE_ALL_PACKS);
            send(session, response, false);
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(ResourcePackStackPacket packet) {
            result.packStack = packet;
            ResourcePackClientResponsePacket response = new ResourcePackClientResponsePacket();
            response.setStatus(ResourcePackClientResponsePacket.Status.COMPLETED);
            send(session, response, false);
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(StartGamePacket packet) {
            result.startGame = packet;
            RequestChunkRadiusPacket radius = new RequestChunkRadiusPacket();
            radius.setRadius(2);
            radius.setMaxRadius(2);
            send(session, radius, false);
            checkComplete();
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(CommandOutputPacket packet) {
            commandOutput(packet);
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(InventorySlotPacket packet) {
            inventorySlot(packet);
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(InventoryContentPacket packet) {
            inventoryContent(packet);
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(ItemComponentPacket packet) {
            result.items.addAll(packet.getItems());
            for (ItemDefinition item : packet.getItems()) {
                itemsById.put(item.getRuntimeId(), item);
            }
            checkComplete();
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(CreativeContentPacket packet) {
            result.creative = packet;
            checkComplete();
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(AvailableEntityIdentifiersPacket packet) {
            result.entityIdentifiers = packet;
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(BiomeDefinitionListPacket packet) {
            result.biomes = packet;
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(CraftingDataPacket packet) {
            result.crafting = packet;
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(TrimDataPacket packet) {
            result.trim = packet;
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(VoxelShapesPacket packet) {
            result.voxelShapes = packet;
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(UpdateBlockPacket packet) {
            if (packet.getDataLayer() == 0) {
                blockUpdate(packet.getBlockPosition(), packet.getDefinition());
            }
            return PacketSignal.HANDLED;
        }

        @Override
        public PacketSignal handle(UpdateSubChunkBlocksPacket packet) {
            packet.getStandardBlocks().forEach(entry -> blockUpdate(entry.getPosition(), entry.getDefinition()));
            return PacketSignal.HANDLED;
        }

        private void blockUpdate(org.cloudburstmc.math.vector.Vector3i position, BlockDefinition block) {
            if (hold != null && block != null) {
                result.blockUpdates.put(position.getX() + " " + position.getY() + " " + position.getZ(), block.getRuntimeId());
            }
        }

        @Override
        public void onDisconnect(CharSequence reason) {
            if (!done.isDone() && completeAt == Long.MAX_VALUE) {
                done.completeExceptionally(new IllegalStateException("Connection closed: " + reason));
            }
        }
    }

    /** Item definitions as the item registry packet announced them; unknown ids decode as placeholders. */
    private final class ItemRegistry implements DefinitionRegistry<ItemDefinition> {
        @Override
        public ItemDefinition getDefinition(int runtimeId) {
            ItemDefinition definition = itemsById.get(runtimeId);
            return definition != null ? definition
                : new SimpleItemDefinition("unknown:" + runtimeId, runtimeId, ItemVersion.LEGACY, false, null);
        }

        @Override
        public ItemDefinition getDefinition(String identifier) {
            for (ItemDefinition definition : itemsById.values()) {
                if (definition.getIdentifier().equals(identifier)) {
                    return definition;
                }
            }
            return new SimpleItemDefinition(identifier, -1, ItemVersion.LEGACY, false, null);
        }

        @Override
        public boolean isRegistered(ItemDefinition definition) {
            return true;
        }
    }

    /** Keeps block runtime ids (hashes on BDS with block-network-ids-are-hashes=true) as they are. */
    record RawBlock(int runtimeId) implements BlockDefinition {
        @Override
        public int getRuntimeId() {
            return runtimeId;
        }
    }

    private static final class AnyBlockRegistry implements DefinitionRegistry<BlockDefinition> {
        @Override
        public BlockDefinition getDefinition(int runtimeId) {
            return new RawBlock(runtimeId);
        }

        @Override
        public boolean isRegistered(BlockDefinition definition) {
            return true;
        }
    }
}
