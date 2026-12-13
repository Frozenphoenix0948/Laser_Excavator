package de.balto.laserexcavator.network.excavator;

import de.balto.laserexcavator.block.excavator.ExcavatorBlockSyncBatcher;
import de.balto.laserexcavator.client.ExcavatorClientBlockUpdates;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals;
import de.balto.laserexcavator.config.LaserExcavatorConfig;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Batch visual events by tracking chunk and excavator across server ticks. Relative signed positions
 * preserve exact target blocks; batching affects delivery time only.
 */
public final class ExcavatorNetworking {
    private static final Map<ServerLevel, Map<ChunkPos, PendingChunkVisuals>> PENDING_VISUALS_BY_LEVEL = new IdentityHashMap<>();

    private ExcavatorNetworking() {}

    private static final String PROTOCOL_VERSION = "9";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation("laserexcavator", "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    public static void sendToPlayer(net.minecraft.server.level.ServerPlayer player, ExcavatorSectionBlockUpdatePayload payload) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), payload);
    }

    public static void sendToPlayer(net.minecraft.server.level.ServerPlayer player, ExcavatorMultiSectionBlockUpdatePayload payload) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), payload);
    }

    public static void registerPackets() {
        CHANNEL.messageBuilder(ExcavatorMultiSectionBlockUpdatePayload.class, 2, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ExcavatorMultiSectionBlockUpdatePayload::encode)
                .decoder(ExcavatorMultiSectionBlockUpdatePayload::decode)
                .consumerMainThread((payload, ctx) -> {
                    for (ExcavatorSectionBlockUpdatePayload section : payload.sections())
                        ExcavatorClientBlockUpdates.applySectionRemovals(section);
                    ctx.get().setPacketHandled(true);
                })
                .add();
        CHANNEL.messageBuilder(ExcavatorSectionBlockUpdatePayload.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ExcavatorSectionBlockUpdatePayload::encode)
                .decoder(ExcavatorSectionBlockUpdatePayload::decode)
                .consumerMainThread((payload, ctx) -> {
                    ExcavatorClientBlockUpdates.applySectionRemovals(payload);
                    ctx.get().setPacketHandled(true);
                })
                .add();

        CHANNEL.messageBuilder(ExcavatorLaserBatchPayload.class, 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ExcavatorLaserBatchPayload::encode)
                .decoder(ExcavatorLaserBatchPayload::decode)
                .consumerMainThread((payload, ctx) -> {
                    ExcavatorClientVisuals.enqueueLaserBatch(payload);
                    ctx.get().setPacketHandled(true);
                })
                .add();
        CHANNEL.messageBuilder(ExcavatorTransportBatchPayload.class, 4, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ExcavatorTransportBatchPayload::encode)
                .decoder(ExcavatorTransportBatchPayload::decode)
                .consumerMainThread((payload, ctx) -> {
                    ExcavatorClientVisuals.enqueueTransportBatch(payload);
                    ctx.get().setPacketHandled(true);
                })
                .add();
    }

    public static void onServerTickPost(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        long postProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.SERVER_POST_TICK);
        try {
            MinecraftServer server = event.getServer();
            long blockSyncProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.BLOCK_SYNC_FLUSH);
            ExcavatorBlockSyncBatcher.flushDueSections(server);
            ExcavatorProfiler.end(ExcavatorProfiler.Section.BLOCK_SYNC_FLUSH, blockSyncProfile);

            long visualFlushProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.VISUAL_BATCH_FLUSH);
            flushQueuedVisuals(server);
            ExcavatorProfiler.end(ExcavatorProfiler.Section.VISUAL_BATCH_FLUSH, visualFlushProfile);
        } finally {
            ExcavatorProfiler.end(ExcavatorProfiler.Section.SERVER_POST_TICK, postProfile);
        }
    }

    public static void clearPendingVisuals() {
        PENDING_VISUALS_BY_LEVEL.clear();
    }

    public static void sendLaserStart(
            ServerLevel level,
            BlockPos excavatorPos,
            BlockPos targetPos
    ) {
        if (LaserExcavatorConfig.suppressVisualNetworkPayloads()) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.NETWORK_DEBUG_LASER_EVENTS_SUPPRESSED);
            return;
        }

        PendingChunkVisuals pendingChunk = getOrCreatePendingChunk(level, excavatorPos);
        PendingExcavatorVisuals excavatorVisuals = pendingChunk.getOrCreateExcavatorVisuals(excavatorPos);
        excavatorVisuals.lasers.add(new QueuedLaser(
                targetPos.immutable(),
                level.getGameTime()
        ));
        pendingChunk.eventCount++;
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.LASER_VISUAL_EVENTS_QUEUED);
    }

    public static void sendTransportStart(
            ServerLevel level,
            BlockPos excavatorPos,
            BlockPos sourcePos,
            ItemStack visualStack,
            int totalDurationTicks,
            int forceFieldY
    ) {
        if (visualStack.isEmpty()) return;
        if (LaserExcavatorConfig.suppressVisualNetworkPayloads()) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.NETWORK_DEBUG_TRANSPORT_EVENTS_SUPPRESSED);
            return;
        }

        ItemStack visualStackCopy = visualStack.copy();
        visualStackCopy.setCount(1);

        PendingChunkVisuals pendingChunk = getOrCreatePendingChunk(level, excavatorPos);
        PendingExcavatorVisuals excavatorVisuals = pendingChunk.getOrCreateExcavatorVisuals(excavatorPos);
        excavatorVisuals.transports.add(new QueuedTransport(
                sourcePos.immutable(),
                visualStackCopy,
                Math.max(1, totalDurationTicks),
                forceFieldY,
                level.getGameTime()
        ));
        pendingChunk.eventCount++;
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.TRANSPORT_VISUAL_EVENTS_QUEUED);
    }

    private static PendingChunkVisuals getOrCreatePendingChunk(ServerLevel level, BlockPos excavatorPos) {
        Map<ChunkPos, PendingChunkVisuals> byChunk = PENDING_VISUALS_BY_LEVEL.computeIfAbsent(level, ignored -> new HashMap<>());
        ChunkPos chunkPos = new ChunkPos(excavatorPos.getX() >> 4, excavatorPos.getZ() >> 4);
        return byChunk.computeIfAbsent(chunkPos, ignored -> new PendingChunkVisuals(level.getGameTime()));
    }

    private static void flushQueuedVisuals(MinecraftServer server) {
        if (LaserExcavatorConfig.suppressVisualNetworkPayloads()) {
            long dropped = 0L;
            for (Map<ChunkPos, PendingChunkVisuals> byChunk : PENDING_VISUALS_BY_LEVEL.values()) {
                for (PendingChunkVisuals pending : byChunk.values()) {
                    dropped += pending.eventCount;
                }
            }
            PENDING_VISUALS_BY_LEVEL.clear();
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.NETWORK_DEBUG_PENDING_VISUAL_EVENTS_DROPPED, dropped);
            return;
        }

        int batchTicks = Math.max(1, LaserExcavatorConfig.VISUAL_BATCH_TICKS.get());
        int maxEvents = Math.min(
                ExcavatorLaserBatchPayload.MAX_EVENTS,
                Math.max(1, LaserExcavatorConfig.VISUAL_BATCH_MAX_EVENTS.get())
        );

        for (ServerLevel level : server.getAllLevels()) {
            Map<ChunkPos, PendingChunkVisuals> byChunk = PENDING_VISUALS_BY_LEVEL.get(level);
            if (byChunk == null || byChunk.isEmpty()) continue;

            long now = level.getGameTime();
            var iterator = byChunk.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<ChunkPos, PendingChunkVisuals> entry = iterator.next();
                PendingChunkVisuals pending = entry.getValue();

                boolean dueToEventCap = pending.eventCount >= maxEvents;
                boolean dueToInterval = now - pending.firstQueuedGameTime >= batchTicks - 1L;
                if (!dueToEventCap && !dueToInterval) continue;

                if (dueToEventCap) {
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.VISUAL_BATCH_CAP_FLUSHES);
                } else {
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.VISUAL_BATCH_INTERVAL_FLUSHES);
                }

                sendChunkBatches(level, entry.getKey(), pending, now, maxEvents);
                iterator.remove();
            }

            if (byChunk.isEmpty()) {
                PENDING_VISUALS_BY_LEVEL.remove(level);
            }
        }
    }

    private static void sendChunkBatches(
            ServerLevel level, ChunkPos chunkPos, PendingChunkVisuals pending,
            long flushGameTime, int maxEvents
    ) {
        // Flush bounded payloads per chunk; never exceed event or size limits.
        sendLaserBatches(level, chunkPos, pending, flushGameTime, maxEvents);
        sendTransportBatches(level, chunkPos, pending, flushGameTime, maxEvents);
    }

    private static void sendLaserBatches(ServerLevel level, ChunkPos chunkPos,
                                         PendingChunkVisuals pending, long now, int maxEvents) {
        List<LaserSlice> slices = new ArrayList<>();
        int batchCount = 0;
        for (var group : pending.byExcavator.entrySet()) {
            var lasers = group.getValue().lasers;
            int index = 0;
            while (index < lasers.size()) {
                if (batchCount == maxEvents) {
                    sendLaserPayload(level, chunkPos, now, slices, batchCount);
                    slices = new ArrayList<>();
                    batchCount = 0;
                }
                int take = Math.min(maxEvents - batchCount, lasers.size() - index);
                slices.add(new LaserSlice(group.getKey(), lasers, index, take));
                index += take;
                batchCount += take;
            }
        }
        if (batchCount > 0) sendLaserPayload(level, chunkPos, now, slices, batchCount);
    }

    private static void sendTransportBatches(ServerLevel level, ChunkPos chunkPos,
                                             PendingChunkVisuals pending, long now, int maxEvents) {
        List<TransportSlice> slices = new ArrayList<>();
        int batchCount = 0;
        for (var group : pending.byExcavator.entrySet()) {
            var transports = group.getValue().transports;
            int index = 0;
            while (index < transports.size()) {
                if (batchCount == maxEvents) {
                    sendTransportPayload(level, chunkPos, now, slices, batchCount);
                    slices = new ArrayList<>();
                    batchCount = 0;
                }
                int take = Math.min(maxEvents - batchCount, transports.size() - index);
                slices.add(new TransportSlice(group.getKey(), transports, index, take));
                index += take;
                batchCount += take;
            }
        }
        if (batchCount > 0) sendTransportPayload(level, chunkPos, now, slices, batchCount);
    }

    private static void sendLaserPayload(ServerLevel level, ChunkPos chunkPos,
                                         long now, List<LaserSlice> slices, int eventCount) {
        long buildStart = ExcavatorProfiler.begin(ExcavatorProfiler.Section.VISUAL_PAYLOAD_BUILD);
        int groups = slices.size();
        BlockPos[] positions = new BlockPos[groups];
        int[] starts = new int[groups], counts = new int[groups];
        int[] dx = new int[eventCount], dy = new int[eventCount], dz = new int[eventCount], age = new int[eventCount];
        int out = 0;
        for (int i = 0; i < groups; i++) {
            LaserSlice slice = slices.get(i);
            positions[i] = slice.excavatorPos;
            starts[i] = out;
            counts[i] = slice.count;
            for (int k = slice.start; k < slice.start + slice.count; k++) {
                QueuedLaser laser = slice.events.get(k);
                dx[out] = laser.targetPos.getX() - slice.excavatorPos.getX();
                dy[out] = laser.targetPos.getY() - slice.excavatorPos.getY();
                dz[out] = laser.targetPos.getZ() - slice.excavatorPos.getZ();
                age[out] = ageTicks(now, laser.serverStartGameTime);
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.VISUAL_EVENT_AGE_TICKS_SENT, age[out]);
                out++;
            }
        }
        ExcavatorLaserBatchPayload payload = new ExcavatorLaserBatchPayload(now, positions, starts, counts, dx, dy, dz, age);
        ExcavatorProfiler.end(ExcavatorProfiler.Section.VISUAL_PAYLOAD_BUILD, buildStart);
        sendVisualPayload(level, chunkPos, payload, eventCount, groups);
    }

    private static void sendTransportPayload(ServerLevel level, ChunkPos chunkPos,
                                             long now, List<TransportSlice> slices, int eventCount) {
        long buildStart = ExcavatorProfiler.begin(ExcavatorProfiler.Section.VISUAL_PAYLOAD_BUILD);
        int groups = slices.size();
        BlockPos[] positions = new BlockPos[groups];
        int[] starts = new int[groups], counts = new int[groups];
        int[] dx = new int[eventCount], dy = new int[eventCount], dz = new int[eventCount];
        ItemStack[] stacks = new ItemStack[eventCount];
        int[] durations = new int[eventCount], fieldOffsets = new int[eventCount], ages = new int[eventCount];
        int out = 0;
        for (int i = 0; i < groups; i++) {
            TransportSlice slice = slices.get(i);
            positions[i] = slice.excavatorPos;
            starts[i] = out;
            counts[i] = slice.count;
            for (int k = slice.start; k < slice.start + slice.count; k++) {
                QueuedTransport transport = slice.events.get(k);
                dx[out] = transport.sourcePos.getX() - slice.excavatorPos.getX();
                dy[out] = transport.sourcePos.getY() - slice.excavatorPos.getY();
                dz[out] = transport.sourcePos.getZ() - slice.excavatorPos.getZ();
                stacks[out] = transport.visualStack;
                durations[out] = transport.totalDurationTicks;
                fieldOffsets[out] = transport.forceFieldY - slice.excavatorPos.getY();
                ages[out] = ageTicks(now, transport.serverStartGameTime);
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.VISUAL_EVENT_AGE_TICKS_SENT, ages[out]);
                out++;
            }
        }
        ExcavatorTransportBatchPayload payload = new ExcavatorTransportBatchPayload(
                now, positions, starts, counts, dx, dy, dz, stacks, durations, fieldOffsets, ages);
        ExcavatorProfiler.end(ExcavatorProfiler.Section.VISUAL_PAYLOAD_BUILD, buildStart);
        sendVisualPayload(level, chunkPos, payload, eventCount, groups);
    }

    private static void sendVisualPayload(ServerLevel level, ChunkPos chunkPos,
                                          Object payload,
                                          int eventCount, int groupCount) {
        long profile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.VISUAL_PACKET_SEND);
        CHANNEL.send(PacketDistributor.TRACKING_CHUNK.with(() -> level.getChunk(chunkPos.x, chunkPos.z)), payload);
        ExcavatorProfiler.end(ExcavatorProfiler.Section.VISUAL_PACKET_SEND, profile);
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.VISUAL_BATCH_PACKETS_SENT);
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.VISUAL_EVENTS_SENT, eventCount);
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.VISUAL_BATCH_EXCAVATOR_GROUPS_SENT, groupCount);
    }

    private record LaserSlice(BlockPos excavatorPos, List<QueuedLaser> events, int start, int count) {}
    private record TransportSlice(BlockPos excavatorPos, List<QueuedTransport> events, int start, int count) {}

    private static int ageTicks(long flushGameTime, long startGameTime) {
        long age = Math.max(0L, flushGameTime - startGameTime);
        return age >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) age;
    }

    private static final class PendingChunkVisuals {
        private final long firstQueuedGameTime;
        private final Map<BlockPos, PendingExcavatorVisuals> byExcavator = new LinkedHashMap<>();
        private int eventCount;

        private PendingChunkVisuals(long firstQueuedGameTime) {
            this.firstQueuedGameTime = firstQueuedGameTime;
        }

        private PendingExcavatorVisuals getOrCreateExcavatorVisuals(BlockPos excavatorPos) {
            BlockPos key = excavatorPos.immutable();
            return byExcavator.computeIfAbsent(key, ignored -> new PendingExcavatorVisuals());
        }
    }

    private static final class PendingExcavatorVisuals {
        private final List<QueuedLaser> lasers = new ArrayList<>();
        private final List<QueuedTransport> transports = new ArrayList<>();
    }

    private record QueuedLaser(
            BlockPos targetPos,
            long serverStartGameTime
    ) {}

    private record QueuedTransport(
            BlockPos sourcePos,
            ItemStack visualStack,
            int totalDurationTicks,
            int forceFieldY,
            long serverStartGameTime
    ) {}
}
