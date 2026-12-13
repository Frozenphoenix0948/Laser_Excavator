package de.balto.laserexcavator.client.renderer;

import de.balto.laserexcavator.LaserExcavator;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorScanState;
import de.balto.laserexcavator.block.renderer.ExcavatorRenderer;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import de.balto.laserexcavator.network.excavator.ExcavatorLaserBatchPayload;
import de.balto.laserexcavator.network.excavator.ExcavatorTransportBatchPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/** Stores transient client visuals and precomputed render data. */
@EventBusSubscriber(modid = LaserExcavator.MODID, value = Dist.CLIENT)
public final class ExcavatorClientVisuals {
    private ExcavatorClientVisuals() {}

    // Weak level keys avoid retaining disconnected worlds.
    private static final Map<ClientLevel, Map<BlockPos, VisualSet>> BY_LEVEL = new WeakHashMap<>();

    // Block/item singletons make identity lookup ideal for cached render data.
    private static final Map<Block, BlockCubeTexture> BLOCK_TEXTURE_CACHE = new IdentityHashMap<>();
    private static final Map<Item, Boolean> BLOCK_ITEM_MODEL_CACHE = new IdentityHashMap<>();
    private static final Map<Item, Integer> ITEM_MARKER_COLOR_CACHE = new IdentityHashMap<>();
    private static final int DEFAULT_MARKER_RGB = 0x120D0A;

    // Markers lack face shading; darken block averages by 0.80 (visible face weights 1.0/0.8/0.6) and items
    // slightly.
    private static final int BLOCK_MARKER_SHADE_PERCENT = 80;
    private static final int ITEM_MARKER_SHADE_PERCENT = 90;

    /**
     * Network callbacks enqueue payloads; the client tick drains them in bulk instead of scheduling
     * per-event tasks.
     */
    private static final ConcurrentLinkedQueue<CustomPacketPayload> PENDING_VISUAL_BATCHES =
            new ConcurrentLinkedQueue<>();

    private static final VisualSet EMPTY = new VisualSet(false);
    private static final int MAX_PENDING_VISUAL_BATCHES = 2048;
    private static final AtomicInteger PENDING_VISUAL_BATCH_COUNT = new AtomicInteger();
    private static long nextTransportSequence = 1L;
    private static ClientLevel lastClientLevel;
    private static boolean lastTransportsEnabled = true;
    private static boolean lastLasersEnabled = true;

    public static final class LaserVisual {
        private float localX;
        private float localBottomY;
        private float localZ;
        private long startGameTime;
        private long endGameTime;
        private float invDurationTicks;

        LaserVisual init(
                float localX, float localBottomY, float localZ,
                long startGameTime, long endGameTime, float invDurationTicks
        ) {
            this.localX = localX;
            this.localBottomY = localBottomY;
            this.localZ = localZ;
            this.startGameTime = startGameTime;
            this.endGameTime = endGameTime;
            this.invDurationTicks = invDurationTicks;
            return this;
        }

        public float localX() { return localX; }
        public float localBottomY() { return localBottomY; }
        public float localZ() { return localZ; }
        public long startGameTime() { return startGameTime; }
        public long endGameTime() { return endGameTime; }
        public float invDurationTicks() { return invDurationTicks; }
    }

    public record BlockCubeTexture(float u0, float u1, float v0, float v1, int markerRgb) {}
    public record ItemBillboardTexture(float u0, float u1, float v0, float v1, boolean blockAtlas) {}

    /** Reusable transport slot omits lighting; renderer samples per region only when needed. */
    public static final class TransportVisual {
        private long sequenceId;
        private long startGameTime;
        private boolean blockItem;
        private ItemStack visualStack = ItemStack.EMPTY;
        private float sourceX;
        private float sourceY;
        private float sourceZ;
        private float fieldY;
        private float liftDeltaY;
        private float fieldDeltaX;
        private float fieldDeltaZ;
        private float descentDeltaY;
        private float invLiftTicks;
        private float invFieldTicks;
        private float invDescentTicks;
        private int liftEndTicks;
        private int fieldEndTicks;
        private int totalDurationTicks;

        TransportVisual init(
                long sequenceId, long startGameTime, boolean blockItem,
                ItemStack visualStack,
                float sourceX, float sourceY, float sourceZ, float fieldY,
                float liftDeltaY, float fieldDeltaX, float fieldDeltaZ, float descentDeltaY,
                float invLiftTicks, float invFieldTicks, float invDescentTicks,
                int liftEndTicks, int fieldEndTicks, int totalDurationTicks
        ) {
            this.sequenceId = sequenceId;
            this.startGameTime = startGameTime;
            this.blockItem = blockItem;
            this.visualStack = visualStack;
            this.sourceX = sourceX;
            this.sourceY = sourceY;
            this.sourceZ = sourceZ;
            this.fieldY = fieldY;
            this.liftDeltaY = liftDeltaY;
            this.fieldDeltaX = fieldDeltaX;
            this.fieldDeltaZ = fieldDeltaZ;
            this.descentDeltaY = descentDeltaY;
            this.invLiftTicks = invLiftTicks;
            this.invFieldTicks = invFieldTicks;
            this.invDescentTicks = invDescentTicks;
            this.liftEndTicks = liftEndTicks;
            this.fieldEndTicks = fieldEndTicks;
            this.totalDurationTicks = totalDurationTicks;
            return this;
        }

        public long sequenceId() { return sequenceId; }
        public long startGameTime() { return startGameTime; }
        public boolean blockItem() { return blockItem; }
        public ItemStack visualStack() { return visualStack; }
        public float sourceX() { return sourceX; }
        public float sourceY() { return sourceY; }
        public float sourceZ() { return sourceZ; }
        public float fieldY() { return fieldY; }
        public float liftDeltaY() { return liftDeltaY; }
        public float fieldDeltaX() { return fieldDeltaX; }
        public float fieldDeltaZ() { return fieldDeltaZ; }
        public float descentDeltaY() { return descentDeltaY; }
        public float invLiftTicks() { return invLiftTicks; }
        public float invFieldTicks() { return invFieldTicks; }
        public float invDescentTicks() { return invDescentTicks; }
        public int liftEndTicks() { return liftEndTicks; }
        public int fieldEndTicks() { return fieldEndTicks; }
        public int totalDurationTicks() { return totalDurationTicks; }
        void clearPooledReferences() { visualStack = ItemStack.EMPTY; }
    }

    public static final class VisualSet {
        private final ExcavatorLaserStore laserStore;
        private final ExcavatorTransportStore transportStore;
        private final ExcavatorLaserManager laserManager;
        private final ExcavatorTransportManager transportManager;

        private VisualSet(boolean mutable) {
            laserStore = new ExcavatorLaserStore(mutable);
            transportStore = new ExcavatorTransportStore(mutable);
            laserManager = new ExcavatorLaserManager(laserStore);
            transportManager = new ExcavatorTransportManager(transportStore);
        }

        public List<LaserVisual> lasers() {
            return laserStore.visuals();
        }

        public long laserRevision() {
            return laserManager.revision();
        }

        public List<TransportVisual> transports() {
            return transportStore.visuals();
        }

        public long transportRemovalRevision() {
            return transportManager.removalRevision();
        }

        public long transportRemovalSequence(long revision) {
            return transportManager.removalSequence(revision);
        }

        public long transportResetRevision() {
            return transportManager.resetRevision();
        }

        public boolean hasAny() {
            return !laserStore.visuals().isEmpty() || !transportStore.visuals().isEmpty();
        }

        private boolean addOrRefreshLaser(float localX, float localBottomY, float localZ,
                                          long startGameTime, long endGameTime, float invDurationTicks,
                                          int maxSize, IngestionStats stats) {
            return laserManager.addOrRefresh(localX, localBottomY, localZ,
                    startGameTime, endGameTime, invDurationTicks, maxSize, stats);
        }

        private boolean hasTransportCapacity(int maxSize) {
            return transportManager.hasCapacity(maxSize);
        }

        private boolean addTransport(TransportVisual visual, int maxSize) {
            return transportManager.add(visual, maxSize);
        }

        private void prune(long gameTime) {
            laserManager.prune(gameTime);
            transportManager.prune(gameTime);
        }

        private void clearLasers() {
            laserManager.clear();
        }

        private void clearTransports() {
            transportManager.clear();
        }

        private void clearAndRecycle() {
            laserManager.clear();
            transportManager.clear();
        }
    }

    private static void clearAllVisualSets() {
        for (Map.Entry<ClientLevel, Map<BlockPos, VisualSet>> levelEntry : BY_LEVEL.entrySet()) {
            ClientLevel level = levelEntry.getKey();
            for (Map.Entry<BlockPos, VisualSet> entry : levelEntry.getValue().entrySet()) {
                entry.getValue().clearAndRecycle();
                ExcavatorForceFieldManager.onVisualActivityChanged(level, entry.getKey(), false);
            }
        }
        BY_LEVEL.clear();
    }

    /** Network-thread callback; never accesses Minecraft client state. */
    public static void enqueueLaserBatch(ExcavatorLaserBatchPayload payload) {
        enqueueVisualBatch(payload, payload.eventCount(), payload.groupCount());
    }

    public static void enqueueTransportBatch(ExcavatorTransportBatchPayload payload) {
        enqueueVisualBatch(payload, payload.eventCount(), payload.groupCount());
    }

    private static void enqueueVisualBatch(CustomPacketPayload payload, int eventCount, int groupCount) {
        if (eventCount == 0) return;
        synchronized (PENDING_VISUAL_BATCHES) {
            if (PENDING_VISUAL_BATCH_COUNT.get() == MAX_PENDING_VISUAL_BATCHES) {
                PENDING_VISUAL_BATCHES.poll();
                PENDING_VISUAL_BATCH_COUNT.decrementAndGet();
            }
            PENDING_VISUAL_BATCHES.add(payload);
            PENDING_VISUAL_BATCH_COUNT.incrementAndGet();
        }
        if (ExcavatorProfiler.isEnabled()) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_PAYLOADS_RECEIVED);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_EVENTS_RECEIVED, eventCount);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_GROUPS_RECEIVED, groupCount);
        }
    }

    /** Create an isolated visual set for synthetic tests without registering it in the world visual map. */
    public static VisualSet createSyntheticVisualSet() {
        return new VisualSet(true);
    }

    public static boolean addSyntheticTransport(
            VisualSet set,
            ClientLevel level,
            int sourceDeltaX,
            int sourceDeltaY,
            int sourceDeltaZ,
            ItemStack visualStack,
            int ticksPerBlockValue,
            int forceFieldYOffset,
            long startGameTime
    ) {
        if (set == null || level == null || visualStack.isEmpty()) return false;
        int maxTransports = LaserExcavatorClientConfig.MAX_TRANSPORTS_PER_EXCAVATOR.get();
        long gameTime = level.getGameTime();
        if (!set.hasTransportCapacity(maxTransports)) {
            set.prune(gameTime);
            if (!set.hasTransportCapacity(maxTransports)) {
                if (ExcavatorProfiler.isEnabled()) {
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORT_LIMIT_REJECTIONS);
                }
                return false;
            }
        }

        boolean profiling = ExcavatorProfiler.isEnabled();
        long started = profiling ? System.nanoTime() : 0L;
        IngestionStats stats = new IngestionStats();
        int syntheticDurationTicks = transportDurationForGeometry(
                sourceDeltaX, sourceDeltaY, sourceDeltaZ,
                ticksPerBlockValue, forceFieldYOffset
        );
        TransportVisual visual = prepareTransport(
                level, sourceDeltaX, sourceDeltaY, sourceDeltaZ, visualStack,
                syntheticDurationTicks, forceFieldYOffset, startGameTime, gameTime, stats
        );
        if (profiling) {
            ExcavatorProfiler.addDuration(
                    ExcavatorProfiler.Section.CLIENT_VISUAL_TRANSPORT_PREPARATION,
                    System.nanoTime() - started
            );
        }
        if (visual == null) return false;
        boolean added = set.addTransport(visual, maxTransports);
        if (profiling) {
            if (added) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORTS_MATERIALIZED);
            } else {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORT_LIMIT_REJECTIONS);
            }
            ExcavatorProfiler.add(
                    ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORT_POOL_REUSES,
                    stats.transportPoolReuses
            );
            ExcavatorProfiler.add(
                    ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORT_ALLOCATIONS,
                    stats.transportAllocations
            );
        }
        return added;
    }

    public static void pruneSyntheticVisualSet(VisualSet set, long gameTime) {
        if (set != null) set.prune(gameTime);
    }

    public static void clearSyntheticVisualSet(VisualSet set) {
        if (set != null) set.clearAndRecycle();
    }

    public static VisualSet get(ClientLevel level, BlockPos excavatorPos) {
        Map<BlockPos, VisualSet> levelMap = BY_LEVEL.get(level);
        if (levelMap == null) return EMPTY;

        VisualSet set = levelMap.get(excavatorPos);
        return set != null ? set : EMPTY;
    }

    public static void clear(ClientLevel level, BlockPos excavatorPos) {
        Map<BlockPos, VisualSet> levelMap = BY_LEVEL.get(level);
        if (levelMap == null) return;

        VisualSet removed = levelMap.remove(excavatorPos);
        if (removed != null) removed.clearAndRecycle();
        if (levelMap.isEmpty()) {
            BY_LEVEL.remove(level);
        }
        if (removed != null) {
            ExcavatorForceFieldManager.onVisualActivityChanged(level, excavatorPos, false);
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            clearPendingNetworkVisuals();
            clearAllVisualSets();
            if (lastClientLevel != null) {
                ExcavatorRenderer.clearCachedTransportStates();
                ExcavatorLaserStore.clearPool();
                ExcavatorTransportStore.clearPool();
            }
            lastClientLevel = null;
            return;
        }

        if (lastClientLevel != null && lastClientLevel != level) {
            clearPendingNetworkVisuals();
            clearAllVisualSets();
            ExcavatorRenderer.clearCachedTransportStates();
            ExcavatorLaserStore.clearPool();
            ExcavatorTransportStore.clearPool();
        }
        lastClientLevel = level;

        boolean transportsEnabled = LaserExcavatorClientConfig.TRANSPORTS_ENABLED.get();
        if (lastTransportsEnabled && !transportsEnabled) {
            Map<BlockPos, VisualSet> sets = BY_LEVEL.get(level);
            if (sets != null) {
                for (Map.Entry<BlockPos, VisualSet> entry : sets.entrySet()) {
                    VisualSet set = entry.getValue();
                    set.clearTransports();
                    if (!set.hasAny()) {
                        ExcavatorForceFieldManager.onVisualActivityChanged(level, entry.getKey(), false);
                    }
                }
            }
            ExcavatorTransportStore.clearPool();
            ExcavatorRenderer.clearCachedTransportStates();
        }
        lastTransportsEnabled = transportsEnabled;

        boolean lasersEnabled = LaserExcavatorClientConfig.LASERS_ENABLED.get();
        if (lastLasersEnabled && !lasersEnabled) {
            Map<BlockPos, VisualSet> sets = BY_LEVEL.get(level);
            if (sets != null) {
                for (Map.Entry<BlockPos, VisualSet> entry : sets.entrySet()) {
                    VisualSet set = entry.getValue();
                    set.clearLasers();
                    if (!set.hasAny()) {
                        ExcavatorForceFieldManager.onVisualActivityChanged(level, entry.getKey(), false);
                    }
                }
            }
            ExcavatorLaserStore.clearPool();
        }
        lastLasersEnabled = lasersEnabled;

        drainPendingVisualBatches(level);

        Map<BlockPos, VisualSet> levelMap = BY_LEVEL.get(level);
        if (levelMap == null || levelMap.isEmpty()) return;

        long gameTime = level.getGameTime();
        Iterator<Map.Entry<BlockPos, VisualSet>> iterator = levelMap.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BlockPos, VisualSet> entry = iterator.next();
            VisualSet set = entry.getValue();
            set.prune(gameTime);
            if (!set.hasAny()) {
                set.clearAndRecycle();
                iterator.remove();
                ExcavatorForceFieldManager.onVisualActivityChanged(level, entry.getKey(), false);
            }
        }

        if (levelMap.isEmpty()) {
            BY_LEVEL.remove(level);
        }
    }

    private static boolean shouldSuppressVisuals(ClientLevel level, BlockPos excavatorPos) {
        if (!level.hasChunkAt(excavatorPos)) return false;
        if (!(level.getBlockEntity(excavatorPos) instanceof ExcavatorBlockEntity blockEntity)) return false;
        ExcavatorScanState state = blockEntity.getScanState();
        return state == ExcavatorScanState.IDLE || state == ExcavatorScanState.SCANNING;
    }

    private static void drainPendingVisualBatches(ClientLevel level) {
        if (PENDING_VISUAL_BATCHES.isEmpty()) return;

        boolean profiling = ExcavatorProfiler.isEnabled();
        long ingestionProfile = ExcavatorProfiler.begin(
                profiling,
                ExcavatorProfiler.Section.CLIENT_VISUAL_INGESTION
        );
        long transportPreparationNanos = 0L;

        IngestionStats stats = new IngestionStats();
        long gameTime = level.getGameTime();
        int maxLasers = LaserExcavatorClientConfig.MAX_LASERS_PER_EXCAVATOR.get();
        int maxTransports = LaserExcavatorClientConfig.MAX_TRANSPORTS_PER_EXCAVATOR.get();
        boolean transportsEnabled = LaserExcavatorClientConfig.TRANSPORTS_ENABLED.get();
        Map<BlockPos, VisualSet> levelMap = BY_LEVEL.get(level);

        int budgetMicros = LaserExcavatorClientConfig.VISUAL_INGESTION_BUDGET_MICROS.get();
        long deadlineNanos = budgetMicros <= 0
                ? Long.MAX_VALUE
                : System.nanoTime() + (long) budgetMicros * 1_000L;

        CustomPacketPayload payload;
        while (true) {
            synchronized (PENDING_VISUAL_BATCHES) {
                payload = PENDING_VISUAL_BATCHES.poll();
                if (payload == null) break;
                PENDING_VISUAL_BATCH_COUNT.decrementAndGet();
            }
            stats.payloadsDrained++;

            if (payload instanceof ExcavatorLaserBatchPayload lasers) {
                if (LaserExcavatorClientConfig.LASERS_ENABLED.get()) {
                    long payloadServerGameTime = lasers.serverGameTime();
                    for (int groupIndex = 0; groupIndex < lasers.groupCount(); groupIndex++) {
                        stats.groupsDrained++;
                        BlockPos excavatorPos = lasers.excavatorPos(groupIndex);
                        VisualSet set = levelMap == null ? null : levelMap.get(excavatorPos);
                        if (set == null && shouldSuppressVisuals(level, excavatorPos)) {
                            stats.eventsDrained += lasers.groupLaserCount(groupIndex);
                            continue;
                        }
                        boolean hadVisuals = set != null && set.hasAny();
                        int laserStart = lasers.groupLaserStart(groupIndex);
                        int laserEnd = laserStart + lasers.groupLaserCount(groupIndex);
                        for (int laserIndex = laserStart; laserIndex < laserEnd; laserIndex++) {
                            stats.eventsDrained++;
                            long startGameTime = payloadServerGameTime - lasers.laserAgeTicks(laserIndex);
                            int duration = Math.max(1, LaserExcavatorClientConfig.LASER_VISUAL_DURATION_TICKS.get());
                            long endGameTime = startGameTime + duration;
                            if (gameTime >= endGameTime) {
                                stats.expiredBeforeMaterialization++;
                                continue;
                            }
                            if (set == null) {
                                if (levelMap == null) levelMap = BY_LEVEL.computeIfAbsent(level, ignored -> new HashMap<>());
                                set = levelMap.computeIfAbsent(excavatorPos.immutable(), ignored -> new VisualSet(true));
                            }
                            boolean evicted = set.addOrRefreshLaser(
                                    lasers.laserDeltaX(laserIndex) + 0.5F,
                                    lasers.laserDeltaY(laserIndex) + 0.45F,
                                    lasers.laserDeltaZ(laserIndex) + 0.5F,
                                    startGameTime, endGameTime, 1.0F / duration, maxLasers, stats);
                            if (evicted) stats.ringEvictions++;
                            stats.lasersMaterialized++;
                        }
                        if (!hadVisuals && set != null && set.hasAny()) {
                            ExcavatorForceFieldManager.onVisualActivityChanged(level, excavatorPos, true);
                        }
                    }
                }
            } else if (payload instanceof ExcavatorTransportBatchPayload transports) {
                if (transportsEnabled) {
                    long payloadServerGameTime = transports.serverGameTime();
                    for (int groupIndex = 0; groupIndex < transports.groupCount(); groupIndex++) {
                        stats.groupsDrained++;
                        BlockPos excavatorPos = transports.excavatorPos(groupIndex);
                        VisualSet set = levelMap == null ? null : levelMap.get(excavatorPos);
                        if (set == null && shouldSuppressVisuals(level, excavatorPos)) {
                            stats.eventsDrained += transports.groupTransportCount(groupIndex);
                            continue;
                        }
                        boolean hadVisuals = set != null && set.hasAny();
                        int transportStart = transports.groupTransportStart(groupIndex);
                        int transportEnd = transportStart + transports.groupTransportCount(groupIndex);
                        if (transportStart < transportEnd) {
                            long transportPreparationStart = profiling ? System.nanoTime() : 0L;
                            for (int index = transportStart; index < transportEnd; index++) {
                                stats.eventsDrained++;
                                if (set != null && !set.hasTransportCapacity(maxTransports)) {
                                    set.prune(gameTime);
                                    if (!set.hasTransportCapacity(maxTransports)) {
                                        stats.transportLimitRejections++;
                                        continue;
                                    }
                                }
                                long startGameTime = payloadServerGameTime - transports.transportAgeTicks(index);
                                TransportVisual visual = prepareTransport(
                                        level,
                                        transports.transportDeltaX(index),
                                        transports.transportDeltaY(index),
                                        transports.transportDeltaZ(index),
                                        transports.transportStack(index),
                                        transports.transportDurationTicks(index),
                                        transports.transportForceFieldYOffset(index),
                                        startGameTime, gameTime, stats);
                                if (visual == null) continue;
                                if (set == null) {
                                    if (levelMap == null) levelMap = BY_LEVEL.computeIfAbsent(level, ignored -> new HashMap<>());
                                    set = levelMap.computeIfAbsent(excavatorPos.immutable(), ignored -> new VisualSet(true));
                                }
                                if (set.addTransport(visual, maxTransports)) stats.transportsMaterialized++;
                                else stats.transportLimitRejections++;
                            }
                            if (profiling) transportPreparationNanos += System.nanoTime() - transportPreparationStart;
                        }
                        if (!hadVisuals && set != null && set.hasAny()) {
                            ExcavatorForceFieldManager.onVisualActivityChanged(level, excavatorPos, true);
                        }
                    }
                }
            }

            // Drain complete payloads until the tick budget is reached; timestamps preserve animation age.
            if (deadlineNanos != Long.MAX_VALUE
                    && !PENDING_VISUAL_BATCHES.isEmpty()
                    && System.nanoTime() >= deadlineNanos) {
                stats.budgetHits++;
                break;
            }
        }

        stats.pendingPayloadsAfterDrain = Math.max(0, PENDING_VISUAL_BATCH_COUNT.get());

        if (profiling) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_QUEUE_DRAINS);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_PAYLOADS_DRAINED, stats.payloadsDrained);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_GROUPS_DRAINED, stats.groupsDrained);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_EVENTS_DRAINED, stats.eventsDrained);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_LASERS_MATERIALIZED, stats.lasersMaterialized);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORTS_MATERIALIZED, stats.transportsMaterialized);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_EVENTS_EXPIRED, stats.expiredBeforeMaterialization);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_RING_EVICTIONS, stats.ringEvictions);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORT_LIMIT_REJECTIONS, stats.transportLimitRejections);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_INGESTION_BUDGET_HITS, stats.budgetHits);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_PENDING_PAYLOADS_AFTER_DRAIN, stats.pendingPayloadsAfterDrain);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_LASER_POOL_REUSES, stats.laserPoolReuses);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORT_POOL_REUSES, stats.transportPoolReuses);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_LASER_ALLOCATIONS, stats.laserAllocations);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_VISUAL_TRANSPORT_ALLOCATIONS, stats.transportAllocations);
            ExcavatorProfiler.addDuration(
                    ExcavatorProfiler.Section.CLIENT_VISUAL_TRANSPORT_PREPARATION,
                    transportPreparationNanos
            );
        }

        ExcavatorProfiler.end(ExcavatorProfiler.Section.CLIENT_VISUAL_INGESTION, ingestionProfile);
    }

    private static TransportVisual prepareTransport(
            ClientLevel level,
            int sourceDeltaX,
            int sourceDeltaY,
            int sourceDeltaZ,
            ItemStack visualStack,
            int totalDurationTicks,
            int forceFieldYOffset,
            long serverStartGameTime,
            long clientGameTime,
            IngestionStats stats
    ) {
        if (visualStack.isEmpty()) return null;

        float sourceX = sourceDeltaX + 0.5F;
        float sourceY = sourceDeltaY + 0.65F;
        float sourceZ = sourceDeltaZ + 0.5F;
        float fieldY = forceFieldYOffset + 0.15F;

        final float destinationX = 0.5F;
        final float destinationY = 0.85F;
        final float destinationZ = 0.5F;

        float liftDeltaY = fieldY - sourceY;
        float fieldDeltaX = destinationX - sourceX;
        float fieldDeltaZ = destinationZ - sourceZ;
        float descentDeltaY = destinationY - fieldY;

        double liftDistance = Math.abs(liftDeltaY);
        double fieldDistance = Math.sqrt(
                fieldDeltaX * fieldDeltaX + fieldDeltaZ * fieldDeltaZ
        );
        double descentDistance = Math.abs(descentDeltaY);
        int totalTicks = Math.max(3, totalDurationTicks);
        int liftTicks;
        int fieldTicks;
        int descentTicks;
        double totalDistance = liftDistance + fieldDistance + descentDistance;
        if (totalDistance <= 1.0E-6D) {
            liftTicks = 1;
            fieldTicks = 1;
            descentTicks = totalTicks - 2;
        } else {
            int distributable = totalTicks - 3;
            int liftExtra = (int) Math.floor(distributable * (liftDistance / totalDistance));
            int fieldExtra = (int) Math.floor(distributable * (fieldDistance / totalDistance));
            liftTicks = 1 + liftExtra;
            fieldTicks = 1 + fieldExtra;
            descentTicks = totalTicks - liftTicks - fieldTicks;
        }
        int fieldEndTicks = liftTicks + fieldTicks;

        // Reject stale queued events before any texture/model lookup or active-slot acquisition.
        if (clientGameTime - serverStartGameTime >= totalTicks) {
            stats.expiredBeforeMaterialization++;
            return null;
        }

        boolean isBlockItem = hasThreeDimensionalBlockModel(visualStack, level, (int) nextTransportSequence);

        // Resolve textures and region lighting lazily for textured cube/billboard representations.
        return ExcavatorTransportStore.acquire(stats).init(
                nextTransportSequence++,
                serverStartGameTime,
                isBlockItem,
                visualStack,
                sourceX,
                sourceY,
                sourceZ,
                fieldY,
                liftDeltaY,
                fieldDeltaX,
                fieldDeltaZ,
                descentDeltaY,
                1.0F / liftTicks,
                1.0F / fieldTicks,
                1.0F / descentTicks,
                liftTicks,
                fieldEndTicks,
                totalTicks
        );
    }

    private static VisualSet getOrCreate(ClientLevel level, BlockPos excavatorPos) {
        Map<BlockPos, VisualSet> levelMap = BY_LEVEL.computeIfAbsent(level, ignored -> new HashMap<>());
        return levelMap.computeIfAbsent(excavatorPos.immutable(), ignored -> new VisualSet(true));
    }

    public static BlockCubeTexture resolveBlockTexture(BlockItem blockItem) {
        Block block = blockItem.getBlock();
        BlockCubeTexture cached = BLOCK_TEXTURE_CACHE.get(block);
        if (cached != null) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_BLOCK_TEXTURE_CACHE_HITS);
            return cached;
        }

        BlockState state = block.defaultBlockState();
        TextureAtlasSprite sprite = Minecraft.getInstance().getModelManager().getBlockStateModelSet().getParticleMaterial(state).sprite();

        BlockCubeTexture resolved = new BlockCubeTexture(
                sprite.getU0(),
                sprite.getU1(),
                sprite.getV0(),
                sprite.getV1(),
                shadeMarkerRgb(averageSpriteRgb(sprite), BLOCK_MARKER_SHADE_PERCENT)
        );
        BLOCK_TEXTURE_CACHE.put(block, resolved);
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_BLOCK_TEXTURE_CACHE_MISSES);
        return resolved;
    }

    /** Cache block marker colors in the block render-data identity map. */
    public static int resolveBlockMarkerColor(BlockItem blockItem) {
        return resolveBlockTexture(blockItem).markerRgb();
    }

    /** Cache non-block marker colors by item singleton. */
    public static int resolveItemMarkerColor(ItemStack stack, ClientLevel level, int seed) {
        if (stack.isEmpty()) return DEFAULT_MARKER_RGB;

        Item item = stack.getItem();
        Integer cached = ITEM_MARKER_COLOR_CACHE.get(item);
        if (cached != null) return cached;

        TextureAtlasSprite sprite = resolveItemParticleSprite(stack, level, seed);
        int resolved = shadeMarkerRgb(averageSpriteRgb(sprite), ITEM_MARKER_SHADE_PERCENT);
        ITEM_MARKER_COLOR_CACHE.put(item, resolved);
        return resolved;
    }

    /** Alpha-weight first-frame sprite colors, sampling resource-pack textures on at most a 16x16 grid. */
    private static int averageSpriteRgb(TextureAtlasSprite sprite) {
        int width = Math.max(1, sprite.contents().width());
        int height = Math.max(1, sprite.contents().height());
        int stepX = Math.max(1, (width + 15) / 16);
        int stepY = Math.max(1, (height + 15) / 16);

        long red = 0L;
        long green = 0L;
        long blue = 0L;
        long weight = 0L;

        for (int y = stepY / 2; y < height; y += stepY) {
            for (int x = stepX / 2; x < width; x += stepX) {
                // NativeImage RGBA pixels are packed ABGR in an int.
                int rgba = sprite.getPixelRGBA(0, x, y);
                int alpha = (rgba >>> 24) & 0xFF;
                if (alpha == 0) continue;

                red += (long) (rgba & 0xFF) * alpha;
                green += (long) ((rgba >>> 8) & 0xFF) * alpha;
                blue += (long) ((rgba >>> 16) & 0xFF) * alpha;
                weight += alpha;
            }
        }

        if (weight == 0L) return DEFAULT_MARKER_RGB;

        int r = (int) (red / weight);
        int g = (int) (green / weight);
        int b = (int) (blue / weight);
        return (r << 16) | (g << 8) | b;
    }

    /** Cache marker shading once; drawing reads one packed RGB integer. */
    private static int shadeMarkerRgb(int rgb, int shadePercent) {
        int r = ((rgb >>> 16) & 0xFF) * shadePercent / 100;
        int g = ((rgb >>> 8) & 0xFF) * shadePercent / 100;
        int b = (rgb & 0xFF) * shadePercent / 100;
        return (r << 16) | (g << 8) | b;
    }

    private static boolean hasThreeDimensionalBlockModel(ItemStack stack, ClientLevel level, int seed) {
        if (!(stack.getItem() instanceof BlockItem)) return false;
        boolean cacheable = stack.isComponentsPatchEmpty();
        if (cacheable) {
            Boolean cached = BLOCK_ITEM_MODEL_CACHE.get(stack.getItem());
            if (cached != null) return cached;
        }
        ItemStackRenderState state = new ItemStackRenderState();
        Minecraft.getInstance().getItemModelResolver().updateForTopItem(
                state, stack, ItemDisplayContext.NONE, level, null, seed);
        boolean blockModel = !state.isEmpty()
                && state.getModelBoundingBox().getZsize() > (1.0D / 16.0D + 1.0E-6D);
        if (cacheable && !state.isAnimated()) BLOCK_ITEM_MODEL_CACHE.put(stack.getItem(), blockModel);
        return blockModel;
    }

    // Only the particle sprite from the item render state is needed for transport visuals.
    private static TextureAtlasSprite resolveItemParticleSprite(ItemStack stack, ClientLevel level, int seed) {
        ItemStackRenderState state = new ItemStackRenderState();
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.getItemModelResolver().updateForTopItem(state, stack, ItemDisplayContext.NONE, level, null, seed);
        var material = state.pickParticleMaterial(RandomSource.create(seed));
        TextureAtlasSprite sprite = material == null ? null : material.sprite();
        if (sprite == null) {
            sprite = minecraft.getAtlasManager().getAtlasOrThrow(TextureAtlas.LOCATION_ITEMS)
                    .getSprite(MissingTextureAtlasSprite.getLocation());
        }
        return sprite;
    }

    public static ItemBillboardTexture resolveItemTexture(ItemStack stack, ClientLevel level, int seed) {
        TextureAtlasSprite sprite = resolveItemParticleSprite(stack, level, seed);
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_ITEM_TEXTURE_RESOLVES);
        return new ItemBillboardTexture(sprite.getU0(), sprite.getU1(), sprite.getV0(), sprite.getV1(),
                TextureAtlas.LOCATION_BLOCKS.equals(sprite.atlasLocation()));
    }

    private static void clearPendingNetworkVisuals() {
        synchronized (PENDING_VISUAL_BATCHES) {
            PENDING_VISUAL_BATCHES.clear();
            PENDING_VISUAL_BATCH_COUNT.set(0);
        }
    }

    /** Atlas rebuilds invalidate cached UV coordinates. */
    @EventBusSubscriber(modid = LaserExcavator.MODID, value = Dist.CLIENT)
    public static final class ModEvents {
        private ModEvents() {}

        @SubscribeEvent
        public static void onTextureAtlasStitched(TextureAtlasStitchedEvent event) {
            if (!TextureAtlas.LOCATION_BLOCKS.equals(event.getAtlas().location())
                    && !TextureAtlas.LOCATION_ITEMS.equals(event.getAtlas().location())) return;
            BLOCK_TEXTURE_CACHE.clear();
            BLOCK_ITEM_MODEL_CACHE.clear();
            ITEM_MARKER_COLOR_CACHE.clear();
            clearAllVisualSets();
            clearPendingNetworkVisuals();
            ExcavatorRenderer.clearCachedTransportStates();
        }
    }

    private static int transportDurationForGeometry(
            int sourceDeltaX,
            int sourceDeltaY,
            int sourceDeltaZ,
            int ticksPerBlockValue,
            int forceFieldYOffset
    ) {
        int ticksPerBlock = Math.max(1, ticksPerBlockValue);
        double sourceX = sourceDeltaX + 0.5D;
        double sourceY = sourceDeltaY + 0.65D;
        double sourceZ = sourceDeltaZ + 0.5D;
        double fieldY = forceFieldYOffset + 0.15D;

        int liftTicks = ticksForDistance(Math.abs(fieldY - sourceY), ticksPerBlock);
        int fieldTicks = ticksForDistance(
                Math.sqrt((0.5D - sourceX) * (0.5D - sourceX)
                        + (0.5D - sourceZ) * (0.5D - sourceZ)),
                ticksPerBlock
        );
        int descentTicks = ticksForDistance(Math.abs(0.85D - fieldY), ticksPerBlock);
        return liftTicks + fieldTicks + descentTicks;
    }

    private static int ticksForDistance(double distance, int ticksPerBlock) {
        return Math.max(1, (int) Math.ceil(distance * ticksPerBlock));
    }

    /** Per-drain local counters; published to LongAdders only once after the bulk pass. */
    static final class IngestionStats {
        long payloadsDrained;
        long groupsDrained;
        long eventsDrained;
        long lasersMaterialized;
        long transportsMaterialized;
        long expiredBeforeMaterialization;
        long ringEvictions;
        long transportLimitRejections;
        long budgetHits;
        long pendingPayloadsAfterDrain;
        long laserPoolReuses;
        long transportPoolReuses;
        long laserAllocations;
        long transportAllocations;
    }
}
