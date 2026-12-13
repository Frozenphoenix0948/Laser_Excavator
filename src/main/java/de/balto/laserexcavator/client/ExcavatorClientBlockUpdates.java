package de.balto.laserexcavator.client;

import net.minecraftforge.fml.common.Mod;

import de.balto.laserexcavator.LaserExcavator;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.BlockUpdateDebugMode;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import de.balto.laserexcavator.client.ExcavatorLightDebugContext;
import de.balto.laserexcavator.network.excavator.ExcavatorSectionBlockUpdatePayload;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.BitSet;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import net.minecraftforge.event.TickEvent;

/**
 * Apply removals immediately but defer remeshing by camera distance. Coalesce changes per 16^3 section using
 * a 512-slot timing wheel; suppress air-only neighbor dirties and only promote (never delay) refreshes after
 * camera movement.
 */
@Mod.EventBusSubscriber(modid = LaserExcavator.MODID, value = Dist.CLIENT)
public final class ExcavatorClientBlockUpdates {
    private static final int SILENT_CLIENT_FLAGS =
            Block.UPDATE_CLIENTS | Block.UPDATE_INVISIBLE | Block.UPDATE_KNOWN_SHAPE;

    /** The originating excavator's target order, encoded without widening the packet. */
    private static final int ROW_SWEEP_FLAG = 0x1000;

    /** Near sections refresh quickly; distant sections coalesce more silent updates. */
    private static final double MIN_REFRESH_DISTANCE = 64.0;
    private static final double MAX_REFRESH_DISTANCE = 320.0;
    private static final int MIN_REFRESH_TICKS = 2;
    private static final int MAX_REFRESH_TICKS = 480;
    private static final double REFRESH_FALLOFF_EXPONENT = 3.0;

    /** Short coalescing window (Minecraft client ticks), independent of remesh distance. */
    private static final int ROW_LIGHT_DELAY_NEAR = 1;
    private static final int ROW_LIGHT_DELAY_FAR = 2;
    private static final int ROW_LIGHT_WHEEL_SIZE = 16;
    private static final int ROW_LIGHT_WHEEL_MASK = ROW_LIGHT_WHEEL_SIZE - 1;

    private static final Long2ObjectOpenHashMap<RowLightSection> ROW_LIGHT_SECTIONS =
            new Long2ObjectOpenHashMap<>();
    private static final LongArrayFIFOQueue[] ROW_LIGHT_WHEEL = createRowLightWheel();

    /** 512 slots cover the full 480-tick distance interval without an early modulo revisit. */
    private static final int REMESH_WHEEL_SIZE = 512;
    private static final int REMESH_WHEEL_MASK = REMESH_WHEEL_SIZE - 1;

    /** Each dirty section has one authoritative refresh tick; ignore stale wheel entries. */
    private static final Long2ObjectOpenHashMap<DirtySectionState> DIRTY_SECTIONS =
            new Long2ObjectOpenHashMap<>();

    private static final LongOpenHashSet DEBUG_SUPPRESSED_DIRTY_SECTIONS = new LongOpenHashSet();

    private static final LongArrayFIFOQueue[] REMESH_WHEEL = createRemeshWheel();

    private static ClientLevel pendingLevel;
    private static ViewState lastViewState;
    private static BlockUpdateDebugMode lastDebugMode = BlockUpdateDebugMode.NORMAL;
    private static long clientTickIndex;

    private ExcavatorClientBlockUpdates() {}

    public static void applySectionRemovals(ExcavatorSectionBlockUpdatePayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) return;

        if (pendingLevel != level) {
            clearForLevel(level);
        }

        SectionPos sectionPos = SectionPos.of(payload.sectionX(), payload.sectionY(), payload.sectionZ());

        // Skip unloaded sections; normal chunk sync will provide their server state.
        if (!level.hasChunk(sectionPos.x(), sectionPos.z())) return;

        BlockUpdateDebugMode debugMode = LaserExcavatorClientConfig.blockUpdateDebugMode();
        if (debugMode == BlockUpdateDebugMode.NO_BLOCK_SYNC) {
            ExcavatorProfiler.add(
                    ExcavatorProfiler.Counter.CLIENT_BLOCK_SYNC_POSITIONS_SKIPPED,
                    payload.localPositions().length
            );
            return;
        }

        ExcavatorLightDebugContext.enter(debugMode);
        long profile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.CLIENT_BLOCK_UPDATE_APPLY);
        try {
            boolean touchWest = false;
            boolean touchEast = false;
            boolean touchDown = false;
            boolean touchUp = false;
            boolean touchNorth = false;
            boolean touchSouth = false;

            boolean rebuildWest = false;
            boolean rebuildEast = false;
            boolean rebuildDown = false;
            boolean rebuildUp = false;
            boolean rebuildNorth = false;
            boolean rebuildSouth = false;

            long applied = 0L;
            BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
            BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
            int minX = sectionPos.minBlockX();
            int minY = sectionPos.minBlockY();
            int minZ = sectionPos.minBlockZ();

            short[] localPositions = payload.localPositions();
            for (short packedWithFlags : localPositions) {
                short packed = (short) (packedWithFlags & 0x0FFF);
                int localX = SectionPos.sectionRelativeX(packed);
                int localY = SectionPos.sectionRelativeY(packed);
                int localZ = SectionPos.sectionRelativeZ(packed);

                int worldX = minX + localX;
                int worldY = minY + localY;
                int worldZ = minZ + localZ;
                mutablePos.set(worldX, worldY, worldZ);
                // Bit 12 is only a source hint; block states are still applied normally.
                ExcavatorLightDebugContext.setRowSweepTarget(mutablePos,
                        (packedWithFlags & ROW_SWEEP_FLAG) != 0);
                boolean changed = level.setBlock(mutablePos, Blocks.AIR.defaultBlockState(), SILENT_CLIENT_FLAGS);
                if (!changed) continue;
                applied++;

                // Dirty adjacent sections only when the touching boundary contains a non-air block.
                if (localX == 0) {
                    touchWest = true;
                    if (!rebuildWest) {
                        neighborPos.set(worldX - 1, worldY, worldZ);
                        rebuildWest = neighborNeedsRebuild(level, neighborPos);
                    }
                }
                if (localX == 15) {
                    touchEast = true;
                    if (!rebuildEast) {
                        neighborPos.set(worldX + 1, worldY, worldZ);
                        rebuildEast = neighborNeedsRebuild(level, neighborPos);
                    }
                }
                if (localY == 0) {
                    touchDown = true;
                    if (!rebuildDown) {
                        neighborPos.set(worldX, worldY - 1, worldZ);
                        rebuildDown = neighborNeedsRebuild(level, neighborPos);
                    }
                }
                if (localY == 15) {
                    touchUp = true;
                    if (!rebuildUp) {
                        neighborPos.set(worldX, worldY + 1, worldZ);
                        rebuildUp = neighborNeedsRebuild(level, neighborPos);
                    }
                }
                if (localZ == 0) {
                    touchNorth = true;
                    if (!rebuildNorth) {
                        neighborPos.set(worldX, worldY, worldZ - 1);
                        rebuildNorth = neighborNeedsRebuild(level, neighborPos);
                    }
                }
                if (localZ == 15) {
                    touchSouth = true;
                    if (!rebuildSouth) {
                        neighborPos.set(worldX, worldY, worldZ + 1);
                        rebuildSouth = neighborNeedsRebuild(level, neighborPos);
                    }
                }
            }

            if (applied == 0L) return;

            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_BLOCK_UPDATES_APPLIED, applied);

            queueDirty(sectionPos.x(), sectionPos.y(), sectionPos.z());
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_PRIMARY_SECTION_DIRTY_REQUESTS);

            int neighborRequests = 0;
            int neighborAvoided = 0;

            if (touchWest) {
                if (rebuildWest) {
                    queueDirty(sectionPos.x() - 1, sectionPos.y(), sectionPos.z());
                    neighborRequests++;
                } else {
                    neighborAvoided++;
                }
            }
            if (touchEast) {
                if (rebuildEast) {
                    queueDirty(sectionPos.x() + 1, sectionPos.y(), sectionPos.z());
                    neighborRequests++;
                } else {
                    neighborAvoided++;
                }
            }
            if (touchDown) {
                if (rebuildDown) {
                    queueDirty(sectionPos.x(), sectionPos.y() - 1, sectionPos.z());
                    neighborRequests++;
                } else {
                    neighborAvoided++;
                }
            }
            if (touchUp) {
                if (rebuildUp) {
                    queueDirty(sectionPos.x(), sectionPos.y() + 1, sectionPos.z());
                    neighborRequests++;
                } else {
                    neighborAvoided++;
                }
            }
            if (touchNorth) {
                if (rebuildNorth) {
                    queueDirty(sectionPos.x(), sectionPos.y(), sectionPos.z() - 1);
                    neighborRequests++;
                } else {
                    neighborAvoided++;
                }
            }
            if (touchSouth) {
                if (rebuildSouth) {
                    queueDirty(sectionPos.x(), sectionPos.y(), sectionPos.z() + 1);
                    neighborRequests++;
                } else {
                    neighborAvoided++;
                }
            }

            ExcavatorProfiler.add(
                    ExcavatorProfiler.Counter.CLIENT_NEIGHBOR_SECTION_DIRTY_REQUESTS,
                    neighborRequests
            );
            ExcavatorProfiler.add(
                    ExcavatorProfiler.Counter.CLIENT_NEIGHBOR_SECTION_DIRTY_AVOIDED_AIR,
                    neighborAvoided
            );
        } finally {
            ExcavatorLightDebugContext.exit();
            ExcavatorProfiler.end(ExcavatorProfiler.Section.CLIENT_BLOCK_UPDATE_APPLY, profile);
        }
    }

    private static boolean neighborNeedsRebuild(ClientLevel level, BlockPos pos) {
        // Do not load neighboring chunks for remeshing; normal chunk sync builds their mesh.
        if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return false;
        return !level.getBlockState(pos).isAir();
    }

    /** Captures only row-sweep changes; final lighting is still computed by vanilla. */
    public static boolean captureRowLightingCheck(BlockPos pos) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || pendingLevel != level) return false;
        long key = SectionPos.asLong(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        RowLightSection row = ROW_LIGHT_SECTIONS.get(key);
        if (row == null) {
            row = new RowLightSection();
            ROW_LIGHT_SECTIONS.put(key, row);
            ExcavatorProfiler.recordMax(ExcavatorProfiler.Counter.CLIENT_ROW_LIGHT_PENDING_SECTIONS_PEAK,
                    ROW_LIGHT_SECTIONS.size());
            int distanceDelay = ROW_LIGHT_DELAY_NEAR;
            if (lastViewState != null) {
                SectionPos section = SectionPos.of(key);
                double dx = section.minBlockX() + 8.0 - lastViewState.eyeX;
                double dy = section.minBlockY() + 8.0 - lastViewState.eyeY;
                double dz = section.minBlockZ() + 8.0 - lastViewState.eyeZ;
                if (dx * dx + dy * dy + dz * dz > 96.0 * 96.0) distanceDelay = ROW_LIGHT_DELAY_FAR;
            }
            row.dueTick = clientTickIndex + distanceDelay;
            ROW_LIGHT_WHEEL[(int) (row.dueTick & ROW_LIGHT_WHEEL_MASK)].enqueue(key);
        }
        // BitSet index visits X in order within each (Y, Z) row, then the next row.
        int index = ((pos.getY() & 15) << 8) | ((pos.getZ() & 15) << 4) | (pos.getX() & 15);
        if (!row.positions.get(index)) {
            row.positions.set(index);
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_BATCHED_LIGHT_QUEUED);
        } else {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_BATCHED_LIGHT_DUPLICATES);
        }
        return true;
    }

    private static void flushRowLighting(ClientLevel level, boolean all) {
        if (all) {
            for (var entry : ROW_LIGHT_SECTIONS.long2ObjectEntrySet()) {
                submitRowLighting(level, entry.getLongKey(), entry.getValue());
            }
            ROW_LIGHT_SECTIONS.clear();
            for (LongArrayFIFOQueue wheel : ROW_LIGHT_WHEEL) wheel.clear();
            return;
        }
        LongArrayFIFOQueue wheel = ROW_LIGHT_WHEEL[(int) (clientTickIndex & ROW_LIGHT_WHEEL_MASK)];
        while (!wheel.isEmpty()) {
            long key = wheel.dequeueLong();
            RowLightSection row = ROW_LIGHT_SECTIONS.get(key);
            if (row == null || row.dueTick != clientTickIndex) continue;
            submitRowLighting(level, key, row);
            ROW_LIGHT_SECTIONS.remove(key);
        }
    }

    private static void submitRowLighting(ClientLevel level, long key, RowLightSection row) {
        SectionPos section = SectionPos.of(key);
        if (!level.hasChunk(section.x(), section.z())) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_ROW_LIGHT_UNLOADED_DROPS);
            return;
        }
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
        int count = 0;
        // Full final block states are already present; enqueue entire row sections together.
        for (int idx = row.positions.nextSetBit(0); idx >= 0; idx = row.positions.nextSetBit(idx + 1)) {
            mutable.set(section.minBlockX() + (idx & 15),
                    section.minBlockY() + ((idx >>> 8) & 15),
                    section.minBlockZ() + ((idx >>> 4) & 15));
            level.getChunkSource().getLightEngine().checkBlock(mutable.immutable());
            count++;
        }
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_BATCHED_LIGHT_SUBMITTED, count);
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_BATCHED_LIGHT_SECTIONS_FLUSHED);
    }

    private static LongArrayFIFOQueue[] createRowLightWheel() {
        LongArrayFIFOQueue[] wheel = new LongArrayFIFOQueue[ROW_LIGHT_WHEEL_SIZE];
        for (int i = 0; i < wheel.length; i++) wheel[i] = new LongArrayFIFOQueue();
        return wheel;
    }

    private static void clearRowLighting() {
        ROW_LIGHT_SECTIONS.clear();
        for (LongArrayFIFOQueue wheel : ROW_LIGHT_WHEEL) wheel.clear();
    }

    private static void queueDirty(int sectionX, int sectionY, int sectionZ) {
        queueDirty(SectionPos.asLong(sectionX, sectionY, sectionZ));
    }

    private static boolean suppressRemesh(BlockUpdateDebugMode mode) {
        return mode == BlockUpdateDebugMode.NO_REMESH
                || mode == BlockUpdateDebugMode.NO_LIGHT
                || mode == BlockUpdateDebugMode.NO_BLOCK_SYNC;
    }

    private static void queueDirty(long packedSection) {
        // A diagnostic NO_REMESH run must not even create a scheduled wheel entry.
        // Remember the section so switching back to NORMAL can rebuild it later.
        if (suppressRemesh(LaserExcavatorClientConfig.blockUpdateDebugMode())) {
            if (DEBUG_SUPPRESSED_DIRTY_SECTIONS.add(packedSection)) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_REMESH_SECTIONS_SUPPRESSED);
            }
            return;
        }

        DirtySectionState state = DIRTY_SECTIONS.get(packedSection);
        if (state != null) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_SECTION_DIRTY_ABSORBED_PENDING);
            return;
        }

        SectionPos sectionPos = SectionPos.of(packedSection);
        int intervalTicks = scheduledIntervalTicks(lastViewState, sectionPos);
        long candidateTick = clientTickIndex + intervalTicks;
        state = new DirtySectionState(clientTickIndex);
        DIRTY_SECTIONS.put(packedSection, state);
        scheduleRefresh(packedSection, state, candidateTick, intervalTicks);
    }

    private static int scheduledIntervalTicks(ViewState view, SectionPos section) {
        return refreshIntervalTicks(view, section);
    }

    private static void scheduleRefresh(
            long packedSection,
            DirtySectionState state,
            long scheduledTick,
            int intervalTicks
    ) {
        state.scheduledTick = Math.max(clientTickIndex + 1L, scheduledTick);
        state.scheduledIntervalTicks = Math.max(1, intervalTicks);
        REMESH_WHEEL[(int) (state.scheduledTick & REMESH_WHEEL_MASK)].enqueue(packedSection);
    }

    /** Compute a continuous distance-based interval for section remeshing. */
    private static int refreshIntervalTicks(ViewState view, SectionPos sectionPos) {
        if (view == null) return MIN_REFRESH_TICKS;

        double dx = sectionPos.minBlockX() + 8.0 - view.eyeX;
        double dy = sectionPos.minBlockY() + 8.0 - view.eyeY;
        double dz = sectionPos.minBlockZ() + 8.0 - view.eyeZ;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (distance <= MIN_REFRESH_DISTANCE) return MIN_REFRESH_TICKS;
        if (distance >= MAX_REFRESH_DISTANCE) return MAX_REFRESH_TICKS;

        double t = (distance - MIN_REFRESH_DISTANCE) / (MAX_REFRESH_DISTANCE - MIN_REFRESH_DISTANCE);
        double curved = Math.pow(t, REFRESH_FALLOFF_EXPONENT);
        return MIN_REFRESH_TICKS + (int) Math.round(curved * (MAX_REFRESH_TICKS - MIN_REFRESH_TICKS));
    }

    /** Schedule dirty sections in the wheel; there is no FIFO remesh backlog. */
    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        clientTickIndex++;

        if (level == null) {
            DIRTY_SECTIONS.clear();
            clearRowLighting();
            DEBUG_SUPPRESSED_DIRTY_SECTIONS.clear();
            clearRemeshWheel();
            pendingLevel = null;
            lastViewState = null;
            lastDebugMode = BlockUpdateDebugMode.NORMAL;
            return;
        }
        if (pendingLevel != level) {
            clearForLevel(level);
            return;
        }

        ViewState previousView = lastViewState;
        lastViewState = captureViewState(minecraft);
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_SECTION_DIRTY_SCHEDULER_TICKS);

        BlockUpdateDebugMode debugMode = LaserExcavatorClientConfig.blockUpdateDebugMode();
        // Flush held light checks when leaving row-batching mode.
        if (debugMode == BlockUpdateDebugMode.DIRECT_LIGHT
                || debugMode == BlockUpdateDebugMode.NO_LIGHT
                || debugMode == BlockUpdateDebugMode.NO_BLOCK_SYNC) {
            if (!ROW_LIGHT_SECTIONS.isEmpty()) flushRowLighting(level, true);
        } else {
            flushRowLighting(level, false);
        }

        // Debug suppression retains dirty sections for a catch-up rebuild on return to NORMAL.
        if (suppressRemesh(debugMode)) {
            long before = DEBUG_SUPPRESSED_DIRTY_SECTIONS.size();
            DEBUG_SUPPRESSED_DIRTY_SECTIONS.addAll(DIRTY_SECTIONS.keySet());
            long added = DEBUG_SUPPRESSED_DIRTY_SECTIONS.size() - before;
            if (added > 0L) {
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_REMESH_SECTIONS_SUPPRESSED, added);
            }
            DIRTY_SECTIONS.clear();
            clearRemeshWheel();
            lastDebugMode = debugMode;
            return;
        }

        // Restore a deferred visual snapshot when diagnostics are switched off.
        if (!DEBUG_SUPPRESSED_DIRTY_SECTIONS.isEmpty()) {
            long catchup = DEBUG_SUPPRESSED_DIRTY_SECTIONS.size();
            var iterator = DEBUG_SUPPRESSED_DIRTY_SECTIONS.iterator();
            while (iterator.hasNext()) queueDirty(iterator.nextLong());
            DEBUG_SUPPRESSED_DIRTY_SECTIONS.clear();
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_REMESH_CATCHUP_SECTIONS, catchup);
        }
        lastDebugMode = debugMode;

        // On 16-block camera-region changes, promote nearby snapshots without scanning all pending sections each
        // tick.
        if (viewSectionChanged(previousView, lastViewState) && !DIRTY_SECTIONS.isEmpty()) {
            promotePendingForViewChange();
        }

        int pendingCount = DIRTY_SECTIONS.size();
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_SECTION_DIRTY_PENDING_SAMPLES, pendingCount);
        ExcavatorProfiler.recordMax(ExcavatorProfiler.Counter.CLIENT_SECTION_DIRTY_PENDING_PEAK, pendingCount);
        if (pendingCount == 0) {
            clearRemeshWheel();
            return;
        }

        long profile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.CLIENT_SECTION_DIRTY_FLUSH);
        try {
            processCurrentWheelSlot(minecraft, level);
        } finally {
            ExcavatorProfiler.end(ExcavatorProfiler.Section.CLIENT_SECTION_DIRTY_FLUSH, profile);
        }
    }

    private static void promotePendingForViewChange() {
        var iterator = DIRTY_SECTIONS.long2ObjectEntrySet().fastIterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            long packedSection = entry.getLongKey();
            DirtySectionState state = entry.getValue();
            SectionPos sectionPos = SectionPos.of(packedSection);
            int intervalTicks = scheduledIntervalTicks(lastViewState, sectionPos);
            long candidateTick = clientTickIndex + intervalTicks;
            if (candidateTick < state.scheduledTick) {
                scheduleRefresh(packedSection, state, candidateTick, intervalTicks);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_SECTION_REFRESH_PROMOTIONS);
            }
        }
    }

    private static void processCurrentWheelSlot(Minecraft minecraft, ClientLevel level) {
        LongArrayFIFOQueue bucket = REMESH_WHEEL[(int) (clientTickIndex & REMESH_WHEEL_MASK)];
        if (bucket.isEmpty()) return;

        long entriesVisited = 0L;
        long staleEntries = 0L;
        long dueEntries = 0L;
        long skippedUnloaded = 0L;
        long dirtyAgeTotal = 0L;
        int submitted = 0;
        while (!bucket.isEmpty()) {
            long packedSection = bucket.dequeueLong();
            entriesVisited++;
            DirtySectionState state = DIRTY_SECTIONS.get(packedSection);
            if (state == null || state.scheduledTick != clientTickIndex) {
                staleEntries++;
                continue;
            }
            dueEntries++;
            SectionPos section = SectionPos.of(packedSection);
            if (!level.hasChunk(section.x(), section.z())) {
                DIRTY_SECTIONS.remove(packedSection);
                skippedUnloaded++;
                continue;
            }
            minecraft.levelRenderer.setSectionDirty(section.x(), section.y(), section.z());
            DIRTY_SECTIONS.remove(packedSection);
            submitted++;
            long age = Math.max(0L, clientTickIndex - state.firstDirtyTick);
            dirtyAgeTotal += age;
            ExcavatorProfiler.recordMax(ExcavatorProfiler.Counter.CLIENT_SECTION_DIRTY_AGE_TICKS_MAX, age);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_SECTION_REFRESH_INTERVAL_TICKS_TOTAL,
                    state.scheduledIntervalTicks);
        }
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_SECTION_REFRESH_WHEEL_ENTRIES, entriesVisited);
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_SECTION_REFRESH_STALE_WHEEL_ENTRIES, staleEntries);
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_SECTION_REFRESH_DUE_ENTRIES, dueEntries);
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_UNIQUE_SECTION_DIRTY_CALLS, submitted);
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_SECTION_DIRTY_AGE_TICKS_TOTAL, dirtyAgeTotal);
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_SECTION_DIRTY_SKIPPED_UNLOADED, skippedUnloaded);
    }

    private static boolean viewSectionChanged(ViewState before, ViewState after) {
        if (before == null || after == null) return before != after;
        return before.sectionX != after.sectionX
                || before.sectionY != after.sectionY
                || before.sectionZ != after.sectionZ;
    }

    private static ViewState captureViewState(Minecraft minecraft) {
        if (minecraft.player == null) return null;
        Vec3 eye = minecraft.player.getEyePosition();
        return new ViewState(
                eye.x,
                eye.y,
                eye.z,
                SectionPos.blockToSectionCoord((int) Math.floor(eye.x)),
                SectionPos.blockToSectionCoord((int) Math.floor(eye.y)),
                SectionPos.blockToSectionCoord((int) Math.floor(eye.z))
        );
    }

    private static void clearForLevel(ClientLevel level) {
        DIRTY_SECTIONS.clear();
        clearRowLighting();
        DEBUG_SUPPRESSED_DIRTY_SECTIONS.clear();
        clearRemeshWheel();
        pendingLevel = level;
        lastViewState = captureViewState(Minecraft.getInstance());
        lastDebugMode = LaserExcavatorClientConfig.blockUpdateDebugMode();
    }

    private static LongArrayFIFOQueue[] createRemeshWheel() {
        LongArrayFIFOQueue[] wheel = new LongArrayFIFOQueue[REMESH_WHEEL_SIZE];
        for (int i = 0; i < wheel.length; i++) wheel[i] = new LongArrayFIFOQueue();
        return wheel;
    }

    private static void clearRemeshWheel() {
        for (LongArrayFIFOQueue bucket : REMESH_WHEEL) bucket.clear();
    }

    private static final class DirtySectionState {
        final long firstDirtyTick;
        long scheduledTick;
        int scheduledIntervalTicks;

        DirtySectionState(long tick) {
            this.firstDirtyTick = tick;
        }
    }

    private static final class RowLightSection {
        final BitSet positions = new BitSet(4096);
        long dueTick;
    }

    private record ViewState(
            double eyeX,
            double eyeY,
            double eyeZ,
            int sectionX,
            int sectionY,
            int sectionZ
    ) {}
}
