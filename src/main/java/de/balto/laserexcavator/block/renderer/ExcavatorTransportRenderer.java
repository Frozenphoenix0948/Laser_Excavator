package de.balto.laserexcavator.block.renderer;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import java.util.Arrays;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorArea;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.TransportDebugMode;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.LightLayer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3f;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class ExcavatorTransportRenderer {
    // Block billboards taper across 16 cached size bands; precompute corners once per frame.
    private static final float BLOCK_BILLBOARD_MIN_SCALE = 0.60F;
    private static final int BLOCK_BILLBOARD_TAPER_BAND_COUNT = 16;
    private static final int BLOCK_BILLBOARD_TAPER_LAST_BAND = BLOCK_BILLBOARD_TAPER_BAND_COUNT - 1;
    private static final float[] BLOCK_BILLBOARD_TAPER_SCALES = createBlockBillboardTaperScales();

    private static final byte DISTANCE_TIER_UNCLASSIFIED = -1;
    private static final byte DISTANCE_TIER_INDIVIDUAL = 0;
    private static final byte DISTANCE_TIER_BATCHED = 1;
    private static final byte DISTANCE_TIER_HIDDEN = 2;

    private static final byte VISUAL_BLOCK_CUBE = 0;
    private static final byte VISUAL_BLOCK_BILLBOARD = 1;
    private static final byte VISUAL_BLOCK_MARKER = 2;
    private static final byte VISUAL_ITEM_BILLBOARD = 3;
    private static final byte VISUAL_ITEM_MARKER = 4;

    private static final byte TRANSPORT_PHASE_LIFT = 0;
    private static final byte TRANSPORT_PHASE_FIELD = 1;
    private static final byte TRANSPORT_PHASE_DESCENT = 2;

    // Bound expiration cleanup; update spatial membership separately via predicted 16-block crossing ticks.
    private static final int MAX_CLEANUP_OPERATIONS_PER_FRAME = 6;
    private static final long CAMERA_CHANGE_CACHE_GRACE_TICKS = 20L;
    private static final int SPATIAL_REGION_SIZE = 16;
    private static final int SPATIAL_REGION_SHIFT = 4;
    private static final int REGION_TIMING_WHEEL_SIZE = 128;
    private static final int REGION_TIMING_WHEEL_MASK = REGION_TIMING_WHEEL_SIZE - 1;
    // Refresh membership once per tick; 2-block padding covers <1.5-block/tick smoothstep motion.
    private static final double REGION_TICK_MOTION_PADDING = 2.0D;
    private static final double REGION_PREDICTION_EPSILON = 1.0E-6D;

    // Padded 16^3 regions are culled only when wholly outside the frustum.
    private static final double TRANSPORT_REGION_FRUSTUM_PADDING = 2.5D;
    private static final double BLOCK_ROTATION_RADIANS_PER_TICK = Math.toRadians(5.0D);
    private static final double ITEM_ROTATION_RADIANS_PER_TICK = Math.toRadians(9.0D);

    private static final RenderType TRANSPORT_ATLAS_RENDER_TYPE = RenderTypes.entityCutout(TextureAtlas.LOCATION_BLOCKS);
    private static final RenderType ITEM_ATLAS_RENDER_TYPE = RenderTypes.entityCutout(TextureAtlas.LOCATION_ITEMS);

    private final ExcavatorTransportGeometry.Position transportPosition = new ExcavatorTransportGeometry.Position();
    private final BlockPos.MutableBlockPos regionLightSamplePos = new BlockPos.MutableBlockPos();
    private ExcavatorTransportGeometry.RotatingCube rotatingCubeGeometry;
    private ExcavatorTransportGeometry.RotatingBillboard blockBillboardGeometry;
    private final float[][] blockBillboardBandCornerX = new float[BLOCK_BILLBOARD_TAPER_BAND_COUNT][4];
    private final float[][] blockBillboardBandCornerY = new float[BLOCK_BILLBOARD_TAPER_BAND_COUNT][4];
    private final float[][] blockBillboardBandCornerZ = new float[BLOCK_BILLBOARD_TAPER_BAND_COUNT][4];
    private ExcavatorTransportGeometry.RotatingBillboard itemBillboardGeometry;
    private final Vector3f normalScratch = new Vector3f();
    private boolean blockNormalsPrepared;
    private int cubeProfileSampleCursor;
    private int billboardProfileSampleCursor;
    private int regionMigrationProfileSampleCursor;
    private float blockBillboardNormalX;
    private float blockBillboardNormalY;
    private float blockBillboardNormalZ;
    private float cubeSouthNormalX;
    private float cubeSouthNormalY;
    private float cubeSouthNormalZ;
    private float cubeNorthNormalX;
    private float cubeNorthNormalY;
    private float cubeNorthNormalZ;
    private float cubeEastNormalX;
    private float cubeEastNormalY;
    private float cubeEastNormalZ;
    private float cubeWestNormalX;
    private float cubeWestNormalY;
    private float cubeWestNormalZ;
    private float cubeUpNormalX;
    private float cubeUpNormalY;
    private float cubeUpNormalZ;
    private float cubeDownNormalX;
    private float cubeDownNormalY;
    private float cubeDownNormalZ;
    private float cachedBlockHalfSize = Float.NaN;
    private float cachedItemHalfSize = Float.NaN;
    private float billboardDistanceSq;
    private float blockBillboardShrinkStartSq;
    private float blockBillboardShrinkInvRangeSq;
    private float largeMarkerDistanceSq;
    private float smallMarkerDistanceSq;
    private float batchDistance;
    private float batchDistanceSq;
    private int maxBatchedMarkers;
    private int minBatchedMarkers;
    private float batchFalloffExponent;
    private float transportMaxRenderDistance;
    private float transportMaxRenderDistanceSq;

    // Share camera, trigonometry and geometry state across all block-entity renders in one frame.
    private long lastVisualConfigGameTime = Long.MIN_VALUE;
    private long lastPreparedRenderTimeBits = Long.MIN_VALUE;
    private double frameCameraWorldX;
    private double frameCameraWorldY;
    private double frameCameraWorldZ;
    private Frustum frameFrustum;
    private final FrustumCullStats reusableFrustumCullStats = new FrustumCullStats();
    /**
     * Cache transports in 16^3 current-position regions, with O(1) migrations and INDIVIDUAL/BATCHED/HIDDEN
     * region LOD.
     */
    private final Map<ExcavatorBlockEntity, TransportRenderState> transportStates = new WeakHashMap<>();
    private int batchRepresentativeVisibilityStamp;

    static final class FramePreparation {
        private boolean prepared;
        private TransportRenderState state;
    }

    FramePreparation newFramePreparation() { return new FramePreparation(); }

    static RenderType atlasRenderType() { return TRANSPORT_ATLAS_RENDER_TYPE; }
    static RenderType itemAtlasRenderType() { return ITEM_ATLAS_RENDER_TYPE; }

    public static void flushMarkers(RenderLevelStageEvent.AfterOpaqueFeatures event) { MarkerBatch.flush(event); }

    public static void clearMarkers() { MarkerBatch.clear(); }

    void render(ExcavatorClientVisuals.VisualSet visuals, ClientLevel level, ExcavatorBlockEntity blockEntity,
                float partialTick, PoseStack.Pose pose, VertexConsumer atlasConsumer, Frustum frustum, FramePreparation preparation) {
        frameFrustum = frustum;
        renderInternal(visuals, level, blockEntity, partialTick, pose, atlasConsumer, DISTANCE_TIER_UNCLASSIFIED, preparation);
    }

    /** Synthetic benchmarks reuse the production transport path; AUTO uses the normal distance classifier. */
    void renderForStressTest(
            ExcavatorClientVisuals.VisualSet visuals,
            ClientLevel level,
            ExcavatorBlockEntity blockEntity,
            float partialTick,
            PoseStack.Pose basePose,
            VertexConsumer providedAtlasConsumer,
            byte forcedTier,
            FramePreparation preparation
    ) {
        frameFrustum = ExcavatorViewFrustum.current(Minecraft.getInstance().gameRenderer.getMainCamera());
        renderInternal(visuals, level, blockEntity, partialTick, basePose, providedAtlasConsumer, forcedTier, preparation);
    }

    void renderItemBillboards(ExcavatorClientVisuals.VisualSet visuals, ClientLevel level, ExcavatorBlockEntity blockEntity,
                              float partialTick, PoseStack.Pose pose, VertexConsumer consumer, Frustum frustum, FramePreparation preparation) {
        renderItemBillboardsInternal(visuals, level, blockEntity, partialTick, pose, consumer, frustum, DISTANCE_TIER_UNCLASSIFIED, preparation);
    }

    void renderItemBillboardsForStressTest(ExcavatorClientVisuals.VisualSet visuals, ClientLevel level, ExcavatorBlockEntity blockEntity,
                                          float partialTick, PoseStack.Pose pose, VertexConsumer consumer, byte forcedTier,
                                          FramePreparation preparation) {
        renderItemBillboardsInternal(visuals, level, blockEntity, partialTick, pose, consumer,
                ExcavatorViewFrustum.current(Minecraft.getInstance().gameRenderer.getMainCamera()), forcedTier, preparation);
    }

    private void renderItemBillboardsInternal(ExcavatorClientVisuals.VisualSet visuals, ClientLevel level, ExcavatorBlockEntity blockEntity,
                                              float partialTick, PoseStack.Pose pose, VertexConsumer consumer, Frustum frustum,
                                              byte forcedTier, FramePreparation preparation) {
        if (visuals.transports().isEmpty() || forcedTier == DISTANCE_TIER_HIDDEN
                || LaserExcavatorClientConfig.transportDebugMode() != TransportDebugMode.NORMAL) return;
        boolean profiling = ExcavatorProfiler.isEnabled();
        long itemProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.Section.TRANSPORT_RENDER);
        long gameTime = level.getGameTime();
        double renderGameTime = gameTime + partialTick;
        BlockPos origin = blockEntity.getBlockPos();
        TransportRenderState state = prepareTransportState(preparation, visuals, blockEntity,
                gameTime, renderGameTime, origin, forcedTier, profiling);
        if (state != null) {
            float cameraX = (float) (frameCameraWorldX - origin.getX());
            float cameraY = (float) (frameCameraWorldY - origin.getY());
            float cameraZ = (float) (frameCameraWorldZ - origin.getZ());
            frameFrustum = frustum;
            for (TransportRegion region : state.individualRegions) {
                if (!isTransportRegionVisible(region, null)) continue;
                for (CachedTransport cached : region.members) {
                    if (cached.blockItem) continue;
                    calculateCachedTransportPosition(cached, renderGameTime);
                    float dx = cameraX - transportPosition.x;
                    float dy = cameraY - transportPosition.y;
                    float dz = cameraZ - transportPosition.z;
                    if (dx * dx + dy * dy + dz * dz >= smallMarkerDistanceSq || !ensureTransportAppearance(cached, level)
                            || cached.itemTexture.blockAtlas()) continue;
                    renderTexturedItemBillboard(pose, consumer, cached.itemTexture,
                            transportPosition.x, transportPosition.y, transportPosition.z,
                            resolveRegionPackedLight(cached.region, level, origin, profiling));
                }
            }
        }
        ExcavatorProfiler.end(ExcavatorProfiler.Section.TRANSPORT_RENDER, itemProfile);
    }

    void clearCachedState(ExcavatorBlockEntity blockEntity) {
        transportStates.remove(blockEntity);
    }

    void clearCachedStateIfInactive(ExcavatorBlockEntity blockEntity, long gameTime) {
        TransportRenderState state = transportStates.get(blockEntity);
        if (state != null && gameTime - state.lastVisibleGameTime >= CAMERA_CHANGE_CACHE_GRACE_TICKS) {
            clearCachedState(blockEntity);
        }
    }

    void clearAllCachedStates() {
        transportStates.clear();
    }

    static byte stressTierAuto() { return DISTANCE_TIER_UNCLASSIFIED; }
    static byte stressTierIndividual() { return DISTANCE_TIER_INDIVIDUAL; }
    static byte stressTierBatched() { return DISTANCE_TIER_BATCHED; }
    static byte stressTierHidden() { return DISTANCE_TIER_HIDDEN; }

    private void renderInternal(
            ExcavatorClientVisuals.VisualSet visuals,
            ClientLevel level,
            ExcavatorBlockEntity blockEntity,
            float partialTick,
            PoseStack.Pose basePose,
            VertexConsumer providedAtlasConsumer,
            byte forcedTier,
            FramePreparation preparation
    ) {
        List<ExcavatorClientVisuals.TransportVisual> transports = visuals.transports();
        if (transports.isEmpty()) {
            transportStates.remove(blockEntity);
            return;
        }

        TransportDebugMode debugMode = LaserExcavatorClientConfig.transportDebugMode();
        if (debugMode == TransportDebugMode.DISABLED) {
            transportStates.remove(blockEntity);
            return;
        }

        boolean profiling = ExcavatorProfiler.isEnabled();
        long transportProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.Section.TRANSPORT_RENDER);
        long gameTime = level.getGameTime();
        double renderGameTime = gameTime + partialTick;
        BlockPos origin = blockEntity.getBlockPos();
        TransportRenderState state = prepareTransportState(preparation, visuals, blockEntity,
                gameTime, renderGameTime, origin, forcedTier, profiling);
        if (state == null) {
            ExcavatorProfiler.end(ExcavatorProfiler.Section.TRANSPORT_RENDER, transportProfile);
            return;
        }

        float cameraX = (float) (frameCameraWorldX - origin.getX());
        float cameraY = (float) (frameCameraWorldY - origin.getY());
        float cameraZ = (float) (frameCameraWorldZ - origin.getZ());
        blockNormalsPrepared = false;
        VertexConsumer atlasConsumer = null;
        // If all conservative region bounds are HIDDEN, skip the entire transport renderer.
        if (!state.regions.isEmpty() && state.hiddenRegions.size() == state.regions.size()) {
            if (profiling) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.TRANSPORT_HIDDEN_ALL_REGIONS_EARLY_RETURNS);
                ExcavatorProfiler.add(
                        ExcavatorProfiler.Counter.TRANSPORT_HIDDEN_ALL_REGIONS_VISUALS_SKIPPED,
                        state.activeTransportCount
                );
                ExcavatorProfiler.add(
                        ExcavatorProfiler.Counter.TRANSPORT_ACTIVE_TRANSPORT_SAMPLES,
                        state.activeTransportCount
                );
                ExcavatorProfiler.add(
                        ExcavatorProfiler.Counter.TRANSPORT_ACTIVE_REGION_SAMPLES,
                        state.regions.size()
                );
                ExcavatorProfiler.add(
                        ExcavatorProfiler.Counter.TRANSPORT_HIDDEN_REGIONS,
                        state.hiddenRegions.size()
                );
                ExcavatorProfiler.add(
                        ExcavatorProfiler.Counter.TRANSPORT_HIDDEN_SOURCE_VISUALS,
                        state.activeTransportCount
                );
            }
            ExcavatorProfiler.end(ExcavatorProfiler.Section.TRANSPORT_RENDER, transportProfile);
            return;
        }

        if (debugMode == TransportDebugMode.MARKERS_ONLY) {
            renderMarkersOnlyDiagnostic(
                    state, level, origin, renderGameTime, cameraX, cameraY, cameraZ, profiling
            );
            ExcavatorProfiler.end(ExcavatorProfiler.Section.TRANSPORT_RENDER, transportProfile);
            return;
        }

        boolean emitGeometry = debugMode != TransportDebugMode.PROCESS_ONLY;

        int blockCubes = 0;
        int blockBillboards = 0;
        int itemBillboards = 0;
        int individualMarkers = 0;
        int individualVisited = 0;
        FrustumCullStats frustumCullStats = profiling ? reusableFrustumCullStats : null;
        if (frustumCullStats != null) frustumCullStats.reset();

        List<TransportRegion> frameIndividualRegions = state.individualRegions;
        List<TransportRegion> frameBatchedRegions = state.batchedRegions;

        float nearestBatchedRegionDistanceSq = nearestBatchedRegionDistanceSq(frameBatchedRegions);
        int batchTargetMarkers = calculateBatchTargetMarkers(nearestBatchedRegionDistanceSq);

        // Representation (cube, billboard, marker) follows exact distance; region membership is
        // representation-independent.
        long individualProfile = ExcavatorProfiler.begin(
                profiling, ExcavatorProfiler.TransportSubsection.INDIVIDUAL_TRANSPORTS
        );
        if (emitGeometry && !frameIndividualRegions.isEmpty()) {
            atlasConsumer = providedAtlasConsumer;
        }
        for (TransportRegion region : frameIndividualRegions) {
            if (!isTransportRegionVisible(region, frustumCullStats)) continue;
            for (CachedTransport cached : region.members) {
                byte representation = renderIndividualTransport(
                        cached, level, origin, renderGameTime, cameraX, cameraY, cameraZ,
                        basePose, atlasConsumer, profiling, emitGeometry
                );
                if (profiling) {
                    individualVisited++;
                    if (representation == VISUAL_BLOCK_CUBE) blockCubes++;
                    else if (representation == VISUAL_BLOCK_BILLBOARD) blockBillboards++;
                    else if (representation == VISUAL_ITEM_BILLBOARD) itemBillboards++;
                    else individualMarkers++;
                }
            }
        }
        ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.INDIVIDUAL_TRANSPORTS, individualProfile);

        long batchProfile = ExcavatorProfiler.begin(
                profiling, ExcavatorProfiler.TransportSubsection.BATCHED_MARKERS
        );
        int batchedMarkersQueued = queueBatchedRegionMarkers(
                frameBatchedRegions, state.visibleRegionScratch, state.batchedRepresentatives,
                level, origin, renderGameTime, batchTargetMarkers,
                cameraX, cameraY, cameraZ, frustumCullStats, profiling, emitGeometry
        );
        ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.BATCHED_MARKERS, batchProfile);

        if (profiling) {
            ExcavatorProfiler.add(
                    ExcavatorProfiler.Counter.TRANSPORTS_VISITED,
                    (long) individualVisited + batchedMarkersQueued
            );
            int activeRegions = state.regions.size();
            int activeTransports = state.activeTransportCount;
            int batchedSourceVisuals = 0;
            int hiddenSourceVisuals = 0;
            for (TransportRegion region : state.batchedRegions) batchedSourceVisuals += region.members.size();
            for (TransportRegion region : state.hiddenRegions) hiddenSourceVisuals += region.members.size();
            ExcavatorProfiler.add(
                    ExcavatorProfiler.Counter.TRANSPORT_ACTIVE_TRANSPORT_SAMPLES,
                    activeTransports
            );
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_ACTIVE_REGION_SAMPLES, activeRegions);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_INDIVIDUAL_REGIONS_VISITED, frameIndividualRegions.size());
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_BATCHED_REGIONS_VISITED, frameBatchedRegions.size());
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_HIDDEN_REGIONS, state.hiddenRegions.size());
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_HIDDEN_SOURCE_VISUALS, hiddenSourceVisuals);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_FRUSTUM_REGION_TESTS, frustumCullStats.regionsTested);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_FRUSTUM_REGIONS_CULLED, frustumCullStats.regionsCulled);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_FRUSTUM_MEMBERS_CULLED, frustumCullStats.membersCulled);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.BLOCK_CUBES_RENDERED, blockCubes);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.BLOCK_BILLBOARDS_RENDERED, blockBillboards);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.INDIVIDUAL_MARKERS_RENDERED, individualMarkers);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.NON_BLOCK_SPRITES_RENDERED, itemBillboards);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.BATCH_SOURCE_VISUALS, batchedSourceVisuals);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.BATCH_MARKERS_RENDERED, batchedMarkersQueued);
            if (batchTargetMarkers > 0) {
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.BATCH_TARGET_MARKERS_TOTAL, batchTargetMarkers);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.BATCH_TARGET_MARKER_SAMPLES);
            }
        }

        ExcavatorProfiler.end(ExcavatorProfiler.Section.TRANSPORT_RENDER, transportProfile);
    }

    private TransportRenderState prepareTransportState(FramePreparation preparation, ExcavatorClientVisuals.VisualSet visuals,
                                                        ExcavatorBlockEntity blockEntity, long gameTime,
                                                        double renderGameTime, BlockPos origin, byte forcedTier, boolean profiling) {
        if (preparation.prepared) return preparation.state;
        preparation.prepared = true;
        long frameProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.TransportSubsection.FRAME_SETUP);
        prepareSharedFrameState(gameTime, renderGameTime);
        ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.FRAME_SETUP, frameProfile);

        List<ExcavatorClientVisuals.TransportVisual> transports = visuals.transports();
        if (transports.isEmpty()) {
            transportStates.remove(blockEntity);
            return null;
        }
        long hiddenProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.TransportSubsection.HIDDEN_WHOLE_EFFECT_TEST);
        boolean wholeEffectHidden = forcedTier == DISTANCE_TIER_HIDDEN
                || (isAutomaticTierMode(forcedTier) && isWholeTransportEnvelopeHidden(blockEntity));
        ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.HIDDEN_WHOLE_EFFECT_TEST, hiddenProfile);
        if (wholeEffectHidden) {
            if (forcedTier == DISTANCE_TIER_HIDDEN) clearCachedState(blockEntity);
            else clearCachedStateIfInactive(blockEntity, gameTime);
            if (profiling) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.TRANSPORT_HIDDEN_WHOLE_EFFECT_REJECTS);
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_HIDDEN_WHOLE_EFFECT_VISUALS_SKIPPED, transports.size());
            }
            return null;
        }

        TransportRenderState state = transportStates.get(blockEntity);
        if (state == null || state.sourceVisuals != visuals
                || state.sourceResetRevision != visuals.transportResetRevision()
                || (state.lastRemovalRevision < visuals.transportRemovalRevision()
                && visuals.transportRemovalSequence(state.lastRemovalRevision + 1L) == Long.MIN_VALUE)) {
            state = new TransportRenderState(visuals);
            transportStates.put(blockEntity, state);
        }
        state.lastVisibleGameTime = gameTime;
        long cacheProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.TransportSubsection.CACHE_SYNC);
        syncNewTransports(state, transports, gameTime, renderGameTime, origin, profiling);
        ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.CACHE_SYNC, cacheProfile);
        cleanupTransportCacheBounded(state, visuals, profiling);
        if (LaserExcavatorClientConfig.transportDebugMode() != TransportDebugMode.DISABLED) {
            long membershipProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.TransportSubsection.REGION_MEMBERSHIP);
            updateSpatialRegionMembership(state, gameTime, renderGameTime, origin, profiling);
            ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.REGION_MEMBERSHIP, membershipProfile);
            long lodProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.TransportSubsection.SPATIAL_REGION_LOD);
            classifySpatialRegions(state, forcedTier, profiling);
            ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.SPATIAL_REGION_LOD, lodProfile);
        }
        preparation.state = state;
        return state;
    }

    private void renderMarkersOnlyDiagnostic(
            TransportRenderState state,
            ClientLevel level,
            BlockPos origin,
            double renderGameTime,
            float cameraX,
            float cameraY,
            float cameraZ,
            boolean profiling
    ) {
        FrustumCullStats stats = profiling ? reusableFrustumCullStats : null;
        if (stats != null) stats.reset();

        int queued = 0;
        for (TransportRegion region : state.regions) {
            if (!isTransportRegionVisible(region, stats)) continue;
            for (CachedTransport cached : region.members) {
                if (!cached.active) continue;
                calculateCachedTransportPosition(cached, renderGameTime);
                float relX = transportPosition.x - cameraX;
                float relY = transportPosition.y - cameraY;
                float relZ = transportPosition.z - cameraZ;
                float distanceSq = relX * relX + relY * relY + relZ * relZ;
                if (distanceSq > transportMaxRenderDistanceSq) continue;
                MarkerBatch.queueBatchedSmallMarker(
                        relX, relY, relZ,
                        resolveLitTransportMarkerColor(cached, level, origin, profiling)
                );
                queued++;
            }
        }

        if (profiling) {
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORTS_VISITED, queued);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_FRUSTUM_REGION_TESTS, stats.regionsTested);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_FRUSTUM_REGIONS_CULLED, stats.regionsCulled);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_FRUSTUM_MEMBERS_CULLED, stats.membersCulled);
        }
    }

    /** Ingest only appended transports into their current region; prediction-gated ticks update membership. */
    private void syncNewTransports(
            TransportRenderState state,
            List<ExcavatorClientVisuals.TransportVisual> transports,
            long gameTime,
            double renderGameTime,
            BlockPos origin,
            boolean profiling
    ) {
        int size = transports.size();
        if (size == 0) return;

        int firstNewIndex = size;
        for (int index = size - 1; index >= 0; index--) {
            ExcavatorClientVisuals.TransportVisual transport = transports.get(index);
            if (transport.sequenceId() <= state.lastSeenSequence) break;
            firstNewIndex = index;
        }
        if (firstNewIndex == size) return;

        int added = 0;
        int newRegions = 0;
        for (int index = firstNewIndex; index < size; index++) {
            ExcavatorClientVisuals.TransportVisual transport = transports.get(index);
            state.lastSeenSequence = Math.max(state.lastSeenSequence, transport.sequenceId());
            if (!hasRenderableTexture(transport)) continue;

            long endGameTime = transport.startGameTime() + transport.totalDurationTicks();
            if (gameTime >= endGameTime) continue;

            CachedTransport cached = new CachedTransport(transport, endGameTime);
            // Account for delayed packets by inserting visuals at their current interpolated positions.
            calculateCachedTransportPosition(cached, renderGameTime);
            int cellX = Mth.floor(cached.frameX) >> SPATIAL_REGION_SHIFT;
            int cellY = Mth.floor(cached.frameY) >> SPATIAL_REGION_SHIFT;
            int cellZ = Mth.floor(cached.frameZ) >> SPATIAL_REGION_SHIFT;
            long key = packSpatialRegionKey(cellX, cellY, cellZ);
            TransportRegion region = state.regionsByKey.get(key);
            if (region == null) {
                region = new TransportRegion(key, cellX, cellY, cellZ, origin);
                addRegion(state, region);
                if (profiling) newRegions++;
            }

            cached.active = true;
            addToRegion(state, region, cached);
            state.cachedBySequence.put(cached.sequenceId, cached);
            scheduleRegionCheck(state, cached, predictNextRegionCheckTick(cached, renderGameTime));
            if (profiling) added++;
        }

        if (profiling) {
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_CACHE_ADDITIONS, added);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_ADDITIONS, newRegions);
        }
    }

    /**
     * Before cache sync, reject the whole effect when its conservative excavation-to-destination envelope
     * lies beyond rendering range.
     */
    private boolean isWholeTransportEnvelopeHidden(ExcavatorBlockEntity blockEntity) {
        ExcavatorArea area = blockEntity.getExcavatorArea();
        BlockPos min = area.min();
        BlockPos max = area.max();
        BlockPos origin = blockEntity.getBlockPos();
        double fieldY = blockEntity.getForceFieldY();

        double minX = Math.min(min.getX(), origin.getX());
        double minY = Math.min(Math.min(min.getY(), origin.getY()), fieldY);
        double minZ = Math.min(min.getZ(), origin.getZ());
        double maxX = Math.max(max.getX() + 1.0D, origin.getX() + 1.0D);
        double maxY = Math.max(Math.max(max.getY() + 1.0D, origin.getY() + 1.0D), fieldY + 1.0D);
        double maxZ = Math.max(max.getZ() + 1.0D, origin.getZ() + 1.0D);

        return distanceSqToBounds3D(
                frameCameraWorldX, frameCameraWorldY, frameCameraWorldZ,
                minX, minY, minZ, maxX, maxY, maxZ
        ) >= transportMaxRenderDistanceSq;
    }

    /**
     * Check only due entries in a 128-bucket intrusive timing wheel; O(1) scheduling avoids full scans.
     * Catch up at most one rotation.
     */
    private void updateSpatialRegionMembership(
            TransportRenderState state,
            long gameTime,
            double renderGameTime,
            BlockPos origin,
            boolean profiling
    ) {
        if (state.lastRegionMembershipTick == gameTime) return;

        long previousTick = state.lastRegionMembershipTick;
        state.lastRegionMembershipTick = gameTime;

        long firstTick;
        if (previousTick == Long.MIN_VALUE || gameTime <= previousTick) {
            firstTick = gameTime;
        } else {
            long elapsed = gameTime - previousTick;
            firstTick = elapsed >= REGION_TIMING_WHEEL_SIZE
                    ? gameTime - REGION_TIMING_WHEEL_SIZE + 1L
                    : previousTick + 1L;
        }

        int bucketsVisited = 0;
        int wheelEntriesVisited = 0;
        int futureRotationSkips = 0;
        int checks = 0;
        int migrations = 0;
        int newRegions = 0;
        int removedRegions = 0;

        for (long tick = firstTick; tick <= gameTime; tick++) {
            int bucketIndex = (int) (tick & REGION_TIMING_WHEEL_MASK);
            bucketsVisited++;

            CachedTransport cached = state.regionCheckWheel[bucketIndex];
            while (cached != null) {
                CachedTransport next = cached.regionCheckNext;
                wheelEntriesVisited++;

                // Use absolute scheduled ticks to distinguish future rotations of the same wheel slot.
                if (!cached.active) {
                    unscheduleRegionCheck(state, cached);
                    cached = next;
                    continue;
                }
                if (cached.scheduledRegionCheckTick > gameTime) {
                    futureRotationSkips++;
                    cached = next;
                    continue;
                }

                unscheduleRegionCheck(state, cached);

                boolean sample = profiling && ((regionMigrationProfileSampleCursor++ & 0xFF) == 0);
                long sampled = ExcavatorProfiler.begin(
                        sample, ExcavatorProfiler.TransportSubsection.REGION_POSITION_SAMPLE
                );
                calculateCachedTransportPosition(cached, renderGameTime);
                ExcavatorProfiler.end(
                        ExcavatorProfiler.TransportSubsection.REGION_POSITION_SAMPLE, sampled
                );

                sampled = ExcavatorProfiler.begin(
                        sample, ExcavatorProfiler.TransportSubsection.REGION_KEY_SAMPLE
                );
                int cellX = Mth.floor(cached.frameX) >> SPATIAL_REGION_SHIFT;
                int cellY = Mth.floor(cached.frameY) >> SPATIAL_REGION_SHIFT;
                int cellZ = Mth.floor(cached.frameZ) >> SPATIAL_REGION_SHIFT;
                long key = packSpatialRegionKey(cellX, cellY, cellZ);
                TransportRegion current = cached.region;
                boolean sameRegion = current != null && current.key == key;
                ExcavatorProfiler.end(
                        ExcavatorProfiler.TransportSubsection.REGION_KEY_SAMPLE, sampled
                );

                checks++;
                if (!sameRegion) {
                    sampled = ExcavatorProfiler.begin(
                            sample, ExcavatorProfiler.TransportSubsection.REGION_MOVE_SAMPLE
                    );
                    TransportRegion target = state.regionsByKey.get(key);
                    if (target == null) {
                        target = new TransportRegion(key, cellX, cellY, cellZ, origin);
                        addRegion(state, target);
                        newRegions++;
                    }
                    if (moveToRegion(state, cached, target)) removedRegions++;
                    migrations++;
                    ExcavatorProfiler.end(
                            ExcavatorProfiler.TransportSubsection.REGION_MOVE_SAMPLE, sampled
                    );
                }

                scheduleRegionCheck(state, cached, predictNextRegionCheckTick(cached, renderGameTime));
                cached = next;
            }
        }

        if (profiling) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.TRANSPORT_REGION_TICK_PASSES);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_POTENTIAL_SCAN_VISITS, state.activeTransportCount);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_WHEEL_BUCKETS_VISITED, bucketsVisited);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_WHEEL_ENTRIES_VISITED, wheelEntriesVisited);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_WHEEL_FUTURE_SKIPS, futureRotationSkips);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_MEMBERSHIP_CHECKS, checks);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_MIGRATIONS, migrations);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_ADDITIONS, newRegions);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_REMOVALS, removedRegions);
        }
    }

    private static void scheduleRegionCheck(TransportRenderState state, CachedTransport cached, long tick) {
        unscheduleRegionCheck(state, cached);
        cached.scheduledRegionCheckTick = tick;
        if (tick == Long.MAX_VALUE || !cached.active) return;

        int bucketIndex = (int) (tick & REGION_TIMING_WHEEL_MASK);
        CachedTransport head = state.regionCheckWheel[bucketIndex];
        cached.regionCheckWheelIndex = bucketIndex;
        cached.regionCheckPrev = null;
        cached.regionCheckNext = head;
        if (head != null) head.regionCheckPrev = cached;
        state.regionCheckWheel[bucketIndex] = cached;
    }

    private static void unscheduleRegionCheck(TransportRenderState state, CachedTransport cached) {
        int bucketIndex = cached.regionCheckWheelIndex;
        if (bucketIndex < 0) {
            cached.scheduledRegionCheckTick = Long.MAX_VALUE;
            return;
        }

        CachedTransport previous = cached.regionCheckPrev;
        CachedTransport next = cached.regionCheckNext;
        if (previous == null) {
            if (state.regionCheckWheel[bucketIndex] == cached) {
                state.regionCheckWheel[bucketIndex] = next;
            }
        } else {
            previous.regionCheckNext = next;
        }
        if (next != null) next.regionCheckPrev = previous;

        cached.regionCheckWheelIndex = -1;
        cached.regionCheckPrev = null;
        cached.regionCheckNext = null;
        cached.scheduledRegionCheckTick = Long.MAX_VALUE;
    }

    /**
     * Predict smoothstep region crossings by inverting the curve only on due checks. Early rounding is
     * harmless because region bounds are padded.
     */
    private long predictNextRegionCheckTick(CachedTransport cached, double fromTime) {
        if (fromTime >= cached.endGameTime) return Long.MAX_VALUE;

        double crossing = Double.POSITIVE_INFINITY;

        if (fromTime < cached.liftEndGameTime) {
            crossing = nextAxisRegionBoundaryTime(
                    fromTime,
                    cached.startGameTime, cached.liftEndGameTime,
                    cached.sourceY, cached.fieldY,
                    cached.frameY
            );
            if (Double.isFinite(crossing)) return regionCheckTickForCrossing(crossing, fromTime);
        }

        if (fromTime < cached.fieldEndGameTime) {
            double fieldFrom = Math.max(fromTime, cached.liftEndGameTime);
            float currentX = fromTime >= cached.liftEndGameTime ? cached.frameX : cached.sourceX;
            float currentZ = fromTime >= cached.liftEndGameTime ? cached.frameZ : cached.sourceZ;
            double xCrossing = nextAxisRegionBoundaryTime(
                    fieldFrom,
                    cached.liftEndGameTime, cached.fieldEndGameTime,
                    cached.sourceX, 0.5F,
                    currentX
            );
            double zCrossing = nextAxisRegionBoundaryTime(
                    fieldFrom,
                    cached.liftEndGameTime, cached.fieldEndGameTime,
                    cached.sourceZ, 0.5F,
                    currentZ
            );
            crossing = Math.min(xCrossing, zCrossing);
            if (Double.isFinite(crossing)) return regionCheckTickForCrossing(crossing, fromTime);
        }

        if (fromTime < cached.endGameTime) {
            double descentFrom = Math.max(fromTime, cached.fieldEndGameTime);
            float currentY = fromTime >= cached.fieldEndGameTime ? cached.frameY : cached.fieldY;
            crossing = nextAxisRegionBoundaryTime(
                    descentFrom,
                    cached.fieldEndGameTime, cached.endGameTime,
                    cached.fieldY, 0.85F,
                    currentY
            );
            if (Double.isFinite(crossing)) return regionCheckTickForCrossing(crossing, fromTime);
        }

        return Long.MAX_VALUE;
    }

    private static long regionCheckTickForCrossing(double crossingTime, double fromTime) {
        if (crossingTime <= fromTime + REGION_PREDICTION_EPSILON) {
            return ((long) Math.floor(fromTime)) + 1L;
        }
        long tick = (long) Math.ceil(crossingTime - REGION_PREDICTION_EPSILON);
        return Math.max(tick, (long) Math.floor(fromTime));
    }

    /** Earliest crossing of a 16-block boundary during one monotonic smoothstep axis. */
    private static double nextAxisRegionBoundaryTime(
            double fromTime,
            double segmentStartTime,
            double segmentEndTime,
            float segmentStart,
            float segmentEnd,
            float currentValue
    ) {
        if (fromTime >= segmentEndTime) return Double.POSITIVE_INFINITY;
        double delta = (double) segmentEnd - segmentStart;
        if (Math.abs(delta) <= REGION_PREDICTION_EPSILON) return Double.POSITIVE_INFINITY;

        double effectiveFrom = Math.max(fromTime, segmentStartTime);
        double value = effectiveFrom <= segmentStartTime + REGION_PREDICTION_EPSILON
                ? segmentStart
                : currentValue;
        int cell = Mth.floor(value) >> SPATIAL_REGION_SHIFT;
        double boundary = delta > 0.0D
                ? (cell + 1) * (double) SPATIAL_REGION_SIZE
                : cell * (double) SPATIAL_REGION_SIZE;

        if (delta > 0.0D) {
            if (boundary > segmentEnd + REGION_PREDICTION_EPSILON) return Double.POSITIVE_INFINITY;
        } else {
            if (boundary < segmentEnd - REGION_PREDICTION_EPSILON) return Double.POSITIVE_INFINITY;
        }

        double fraction = (boundary - segmentStart) / delta;
        if (fraction < -REGION_PREDICTION_EPSILON || fraction > 1.0D + REGION_PREDICTION_EPSILON) {
            return Double.POSITIVE_INFINITY;
        }
        fraction = Math.max(0.0D, Math.min(1.0D, fraction));
        double u = inverseSmoothstep(fraction);
        return segmentStartTime + u * (segmentEndTime - segmentStartTime);
    }

    /** Inverts 3u^2-2u^3 on [0,1]; the rare 20-step search stays sub-millitick accurate. */
    private static double inverseSmoothstep(double value) {
        double low = 0.0D;
        double high = 1.0D;
        for (int i = 0; i < 20; i++) {
            double mid = (low + high) * 0.5D;
            double smooth = mid * mid * (3.0D - 2.0D * mid);
            if (smooth < value) low = mid;
            else high = mid;
        }
        return (low + high) * 0.5D;
    }

    /** Classify regions by nearest AABB point, conservatively retaining higher-quality LOD at boundaries. */
    private void classifySpatialRegions(
            TransportRenderState state,
            byte forcedTier,
            boolean profiling
    ) {
        double cameraDx = frameCameraWorldX - state.lodCameraX;
        double cameraDy = frameCameraWorldY - state.lodCameraY;
        double cameraDz = frameCameraWorldZ - state.lodCameraZ;
        if (!state.lodDirty && state.lodForcedTier == forcedTier
                && state.lodBatchDistanceSq == batchDistanceSq
                && state.lodMaxDistanceSq == transportMaxRenderDistanceSq
                && (!isAutomaticTierMode(forcedTier)
                || cameraDx * cameraDx + cameraDy * cameraDy + cameraDz * cameraDz <= state.lodSafeMovementSq)) {
            return;
        }

        state.individualRegions.clear();
        state.batchedRegions.clear();
        state.hiddenRegions.clear();
        double safeCameraMovement = Double.POSITIVE_INFINITY;
        int tested = 0;
        for (TransportRegion region : state.regions) {
            if (region.members.isEmpty()) continue;
            byte tier = forcedTier;
            if (isAutomaticTierMode(forcedTier)) {
                double nearestDistanceSq = distanceSqToAabb3D(
                        frameCameraWorldX, frameCameraWorldY, frameCameraWorldZ, region.worldLodBounds
                );
                tier = classifyDistanceTier((float) nearestDistanceSq);
                double distance = Math.sqrt(nearestDistanceSq);
                safeCameraMovement = Math.min(safeCameraMovement, Math.min(
                        Math.abs(distance - batchDistance),
                        Math.abs(distance - transportMaxRenderDistance)
                ));
            }

            region.tier = tier;
            if (tier == DISTANCE_TIER_INDIVIDUAL) {
                state.individualRegions.add(region);
            } else if (tier == DISTANCE_TIER_BATCHED) {
                state.batchedRegions.add(region);
            } else {
                state.hiddenRegions.add(region);
            }
            tested++;
        }

        state.lodCameraX = frameCameraWorldX;
        state.lodCameraY = frameCameraWorldY;
        state.lodCameraZ = frameCameraWorldZ;
        double safeMovement = Math.max(0.0D, safeCameraMovement - 0.01D);
        state.lodSafeMovementSq = safeMovement * safeMovement;
        state.lodBatchDistanceSq = batchDistanceSq;
        state.lodMaxDistanceSq = transportMaxRenderDistanceSq;
        state.lodForcedTier = forcedTier;
        state.lodDirty = false;
        if (profiling) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.TRANSPORT_REGION_LOD_PASSES);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_LOD_TESTS, tested);
        }
    }

    private static boolean isAutomaticTierMode(byte tier) {
        return tier == DISTANCE_TIER_UNCLASSIFIED;
    }

    private static double distanceSqToBounds3D(
            double x, double y, double z,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ
    ) {
        double dx = x < minX ? minX - x : (x > maxX ? x - maxX : 0.0D);
        double dy = y < minY ? minY - y : (y > maxY ? y - maxY : 0.0D);
        double dz = z < minZ ? minZ - z : (z > maxZ ? z - maxZ : 0.0D);
        return dx * dx + dy * dy + dz * dz;
    }

    private static double distanceSqToAabb3D(double x, double y, double z, AABB box) {
        double dx = x < box.minX ? box.minX - x : (x > box.maxX ? x - box.maxX : 0.0D);
        double dy = y < box.minY ? box.minY - y : (y > box.maxY ? y - box.maxY : 0.0D);
        double dz = z < box.minZ ? box.minZ - z : (z > box.maxZ ? z - box.maxZ : 0.0D);
        return dx * dx + dy * dy + dz * dz;
    }

    private static double maxDistanceSqToAabb3D(double x, double y, double z, AABB box) {
        double dx = Math.max(Math.abs(x - box.minX), Math.abs(x - box.maxX));
        double dy = Math.max(Math.abs(y - box.minY), Math.abs(y - box.maxY));
        double dz = Math.max(Math.abs(z - box.minZ), Math.abs(z - box.maxZ));
        return dx * dx + dy * dy + dz * dz;
    }

    private void cleanupTransportCacheBounded(
            TransportRenderState state,
            ExcavatorClientVisuals.VisualSet visuals,
            boolean profiling
    ) {
        long newestRevision = visuals.transportRemovalRevision();
        if (state.lastRemovalRevision == newestRevision) return;
        long cleanupProfile = ExcavatorProfiler.begin(
                profiling, ExcavatorProfiler.TransportSubsection.CACHE_CLEANUP
        );
        int operations = 0;
        int visited = 0;
        int removedRegions = 0;
        int removedTransports = 0;
        while (state.lastRemovalRevision < newestRevision && visited < 64
                && operations < MAX_CLEANUP_OPERATIONS_PER_FRAME) {
            long revision = state.lastRemovalRevision + 1L;
            long sequenceId = visuals.transportRemovalSequence(revision);
            if (sequenceId == Long.MIN_VALUE) break;
            state.lastRemovalRevision = revision;
            visited++;
            CachedTransport cached = state.cachedBySequence.remove(sequenceId);
            if (cached == null) continue;
            boolean regionRemoved = removeCachedTransport(state, cached);
            operations++;
            if (profiling) {
                if (regionRemoved) removedRegions++;
                removedTransports++;
            }
        }
        if (profiling) {
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_CACHE_REMOVALS, removedTransports);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_REGION_REMOVALS, removedRegions);
            if (state.lastRemovalRevision < newestRevision && operations >= MAX_CLEANUP_OPERATIONS_PER_FRAME) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.TRANSPORT_CLEANUP_BUDGET_HITS);
            }
        }
        ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.CACHE_CLEANUP, cleanupProfile);
    }

    private byte classifyDistanceTier(float distanceSq) {
        if (distanceSq >= transportMaxRenderDistanceSq) return DISTANCE_TIER_HIDDEN;
        if (distanceSq >= batchDistanceSq) return DISTANCE_TIER_BATCHED;
        return DISTANCE_TIER_INDIVIDUAL;
    }

    /**
     * Pack excavator-local signed 21-bit X/Y/Z region coordinates; block/item type does not affect
     * membership.
     */
    private static long packSpatialRegionKey(int x, int y, int z) {
        return ((long) x & 0x1FFFFFL)
                | (((long) z & 0x1FFFFFL) << 21)
                | (((long) y & 0x1FFFFFL) << 42);
    }

    private void addRegion(TransportRenderState state, TransportRegion region) {
        state.lodDirty = true;
        region.stateIndex = state.regions.size();
        state.regions.add(region);
        state.regionsByKey.put(region.key, region);
    }

    private void removeRegion(TransportRenderState state, TransportRegion region) {
        state.lodDirty = true;
        state.regionsByKey.remove(region.key);
        int index = region.stateIndex;
        if (index < 0 || index >= state.regions.size()) return;
        int lastIndex = state.regions.size() - 1;
        TransportRegion moved = state.regions.get(lastIndex);
        if (index != lastIndex) {
            state.regions.set(index, moved);
            moved.stateIndex = index;
        }
        state.regions.remove(lastIndex);
        region.stateIndex = -1;
    }

    private void addToRegion(TransportRenderState state, TransportRegion region, CachedTransport cached) {
        cached.region = region;
        cached.regionMemberIndex = region.members.size();
        region.members.add(cached);
        state.activeTransportCount++;
    }

    /** Move one live transport between regions without changing the total; report when the source empties. */
    private boolean moveToRegion(TransportRenderState state, CachedTransport cached, TransportRegion target) {
        TransportRegion sourceRegion = cached.region;
        if (sourceRegion == target) return false;

        boolean sourceRegionRemoved = false;
        if (sourceRegion != null) {
            int index = cached.regionMemberIndex;
            int lastIndex = sourceRegion.members.size() - 1;
            CachedTransport moved = sourceRegion.members.get(lastIndex);
            if (index != lastIndex) {
                sourceRegion.members.set(index, moved);
                moved.regionMemberIndex = index;
            }
            sourceRegion.members.remove(lastIndex);
            if (sourceRegion.members.isEmpty()) {
                removeRegion(state, sourceRegion);
                sourceRegionRemoved = true;
            }
        }

        cached.region = target;
        cached.regionMemberIndex = target.members.size();
        target.members.add(cached);
        return sourceRegionRemoved;
    }

    private boolean removeFromRegion(TransportRenderState state, CachedTransport cached) {
        TransportRegion region = cached.region;
        if (region == null) return false;
        int index = cached.regionMemberIndex;
        int lastIndex = region.members.size() - 1;
        CachedTransport moved = region.members.get(lastIndex);
        if (index != lastIndex) {
            region.members.set(index, moved);
            moved.regionMemberIndex = index;
        }
        region.members.remove(lastIndex);
        state.activeTransportCount--;
        cached.region = null;
        cached.regionMemberIndex = -1;
        if (!region.members.isEmpty()) return false;
        removeRegion(state, region);
        return true;
    }

    /** Returns true when removing this transport also removed its now-empty spatial region. */
    private boolean removeCachedTransport(TransportRenderState state, CachedTransport cached) {
        if (!cached.active) return false;
        unscheduleRegionCheck(state, cached);
        boolean removedRegion = removeFromRegion(state, cached);
        cached.active = false;
        return removedRegion;
    }

    private float nearestBatchedRegionDistanceSq(List<TransportRegion> regions) {
        double nearest = Double.POSITIVE_INFINITY;
        for (TransportRegion region : regions) {
            if (region.members.isEmpty()) continue;
            double distanceSq = distanceSqToAabb3D(
                    frameCameraWorldX, frameCameraWorldY, frameCameraWorldZ, region.worldLodBounds
            );
            if (distanceSq < nearest) nearest = distanceSq;
        }
        return nearest >= Float.MAX_VALUE ? Float.POSITIVE_INFINITY : (float) nearest;
    }

    private int calculateBatchTargetMarkers(float nearestDistanceSq) {
        if (!Float.isFinite(nearestDistanceSq)) return 0;
        float distance = (float) Math.sqrt(Math.max(0.0F, nearestDistanceSq));
        if (distance <= batchDistance) return maxBatchedMarkers;
        if (distance >= transportMaxRenderDistance) return minBatchedMarkers;

        float span = Math.max(0.001F, transportMaxRenderDistance - batchDistance);
        float t = Mth.clamp((distance - batchDistance) / span, 0.0F, 1.0F);
        float remaining = 1.0F - t;
        float factor = (float) Math.pow(remaining, batchFalloffExponent);
        int target = Math.round(minBatchedMarkers + (maxBatchedMarkers - minBatchedMarkers) * factor);

        // Four-marker steps avoid representative-list churn from sub-block camera motion
        // while remaining visually continuous at the scale of hundreds of transports.
        int quantized = ((target + 2) / 4) * 4;
        return Mth.clamp(quantized, minBatchedMarkers, maxBatchedMarkers);
    }

    /**
     * Keep stable representatives in BATCHED mode; trim/refill as distance caps change rather than
     * resampling.
     */
    private int queueBatchedRegionMarkers(
            List<TransportRegion> regions,
            List<TransportRegion> visibleRegions,
            List<CachedTransport> stableRepresentatives,
            ClientLevel level,
            BlockPos origin,
            double renderGameTime,
            int requestedMaxMarkers,
            float cameraX,
            float cameraY,
            float cameraZ,
            FrustumCullStats frustumCullStats,
            boolean profiling,
            boolean emitGeometry
    ) {
        visibleRegions.clear();
        if (regions.isEmpty() || requestedMaxMarkers <= 0) {
            clearStableRepresentatives(stableRepresentatives);
            return 0;
        }

        int visibleSourceCount = 0;
        int visibilityStamp = ++batchRepresentativeVisibilityStamp;
        if (visibilityStamp == Integer.MIN_VALUE) {
            batchRepresentativeVisibilityStamp = 1;
            visibilityStamp = 1;
            for (TransportRenderState batchState : transportStates.values()) {
                for (TransportRegion region : batchState.regions) region.batchVisibilityStamp = 0;
            }
        }

        for (int regionMemberIndex = 0, regionCount = regions.size(); regionMemberIndex < regionCount; regionMemberIndex++) {
            TransportRegion region = regions.get(regionMemberIndex);
            if (!isTransportRegionVisible(region, frustumCullStats)) continue;
            region.batchVisibilityStamp = visibilityStamp;
            visibleRegions.add(region);
            visibleSourceCount += region.members.size();
        }
        if (visibleSourceCount <= 0) {
            clearStableRepresentatives(stableRepresentatives);
            return 0;
        }

        int target = Math.min(Math.max(1, requestedMaxMarkers), visibleSourceCount);

        for (int i = stableRepresentatives.size() - 1; i >= 0; i--) {
            CachedTransport cached = stableRepresentatives.get(i);
            TransportRegion region = cached.region;
            if (!cached.active
                    || region == null
                    || region.tier != DISTANCE_TIER_BATCHED
                    || region.batchVisibilityStamp != visibilityStamp) {
                cached.batchRepresentative = false;
                stableRepresentatives.remove(i);
            }
        }

        while (stableRepresentatives.size() > target) {
            CachedTransport removed = stableRepresentatives.remove(stableRepresentatives.size() - 1);
            removed.batchRepresentative = false;
        }

        if (stableRepresentatives.size() < target) {
            int needed = target - stableRepresentatives.size();
            int regionCursor = 0;
            int flatBase = 0;
            TransportRegion current = visibleRegions.get(0);
            double sampleStep = (double) visibleSourceCount / (double) target;
            double samplePosition = sampleStep * 0.5D;

            for (int slot = 0; slot < target && needed > 0; slot++) {
                int wanted = Math.min(visibleSourceCount - 1, (int) samplePosition);
                samplePosition += sampleStep;

                while (current != null) {
                    int currentCount = current.members.size();
                    if (wanted < flatBase + currentCount) break;
                    flatBase += currentCount;
                    regionCursor++;
                    current = regionCursor < visibleRegions.size() ? visibleRegions.get(regionCursor) : null;
                }
                if (current == null) break;

                int logicalIndex = wanted - flatBase;
                CachedTransport candidate = current.members.get(logicalIndex);
                if (candidate == null || candidate.batchRepresentative) continue;
                candidate.batchRepresentative = true;
                stableRepresentatives.add(candidate);
                needed--;
            }

            if (needed > 0) {
                outer:
                for (TransportRegion region : visibleRegions) {
                    for (CachedTransport candidate : region.members) {
                        if (candidate.batchRepresentative) continue;
                        candidate.batchRepresentative = true;
                        stableRepresentatives.add(candidate);
                        if (--needed <= 0) break outer;
                    }
                }
            }
        }

        int queued = 0;
        for (int i = 0; i < stableRepresentatives.size(); i++) {
            CachedTransport cached = stableRepresentatives.get(i);
            calculateCachedTransportPosition(cached, renderGameTime);
            if (emitGeometry) {
                MarkerBatch.queueBatchedSmallMarker(
                        transportPosition.x - cameraX,
                        transportPosition.y - cameraY,
                        transportPosition.z - cameraZ,
                        resolveLitTransportMarkerColor(cached, level, origin, profiling)
                );
            }
            queued++;
        }
        return queued;
    }

    private static void clearStableRepresentatives(List<CachedTransport> representatives) {
        for (CachedTransport cached : representatives) cached.batchRepresentative = false;
        representatives.clear();
    }

    private boolean hasRenderableTexture(ExcavatorClientVisuals.TransportVisual transport) {
        return !transport.visualStack().isEmpty();
    }

    private boolean isTransportRegionVisible(TransportRegion region, FrustumCullStats stats) {
        if (stats != null) stats.regionsTested++;
        boolean visible = frameFrustum.isVisible(region.worldFrustumBounds);
        if (!visible && stats != null) {
            stats.regionsCulled++;
            stats.membersCulled += region.members.size();
        }
        return visible;
    }

    private static final class FrustumCullStats {
        private int regionsTested;
        private int regionsCulled;
        private int membersCulled;

        private void reset() {
            regionsTested = 0;
            regionsCulled = 0;
            membersCulled = 0;
        }
    }

    private static final class CachedTransport {
        private final long sequenceId;
        private final boolean blockItem;
        private final ItemStack visualStack;
        private ExcavatorClientVisuals.ItemBillboardTexture itemTexture;
        private int markerRgb = -1;
        // Cache marker lighting per current 16^3 region; recompute only on boundary crossing.
        private int litMarkerRgb = -1;
        private long litMarkerRegionKey = Long.MIN_VALUE;
        private float blockU0;
        private float blockU1;
        private float blockV0;
        private float blockV1;
        private boolean appearanceResolved;
        private final long startGameTime;
        private final long liftEndGameTime;
        private final long fieldEndGameTime;
        private final long endGameTime;

        // Compact per-transport trajectory cache shared by spatial membership,
        // individual rendering and continuous representative batching.
        private final float sourceX;
        private final float sourceY;
        private final float sourceZ;
        private final float fieldY;
        private final float liftCurve2;
        private final float liftCurve3;
        private final float fieldXCurve2;
        private final float fieldXCurve3;
        private final float fieldZCurve2;
        private final float fieldZCurve3;
        private final float descentCurve2;
        private final float descentCurve3;
        private byte animationPhase = TRANSPORT_PHASE_LIFT;
        // Clamp animation time against integrated-server stalls to prevent transports moving backward.
        private double lastAnimationRenderTime = Double.NEGATIVE_INFINITY;
        private long framePositionRenderTimeBits = Long.MIN_VALUE;
        private float frameX;
        private float frameY;
        private float frameZ;

        // CachedTransport acts as its own timing-wheel node; no scheduler allocation.
        private long scheduledRegionCheckTick = Long.MAX_VALUE;
        private int regionCheckWheelIndex = -1;
        private CachedTransport regionCheckPrev;
        private CachedTransport regionCheckNext;

        private TransportRegion region;
        private int regionMemberIndex = -1;
        private boolean active;
        private boolean batchRepresentative;

        private CachedTransport(ExcavatorClientVisuals.TransportVisual transport, long endGameTime) {
            this.sequenceId = transport.sequenceId();
            this.blockItem = transport.blockItem();
            this.visualStack = transport.visualStack();
            this.startGameTime = transport.startGameTime();
            this.liftEndGameTime = startGameTime + transport.liftEndTicks();
            this.fieldEndGameTime = startGameTime + transport.fieldEndTicks();
            this.endGameTime = endGameTime;

            this.sourceX = transport.sourceX();
            this.sourceY = transport.sourceY();
            this.sourceZ = transport.sourceZ();
            this.fieldY = transport.fieldY();

            float liftInv = transport.invLiftTicks();
            float liftInv2 = liftInv * liftInv;
            float liftBase2 = 3.0F * liftInv2;
            float liftBase3 = -2.0F * liftInv2 * liftInv;
            this.liftCurve2 = transport.liftDeltaY() * liftBase2;
            this.liftCurve3 = transport.liftDeltaY() * liftBase3;

            float fieldInv = transport.invFieldTicks();
            float fieldInv2 = fieldInv * fieldInv;
            float fieldBase2 = 3.0F * fieldInv2;
            float fieldBase3 = -2.0F * fieldInv2 * fieldInv;
            this.fieldXCurve2 = transport.fieldDeltaX() * fieldBase2;
            this.fieldXCurve3 = transport.fieldDeltaX() * fieldBase3;
            this.fieldZCurve2 = transport.fieldDeltaZ() * fieldBase2;
            this.fieldZCurve3 = transport.fieldDeltaZ() * fieldBase3;

            float descentInv = transport.invDescentTicks();
            float descentInv2 = descentInv * descentInv;
            float descentBase2 = 3.0F * descentInv2;
            float descentBase3 = -2.0F * descentInv2 * descentInv;
            this.descentCurve2 = transport.descentDeltaY() * descentBase2;
            this.descentCurve3 = transport.descentDeltaY() * descentBase3;
        }
    }

    private static final class TransportRegion {
        private final long key;
        private final List<CachedTransport> members = new ArrayList<>();
        private byte tier = DISTANCE_TIER_INDIVIDUAL;
        private int stateIndex = -1;
        private int batchVisibilityStamp;
        private final AABB worldLodBounds;
        private final AABB worldFrustumBounds;
        private int cachedPackedLight = Integer.MIN_VALUE;
        private int cachedMarkerLightPercent = -1;
        private final float lightSampleLocalX;
        private final float lightSampleLocalY;
        private final float lightSampleLocalZ;

        private TransportRegion(
                long key,
                int cellX,
                int cellY,
                int cellZ,
                BlockPos origin
        ) {
            this.key = key;
            double minLocalX = cellX * (double) SPATIAL_REGION_SIZE;
            double minLocalY = cellY * (double) SPATIAL_REGION_SIZE;
            double minLocalZ = cellZ * (double) SPATIAL_REGION_SIZE;
            double maxLocalX = minLocalX + SPATIAL_REGION_SIZE;
            double maxLocalY = minLocalY + SPATIAL_REGION_SIZE;
            double maxLocalZ = minLocalZ + SPATIAL_REGION_SIZE;

            AABB exactRegionBounds = new AABB(
                    origin.getX() + minLocalX,
                    origin.getY() + minLocalY,
                    origin.getZ() + minLocalZ,
                    origin.getX() + maxLocalX,
                    origin.getY() + maxLocalY,
                    origin.getZ() + maxLocalZ
            );
            // Expand region bounds to cover the maximum sub-tick motion between
            // membership updates and keep frustum culling conservative.
            worldLodBounds = exactRegionBounds.inflate(REGION_TICK_MOTION_PADDING);
            worldFrustumBounds = exactRegionBounds.inflate(TRANSPORT_REGION_FRUSTUM_PADDING);
            lightSampleLocalX = (float) (minLocalX + SPATIAL_REGION_SIZE * 0.5D);
            lightSampleLocalY = (float) (minLocalY + SPATIAL_REGION_SIZE * 0.5D);
            lightSampleLocalZ = (float) (minLocalZ + SPATIAL_REGION_SIZE * 0.5D);
        }
    }

    private static final class TransportRenderState {
        private final Long2ObjectOpenHashMap<TransportRegion> regionsByKey = new Long2ObjectOpenHashMap<>();
        private final List<TransportRegion> regions = new ArrayList<>();
        private final List<TransportRegion> individualRegions = new ArrayList<>();
        private final List<TransportRegion> batchedRegions = new ArrayList<>();
        private final List<TransportRegion> hiddenRegions = new ArrayList<>();

        private final List<TransportRegion> visibleRegionScratch = new ArrayList<>();
        private final List<CachedTransport> batchedRepresentatives = new ArrayList<>();

        private final Long2ObjectOpenHashMap<CachedTransport> cachedBySequence = new Long2ObjectOpenHashMap<>();
        private final ExcavatorClientVisuals.VisualSet sourceVisuals;
        private final long sourceResetRevision;
        private long lastRemovalRevision;
        private long lastSeenSequence = Long.MIN_VALUE;
        private int activeTransportCount;
        private long lastVisibleGameTime;
        private boolean lodDirty = true;
        private byte lodForcedTier = DISTANCE_TIER_UNCLASSIFIED;
        private float lodBatchDistanceSq;
        private float lodMaxDistanceSq;
        private double lodCameraX;
        private double lodCameraY;
        private double lodCameraZ;
        private double lodSafeMovementSq;
        // The fixed intrusive timing wheel stores heads only; transports carry the list links.
        private final CachedTransport[] regionCheckWheel = new CachedTransport[REGION_TIMING_WHEEL_SIZE];
        private long lastRegionMembershipTick = Long.MIN_VALUE;

        private TransportRenderState(ExcavatorClientVisuals.VisualSet visuals) {
            sourceVisuals = visuals;
            sourceResetRevision = visuals.transportResetRevision();
            lastRemovalRevision = visuals.transportRemovalRevision();
        }
    }

    /** Cache each transport marker RGB once; block/item average colors are also globally cached. */
    private int resolveTransportMarkerColor(CachedTransport cached, ClientLevel level) {
        int rgb = cached.markerRgb;
        if (rgb >= 0) return rgb;

        int seed = (int) (cached.sequenceId ^ (cached.sequenceId >>> 32));
        if (cached.blockItem && cached.visualStack.getItem() instanceof BlockItem blockItem) {
            rgb = ExcavatorClientVisuals.resolveBlockMarkerColor(blockItem);
        } else {
            rgb = ExcavatorClientVisuals.resolveItemMarkerColor(cached.visualStack, level, seed);
        }
        cached.markerRgb = rgb;
        return rgb;
    }

    /** Sample Minecraft lighting per 16^3 region; cache the resulting marker RGB until region crossing. */
    private int resolveLitTransportMarkerColor(
            CachedTransport cached,
            ClientLevel level,
            BlockPos origin,
            boolean profiling
    ) {
        TransportRegion region = cached.region;
        if (region == null) return resolveTransportMarkerColor(cached, level);

        if (cached.litMarkerRgb >= 0 && cached.litMarkerRegionKey == region.key) {
            return cached.litMarkerRgb;
        }

        int baseRgb = resolveTransportMarkerColor(cached, level);
        int lightPercent = resolveRegionMarkerLightPercent(region, level, origin, profiling);
        int litRgb = multiplyMarkerRgb(baseRgb, lightPercent);
        cached.litMarkerRgb = litRgb;
        cached.litMarkerRegionKey = region.key;
        return litRgb;
    }

    private int resolveRegionMarkerLightPercent(
            TransportRegion region,
            ClientLevel level,
            BlockPos origin,
            boolean profiling
    ) {
        int cached = region.cachedMarkerLightPercent;
        if (cached >= 0) return cached;

        int packedLight = resolveRegionPackedLight(region, level, origin, profiling);
        int lightLevel = Math.max(LightCoordsUtil.block(packedLight), LightCoordsUtil.sky(packedLight));

        // Keep dot markers dim (35–80% across light levels 0–15) to blend into the scene.
        int lightPercent = 35 + lightLevel * 3;
        region.cachedMarkerLightPercent = lightPercent;
        return lightPercent;
    }

    private static int multiplyMarkerRgb(int rgb, int percent) {
        if (percent >= 100) return rgb;
        int r = ((rgb >>> 16) & 0xFF) * percent / 100;
        int g = ((rgb >>> 8) & 0xFF) * percent / 100;
        int b = (rgb & 0xFF) * percent / 100;
        return (r << 16) | (g << 8) | b;
    }

    private boolean ensureTransportAppearance(CachedTransport cached, ClientLevel level) {
        if (cached.appearanceResolved) {
            return cached.blockItem ? cached.blockU1 > cached.blockU0 : cached.itemTexture != null;
        }
        cached.appearanceResolved = true;
        if (cached.visualStack.isEmpty()) return false;

        if (cached.blockItem) {
            if (!(cached.visualStack.getItem() instanceof BlockItem blockItem)) return false;
            ExcavatorClientVisuals.BlockCubeTexture texture =
                    ExcavatorClientVisuals.resolveBlockTexture(blockItem);
            if (texture == null) return false;
            cached.blockU0 = texture.u0();
            cached.blockU1 = texture.u1();
            cached.blockV0 = texture.v0();
            cached.blockV1 = texture.v1();
            cached.markerRgb = texture.markerRgb();
            return true;
        }

        int seed = (int) (cached.sequenceId ^ (cached.sequenceId >>> 32));
        cached.itemTexture = ExcavatorClientVisuals.resolveItemTexture(
                cached.visualStack, level, seed
        );
        return cached.itemTexture != null;
    }

    private int resolveRegionPackedLight(
            TransportRegion region,
            ClientLevel level,
            BlockPos origin,
            boolean profiling
    ) {
        if (region == null) {
            return LightCoordsUtil.pack(LaserExcavatorClientConfig.MIN_TRANSPORT_BLOCK_LIGHT.get(), 15);
        }

        int packed = region.cachedPackedLight;
        if (packed != Integer.MIN_VALUE) {
            if (profiling) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_REGION_LIGHT_CACHE_HITS);
            }
            return packed;
        }

        regionLightSamplePos.set(
                origin.getX() + Mth.floor(region.lightSampleLocalX),
                origin.getY() + Mth.floor(region.lightSampleLocalY),
                origin.getZ() + Mth.floor(region.lightSampleLocalZ)
        );
        packed = LightCoordsUtil.pack(
                Math.max(LaserExcavatorClientConfig.MIN_TRANSPORT_BLOCK_LIGHT.get(), level.getBrightness(LightLayer.BLOCK, regionLightSamplePos)),
                level.getBrightness(LightLayer.SKY, regionLightSamplePos)
        );
        region.cachedPackedLight = packed;

        if (profiling) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_REGION_LIGHT_CACHE_MISSES);
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_VISUAL_LIGHT_LOOKUPS);
        }
        return packed;
    }

    private byte renderIndividualTransport(
            CachedTransport cached,
            ClientLevel level,
            BlockPos origin,
            double renderGameTime,
            float cameraX,
            float cameraY,
            float cameraZ,
            PoseStack.Pose basePose,
            VertexConsumer consumer,
            boolean profiling,
            boolean emitGeometry
    ) {
        calculateCachedTransportPosition(cached, renderGameTime);

        float cameraDeltaX = cameraX - transportPosition.x;
        float cameraDeltaY = cameraY - transportPosition.y;
        float cameraDeltaZ = cameraZ - transportPosition.z;
        float distanceSq = cameraDeltaX * cameraDeltaX
                + cameraDeltaY * cameraDeltaY
                + cameraDeltaZ * cameraDeltaZ;

        if (cached.blockItem) {
            if (distanceSq >= largeMarkerDistanceSq) {
                if (emitGeometry) {
                    float relX = -cameraDeltaX;
                    float relY = -cameraDeltaY;
                    float relZ = -cameraDeltaZ;
                    if (distanceSq < smallMarkerDistanceSq) {
                        MarkerBatch.queueLargeMarker(
                                relX, relY, relZ, resolveLitTransportMarkerColor(cached, level, origin, profiling)
                        );
                    } else {
                        MarkerBatch.queueIndividualSmallMarker(
                                relX, relY, relZ, resolveLitTransportMarkerColor(cached, level, origin, profiling)
                        );
                    }
                }
                return VISUAL_BLOCK_MARKER;
            }

            if (distanceSq >= billboardDistanceSq) {
                int billboardBand = blockBillboardBand(distanceSq);
                boolean sampleBillboard = profiling && (billboardProfileSampleCursor++ & 15) == 0;
                long billboardProfile = ExcavatorProfiler.begin(
                        sampleBillboard, ExcavatorProfiler.TransportSubsection.BLOCK_BILLBOARD_RENDERING
                );
                if (emitGeometry && ensureTransportAppearance(cached, level)) {
                    renderTexturedBlockBillboard(
                            basePose,
                            consumer,
                            cached.blockU0, cached.blockU1, cached.blockV0, cached.blockV1,
                            transportPosition.x,
                            transportPosition.y,
                            transportPosition.z,
                            resolveRegionPackedLight(cached.region, level, origin, profiling),
                            billboardBand
                    );
                }
                ExcavatorProfiler.end(
                        ExcavatorProfiler.TransportSubsection.BLOCK_BILLBOARD_RENDERING, billboardProfile
                );
                return VISUAL_BLOCK_BILLBOARD;
            }

            boolean sampleCube = profiling && (cubeProfileSampleCursor++ & 15) == 0;
            long cubeProfile = ExcavatorProfiler.begin(
                    sampleCube, ExcavatorProfiler.TransportSubsection.BLOCK_CUBE_RENDERING
            );
            if (emitGeometry && ensureTransportAppearance(cached, level)) {
                renderTexturedCube(
                        basePose,
                        consumer,
                        cached.blockU0, cached.blockU1, cached.blockV0, cached.blockV1,
                        transportPosition.x,
                        transportPosition.y,
                        transportPosition.z,
                        cameraDeltaX,
                        cameraDeltaY,
                        cameraDeltaZ,
                        resolveRegionPackedLight(cached.region, level, origin, profiling)
                );
            }
            ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.BLOCK_CUBE_RENDERING, cubeProfile);
            return VISUAL_BLOCK_CUBE;
        }

        if (distanceSq >= smallMarkerDistanceSq) {
            if (emitGeometry) {
                MarkerBatch.queueIndividualSmallMarker(
                        -cameraDeltaX, -cameraDeltaY, -cameraDeltaZ,
                        resolveLitTransportMarkerColor(cached, level, origin, profiling)
                );
            }
            return VISUAL_ITEM_MARKER;
        }

        if (emitGeometry && ensureTransportAppearance(cached, level) && cached.itemTexture.blockAtlas()) {
            renderTexturedItemBillboard(basePose, consumer, cached.itemTexture,
                    transportPosition.x, transportPosition.y, transportPosition.z,
                    resolveRegionPackedLight(cached.region, level, origin, profiling));
        }
        return VISUAL_ITEM_BILLBOARD;
    }

    private void renderTexturedBlockBillboard(
            PoseStack.Pose basePose,
            VertexConsumer consumer,
            float u0,
            float u1,
            float v0,
            float v1,
            float centerX,
            float centerY,
            float centerZ,
            int packedLight,
            int band
    ) {
        ensureTransformedBlockNormals(basePose);
        float[] cornerX = blockBillboardBandCornerX[band];
        float[] cornerY = blockBillboardBandCornerY[band];
        float[] cornerZ = blockBillboardBandCornerZ[band];
        blockBillboardVertex(consumer, basePose, centerX, centerY, centerZ, cornerX, cornerY, cornerZ, 0, u0, v1, packedLight);
        blockBillboardVertex(consumer, basePose, centerX, centerY, centerZ, cornerX, cornerY, cornerZ, 1, u1, v1, packedLight);
        blockBillboardVertex(consumer, basePose, centerX, centerY, centerZ, cornerX, cornerY, cornerZ, 2, u1, v0, packedLight);
        blockBillboardVertex(consumer, basePose, centerX, centerY, centerZ, cornerX, cornerY, cornerZ, 3, u0, v0, packedLight);
    }

    private int blockBillboardBand(float distanceSq) {
        if (distanceSq <= blockBillboardShrinkStartSq) return 0;
        float t = (distanceSq - blockBillboardShrinkStartSq) * blockBillboardShrinkInvRangeSq;
        if (t >= 1.0F) return BLOCK_BILLBOARD_TAPER_LAST_BAND;
        return (int) (t * BLOCK_BILLBOARD_TAPER_LAST_BAND + 0.5F);
    }

    private void blockBillboardVertex(
            VertexConsumer consumer,
            PoseStack.Pose basePose,
            float centerX,
            float centerY,
            float centerZ,
            float[] cornerX,
            float[] cornerY,
            float[] cornerZ,
            int corner,
            float u,
            float v,
            int packedLight
    ) {
        consumer.addVertex(
                        basePose,
                        centerX + cornerX[corner],
                        centerY + cornerY[corner],
                        centerZ + cornerZ[corner]
                )
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(packedLight)
                .setNormal(blockBillboardNormalX, blockBillboardNormalY, blockBillboardNormalZ);
    }

    private static float[] createBlockBillboardTaperScales() {
        float[] values = new float[BLOCK_BILLBOARD_TAPER_BAND_COUNT];
        for (int band = 0; band < BLOCK_BILLBOARD_TAPER_BAND_COUNT; band++) {
            float t = band / (float) BLOCK_BILLBOARD_TAPER_LAST_BAND;
            values[band] = 1.0F - (1.0F - BLOCK_BILLBOARD_MIN_SCALE) * t;
        }
        return values;
    }

    /** Emit four vertices per rotating item sprite; share the per-frame camera basis and rotation. */
    private void renderTexturedItemBillboard(
            PoseStack.Pose basePose,
            VertexConsumer consumer,
            ExcavatorClientVisuals.ItemBillboardTexture texture,
            float centerX,
            float centerY,
            float centerZ,
            int packedLight
    ) {
        billboardVertex(consumer, basePose, centerX, centerY, centerZ, 0, texture.u0(), texture.v1(), packedLight);
        billboardVertex(consumer, basePose, centerX, centerY, centerZ, 1, texture.u1(), texture.v1(), packedLight);
        billboardVertex(consumer, basePose, centerX, centerY, centerZ, 2, texture.u1(), texture.v0(), packedLight);
        billboardVertex(consumer, basePose, centerX, centerY, centerZ, 3, texture.u0(), texture.v0(), packedLight);
    }

    private void billboardVertex(
            VertexConsumer consumer,
            PoseStack.Pose basePose,
            float centerX,
            float centerY,
            float centerZ,
            int corner,
            float u,
            float v,
            int packedLight
    ) {
        consumer.addVertex(
                        basePose,
                        centerX + itemBillboardGeometry.cornerX[corner],
                        centerY + itemBillboardGeometry.cornerY[corner],
                        centerZ + itemBillboardGeometry.cornerZ[corner]
                )
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(packedLight)
                .setNormal(
                        basePose,
                        itemBillboardGeometry.normalX,
                        itemBillboardGeometry.normalY,
                        itemBillboardGeometry.normalZ
                );
    }

    private void renderTexturedCube(
            PoseStack.Pose basePose,
            VertexConsumer consumer,
            float u0,
            float u1,
            float v0,
            float v1,
            float centerX,
            float centerY,
            float centerZ,
            float cameraDeltaX,
            float cameraDeltaY,
            float cameraDeltaZ,
            int packedLight
    ) {
        ensureTransformedBlockNormals(basePose);
        float h = rotatingCubeGeometry.halfSize;

        // Choose the visible South/North face using its rotated normal, without inverse rotation or allocation.
        float southDot = cameraDeltaX * rotatingCubeGeometry.southNormalX
                + cameraDeltaZ * rotatingCubeGeometry.southNormalZ;
        if (southDot >= 0.0) {
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 3, -h, u0, v1, cubeSouthNormalX, cubeSouthNormalY, cubeSouthNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 2, -h, u1, v1, cubeSouthNormalX, cubeSouthNormalY, cubeSouthNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 2,  h, u1, v0, cubeSouthNormalX, cubeSouthNormalY, cubeSouthNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 3,  h, u0, v0, cubeSouthNormalX, cubeSouthNormalY, cubeSouthNormalZ, packedLight);
        } else {
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 1, -h, u0, v1, cubeNorthNormalX, cubeNorthNormalY, cubeNorthNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 0, -h, u1, v1, cubeNorthNormalX, cubeNorthNormalY, cubeNorthNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 0,  h, u1, v0, cubeNorthNormalX, cubeNorthNormalY, cubeNorthNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 1,  h, u0, v0, cubeNorthNormalX, cubeNorthNormalY, cubeNorthNormalZ, packedLight);
        }

        // Pick one face from the rotated East/West pair.
        float eastDot = cameraDeltaX * rotatingCubeGeometry.eastNormalX
                + cameraDeltaZ * rotatingCubeGeometry.eastNormalZ;
        if (eastDot >= 0.0) {
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 2, -h, u0, v1, cubeEastNormalX, cubeEastNormalY, cubeEastNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 1, -h, u1, v1, cubeEastNormalX, cubeEastNormalY, cubeEastNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 1,  h, u1, v0, cubeEastNormalX, cubeEastNormalY, cubeEastNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 2,  h, u0, v0, cubeEastNormalX, cubeEastNormalY, cubeEastNormalZ, packedLight);
        } else {
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 0, -h, u0, v1, cubeWestNormalX, cubeWestNormalY, cubeWestNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 3, -h, u1, v1, cubeWestNormalX, cubeWestNormalY, cubeWestNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 3,  h, u1, v0, cubeWestNormalX, cubeWestNormalY, cubeWestNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 0,  h, u0, v0, cubeWestNormalX, cubeWestNormalY, cubeWestNormalZ, packedLight);
        }

        // Y rotation does not affect the top/bottom normals, so this pair only
        // needs a single comparison against the cube's current world Y.
        if (cameraDeltaY >= 0.0) {
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 3, h, u0, v1, cubeUpNormalX, cubeUpNormalY, cubeUpNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 2, h, u1, v1, cubeUpNormalX, cubeUpNormalY, cubeUpNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 1, h, u1, v0, cubeUpNormalX, cubeUpNormalY, cubeUpNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 0, h, u0, v0, cubeUpNormalX, cubeUpNormalY, cubeUpNormalZ, packedLight);
        } else {
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 0, -h, u0, v1, cubeDownNormalX, cubeDownNormalY, cubeDownNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 1, -h, u1, v1, cubeDownNormalX, cubeDownNormalY, cubeDownNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 2, -h, u1, v0, cubeDownNormalX, cubeDownNormalY, cubeDownNormalZ, packedLight);
            cubeVertex(consumer, basePose, centerX, centerY, centerZ, 3, -h, u0, v0, cubeDownNormalX, cubeDownNormalY, cubeDownNormalZ, packedLight);
        }
    }

    private void cubeVertex(
            VertexConsumer consumer,
            PoseStack.Pose basePose,
            float centerX,
            float centerY,
            float centerZ,
            int horizontalCorner,
            float yOffset,
            float u,
            float v,
            float normalX,
            float normalY,
            float normalZ,
            int packedLight
    ) {
        consumer.addVertex(
                        basePose,
                        centerX + rotatingCubeGeometry.cornerX[horizontalCorner],
                        centerY + yOffset,
                        centerZ + rotatingCubeGeometry.cornerZ[horizontalCorner]
                )
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(packedLight)
                .setNormal(normalX, normalY, normalZ);
    }

    private void ensureTransformedBlockNormals(PoseStack.Pose basePose) {
        if (blockNormalsPrepared) return;
        blockNormalsPrepared = true;
        transformBlockNormal(basePose, blockBillboardGeometry.normalX, blockBillboardGeometry.normalY, blockBillboardGeometry.normalZ, 0);
        transformBlockNormal(basePose, rotatingCubeGeometry.southNormalX, 0.0F, rotatingCubeGeometry.southNormalZ, 1);
        transformBlockNormal(basePose, rotatingCubeGeometry.northNormalX, 0.0F, rotatingCubeGeometry.northNormalZ, 2);
        transformBlockNormal(basePose, rotatingCubeGeometry.eastNormalX, 0.0F, rotatingCubeGeometry.eastNormalZ, 3);
        transformBlockNormal(basePose, rotatingCubeGeometry.westNormalX, 0.0F, rotatingCubeGeometry.westNormalZ, 4);
        transformBlockNormal(basePose, 0.0F, 1.0F, 0.0F, 5);
        transformBlockNormal(basePose, 0.0F, -1.0F, 0.0F, 6);
    }

    private void transformBlockNormal(PoseStack.Pose basePose, float x, float y, float z, int normalIndex) {
        basePose.transformNormal(x, y, z, normalScratch);
        float nx = normalScratch.x;
        float ny = normalScratch.y;
        float nz = normalScratch.z;
        switch (normalIndex) {
            case 0 -> { blockBillboardNormalX = nx; blockBillboardNormalY = ny; blockBillboardNormalZ = nz; }
            case 1 -> { cubeSouthNormalX = nx; cubeSouthNormalY = ny; cubeSouthNormalZ = nz; }
            case 2 -> { cubeNorthNormalX = nx; cubeNorthNormalY = ny; cubeNorthNormalZ = nz; }
            case 3 -> { cubeEastNormalX = nx; cubeEastNormalY = ny; cubeEastNormalZ = nz; }
            case 4 -> { cubeWestNormalX = nx; cubeWestNormalY = ny; cubeWestNormalZ = nz; }
            case 5 -> { cubeUpNormalX = nx; cubeUpNormalY = ny; cubeUpNormalZ = nz; }
            default -> { cubeDownNormalX = nx; cubeDownNormalY = ny; cubeDownNormalZ = nz; }
        }
    }

    private void prepareSharedFrameState(long gameTime, double renderGameTime) {
        if (lastVisualConfigGameTime != gameTime) {
            refreshVisualConfig();
            lastVisualConfigGameTime = gameTime;
        }

        long renderTimeBits = Double.doubleToLongBits(renderGameTime);
        if (lastPreparedRenderTimeBits == renderTimeBits) return;
        lastPreparedRenderTimeBits = renderTimeBits;

        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        var cameraPosition = camera.position();
        frameCameraWorldX = cameraPosition.x;
        frameCameraWorldY = cameraPosition.y;
        frameCameraWorldZ = cameraPosition.z;

        var cameraLeft = camera.leftVector();
        var cameraUp = camera.upVector();
        var cameraLook = camera.forwardVector();
        float blockAngle = (float) (renderGameTime * BLOCK_ROTATION_RADIANS_PER_TICK);
        float blockCos = Mth.cos(blockAngle);
        float blockSin = Mth.sin(blockAngle);
        rotatingCubeGeometry.update(blockCos, blockSin);
        blockBillboardGeometry.update(cameraLeft, cameraUp, cameraLook, blockCos, blockSin);
        updateBlockBillboardTaperBands();

        float itemAngle = (float) (renderGameTime * ITEM_ROTATION_RADIANS_PER_TICK);
        itemBillboardGeometry.update(
                cameraLeft, cameraUp, cameraLook, Mth.cos(itemAngle), Mth.sin(itemAngle)
        );
    }

    private void updateBlockBillboardTaperBands() {
        for (int band = 0; band < BLOCK_BILLBOARD_TAPER_BAND_COUNT; band++) {
            float scale = BLOCK_BILLBOARD_TAPER_SCALES[band];
            float[] targetX = blockBillboardBandCornerX[band];
            float[] targetY = blockBillboardBandCornerY[band];
            float[] targetZ = blockBillboardBandCornerZ[band];
            for (int corner = 0; corner < 4; corner++) {
                targetX[corner] = blockBillboardGeometry.cornerX[corner] * scale;
                targetY[corner] = blockBillboardGeometry.cornerY[corner] * scale;
                targetZ[corner] = blockBillboardGeometry.cornerZ[corner] * scale;
            }
        }
    }

    private void refreshVisualConfig() {
        float blockHalfSize = LaserExcavatorClientConfig.BLOCK_VISUAL_HALF_SIZE.get().floatValue();
        float itemHalfSize = LaserExcavatorClientConfig.ITEM_VISUAL_HALF_SIZE.get().floatValue();

        if (blockHalfSize != cachedBlockHalfSize) {
            cachedBlockHalfSize = blockHalfSize;
            rotatingCubeGeometry = new ExcavatorTransportGeometry.RotatingCube(blockHalfSize);
            blockBillboardGeometry = new ExcavatorTransportGeometry.RotatingBillboard(blockHalfSize);
        }
        if (itemHalfSize != cachedItemHalfSize) {
            cachedItemHalfSize = itemHalfSize;
            itemBillboardGeometry = new ExcavatorTransportGeometry.RotatingBillboard(itemHalfSize);
        }
        float billboardDistance = LaserExcavatorClientConfig.BILLBOARD_DISTANCE.get().floatValue();

        // Marker thresholds select the individual representation; region LOD controls
        // the switch to batching and hidden transport visuals.
        float largeMarkerDistance = Math.max(
                billboardDistance,
                LaserExcavatorClientConfig.TRANSPORT_LARGE_MARKER_DISTANCE.get().floatValue()
        );
        float smallMarkerDistance = Math.max(
                largeMarkerDistance,
                LaserExcavatorClientConfig.TRANSPORT_SMALL_MARKER_DISTANCE.get().floatValue()
        );
        float configuredBatchDistance = Math.max(
                smallMarkerDistance,
                LaserExcavatorClientConfig.TRANSPORT_BATCH_DISTANCE.get().floatValue()
        );
        float configuredTransportMaxRenderDistance = Math.max(
                configuredBatchDistance,
                LaserExcavatorClientConfig.TRANSPORT_MAX_RENDER_DISTANCE.get().floatValue()
        );

        billboardDistanceSq = billboardDistance * billboardDistance;

        // Start shrinking halfway through billboard range; use squared distance instead of sqrt.
        float blockBillboardShrinkStart = billboardDistance + (largeMarkerDistance - billboardDistance) * 0.50F;
        blockBillboardShrinkStartSq = blockBillboardShrinkStart * blockBillboardShrinkStart;
        float blockBillboardShrinkRangeSq = Math.max(0.0001F, largeMarkerDistance * largeMarkerDistance - blockBillboardShrinkStartSq);
        blockBillboardShrinkInvRangeSq = 1.0F / blockBillboardShrinkRangeSq;

        largeMarkerDistanceSq = largeMarkerDistance * largeMarkerDistance;
        smallMarkerDistanceSq = smallMarkerDistance * smallMarkerDistance;
        batchDistance = configuredBatchDistance;
        batchDistanceSq = batchDistance * batchDistance;
        maxBatchedMarkers = Math.max(1, LaserExcavatorClientConfig.TRANSPORT_BATCH_MAX_MARKERS.get());
        minBatchedMarkers = Mth.clamp(
                LaserExcavatorClientConfig.TRANSPORT_BATCH_MIN_MARKERS.get(), 1, maxBatchedMarkers
        );
        batchFalloffExponent = Math.max(
                0.01F,
                LaserExcavatorClientConfig.TRANSPORT_BATCH_FALLOFF_EXPONENT.get().floatValue()
        );
        transportMaxRenderDistance = configuredTransportMaxRenderDistance;
        transportMaxRenderDistanceSq = transportMaxRenderDistance * transportMaxRenderDistance;
    }

    /** Cached trajectory evaluator shared by spatial membership and render paths. */
    private void calculateCachedTransportPosition(CachedTransport cached, double renderGameTime) {
        long renderTimeBits = Double.doubleToLongBits(renderGameTime);
        if (cached.framePositionRenderTimeBits == renderTimeBits) {
            transportPosition.x = cached.frameX;
            transportPosition.y = cached.frameY;
            transportPosition.z = cached.frameZ;
            return;
        }

        double animationRenderTime = clampCachedAnimationRenderTime(cached, renderGameTime);

        float x;
        float y;
        float z;
        if (animationRenderTime <= cached.startGameTime) {
            x = cached.sourceX;
            y = cached.sourceY;
            z = cached.sourceZ;
        } else {
            byte phase = animationPhaseForRenderTime(cached, animationRenderTime);
            if (phase == TRANSPORT_PHASE_LIFT) {
                float e = (float) (animationRenderTime - cached.startGameTime);
                float e2 = e * e;
                x = cached.sourceX;
                y = cached.sourceY + e2 * (cached.liftCurve2 + e * cached.liftCurve3);
                z = cached.sourceZ;
            } else if (phase == TRANSPORT_PHASE_FIELD) {
                float e = (float) (animationRenderTime - cached.liftEndGameTime);
                float e2 = e * e;
                x = cached.sourceX + e2 * (cached.fieldXCurve2 + e * cached.fieldXCurve3);
                y = cached.fieldY;
                z = cached.sourceZ + e2 * (cached.fieldZCurve2 + e * cached.fieldZCurve3);
            } else if (animationRenderTime >= cached.endGameTime) {
                x = 0.5F;
                y = 0.85F;
                z = 0.5F;
            } else {
                float e = (float) (animationRenderTime - cached.fieldEndGameTime);
                float e2 = e * e;
                x = 0.5F;
                y = cached.fieldY + e2 * (cached.descentCurve2 + e * cached.descentCurve3);
                z = 0.5F;
            }
        }

        cached.framePositionRenderTimeBits = renderTimeBits;
        cached.frameX = x;
        cached.frameY = y;
        cached.frameZ = z;
        transportPosition.x = x;
        transportPosition.y = y;
        transportPosition.z = z;
    }

    private double clampCachedAnimationRenderTime(CachedTransport cached, double rawRenderGameTime) {
        double animationTime = rawRenderGameTime;
        if (animationTime < cached.lastAnimationRenderTime) {
            animationTime = cached.lastAnimationRenderTime;
            if (ExcavatorProfiler.isEnabled()) {
                ExcavatorProfiler.increment(
                        ExcavatorProfiler.Counter.TRANSPORT_ANIMATION_BACKWARD_TIME_CLAMPS
                );
            }
        }
        cached.lastAnimationRenderTime = animationTime;
        return animationTime;
    }

    private static byte animationPhaseForRenderTime(CachedTransport cached, double renderGameTime) {
        byte phase = cached.animationPhase;
        if (phase == TRANSPORT_PHASE_LIFT && renderGameTime >= cached.liftEndGameTime) {
            phase = renderGameTime < cached.fieldEndGameTime
                    ? TRANSPORT_PHASE_FIELD
                    : TRANSPORT_PHASE_DESCENT;
            cached.animationPhase = phase;
        } else if (phase == TRANSPORT_PHASE_FIELD && renderGameTime >= cached.fieldEndGameTime) {
            phase = TRANSPORT_PHASE_DESCENT;
            cached.animationPhase = phase;
        }
        return phase;
    }

    private static final class MarkerBatch {
        private static final RenderPipeline MARKER_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/transport_markers"))
                .withVertexFormat(DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS)
                .withColorTargetState(ColorTargetState.DEFAULT)
                .withCull(false)
                .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
                .build();

        private static final RenderType MARKER_RENDER_TYPE = RenderType.create("laser_excavator_transport_marker", RenderSetup.builder(MARKER_PIPELINE).createRenderSetup());

        private static final int ALPHA = 255;

        // Normalizes the small-marker area relative to the configured large-marker size.
        private static final float QUAD_AREA_COMPENSATION = 0.70710677F;
        private static final float INDIVIDUAL_SMALL_HALF_SIZE_FACTOR = 0.5625F * 1.45F * QUAD_AREA_COMPENSATION;
        private static final float BATCHED_SMALL_HALF_SIZE_FACTOR = 0.5625F * 1.60F * QUAD_AREA_COMPENSATION;

        private static float[] largeMarkerPositions = new float[256 * 3];
        private static int[] largeMarkerColors = new int[256];
        private static int largeMarkerCount;

        private static float[] individualSmallMarkerPositions = new float[512 * 3];
        private static int[] individualSmallMarkerColors = new int[512];
        private static int individualSmallMarkerCount;

        private static float[] batchedSmallMarkerPositions = new float[512 * 3];
        private static int[] batchedSmallMarkerColors = new int[512];
        private static int batchedSmallMarkerCount;

        static void queueLargeMarker(
                float cameraRelativeX, float cameraRelativeY, float cameraRelativeZ, int rgb
        ) {
            int index = largeMarkerCount;
            ensureLargeMarkerCapacity(index + 1);
            int base = index * 3;
            largeMarkerPositions[base] = cameraRelativeX;
            largeMarkerPositions[base + 1] = cameraRelativeY;
            largeMarkerPositions[base + 2] = cameraRelativeZ;
            largeMarkerColors[index] = rgb;
            largeMarkerCount = index + 1;
        }

        static void queueIndividualSmallMarker(
                float cameraRelativeX, float cameraRelativeY, float cameraRelativeZ, int rgb
        ) {
            int index = individualSmallMarkerCount;
            ensureIndividualSmallMarkerCapacity(index + 1);
            int base = index * 3;
            individualSmallMarkerPositions[base] = cameraRelativeX;
            individualSmallMarkerPositions[base + 1] = cameraRelativeY;
            individualSmallMarkerPositions[base + 2] = cameraRelativeZ;
            individualSmallMarkerColors[index] = rgb;
            individualSmallMarkerCount = index + 1;
        }

        static void queueBatchedSmallMarker(
                float cameraRelativeX, float cameraRelativeY, float cameraRelativeZ, int rgb
        ) {
            int index = batchedSmallMarkerCount;
            ensureBatchedSmallMarkerCapacity(index + 1);
            int base = index * 3;
            batchedSmallMarkerPositions[base] = cameraRelativeX;
            batchedSmallMarkerPositions[base + 1] = cameraRelativeY;
            batchedSmallMarkerPositions[base + 2] = cameraRelativeZ;
            batchedSmallMarkerColors[index] = rgb;
            batchedSmallMarkerCount = index + 1;
        }

        public static void flush(RenderLevelStageEvent.AfterOpaqueFeatures event) {
            // A disabled renderer discards any markers queued earlier in the frame.
            if (LaserExcavatorClientConfig.isAllRenderingDisabled()) {
                clear();
                return;
            }

            int largeCount = largeMarkerCount;
            int individualSmallCount = individualSmallMarkerCount;
            int batchedSmallCount = batchedSmallMarkerCount;
            int smallCount = individualSmallCount + batchedSmallCount;
            if (largeCount == 0 && smallCount == 0) return;

            boolean profiling = ExcavatorProfiler.isEnabled();
            long totalProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.Section.TRANSPORT_MARKER_FRAME_RENDER);
            try {
                PoseStack poseStack = event.getPoseStack();
                var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
                var left = camera.leftVector();
                var up = camera.upVector();

                float largeHalfSize = LaserExcavatorClientConfig.TRANSPORT_MARKER_HALF_SIZE.get().floatValue();
                float individualHalfSize = largeHalfSize * INDIVIDUAL_SMALL_HALF_SIZE_FACTOR;
                float batchedHalfSize = largeHalfSize * BATCHED_SMALL_HALF_SIZE_FACTOR;

                float largeLx = left.x() * largeHalfSize;
                float largeLy = left.y() * largeHalfSize;
                float largeLz = left.z() * largeHalfSize;
                float largeUx = up.x() * largeHalfSize;
                float largeUy = up.y() * largeHalfSize;
                float largeUz = up.z() * largeHalfSize;

                float individualLx = left.x() * individualHalfSize;
                float individualLy = left.y() * individualHalfSize;
                float individualLz = left.z() * individualHalfSize;
                float individualUx = up.x() * individualHalfSize;
                float individualUy = up.y() * individualHalfSize;
                float individualUz = up.z() * individualHalfSize;

                float batchedLx = left.x() * batchedHalfSize;
                float batchedLy = left.y() * batchedHalfSize;
                float batchedLz = left.z() * batchedHalfSize;
                float batchedUx = up.x() * batchedHalfSize;
                float batchedUy = up.y() * batchedHalfSize;
                float batchedUz = up.z() * batchedHalfSize;

                MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
                PoseStack.Pose pose = poseStack.last();
                VertexConsumer consumer = buffers.getBuffer(MARKER_RENDER_TYPE);

                if (largeCount > 0) {
                    long largeProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.Section.LARGE_TRANSPORT_MARKER_RENDER);
                    try {
                        for (int i = 0, p = 0; i < largeCount; i++, p += 3) {
                            emitQuad(consumer, pose, largeMarkerPositions[p], largeMarkerPositions[p + 1], largeMarkerPositions[p + 2],
                                    largeLx, largeLy, largeLz, largeUx, largeUy, largeUz, largeMarkerColors[i]);
                        }
                    } finally {
                        ExcavatorProfiler.end(ExcavatorProfiler.Section.LARGE_TRANSPORT_MARKER_RENDER, largeProfile);
                    }
                }

                if (smallCount > 0) {
                    long smallProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.Section.SMALL_TRANSPORT_MARKER_RENDER);
                    try {
                        for (int i = 0, p = 0; i < individualSmallCount; i++, p += 3) {
                            emitQuad(consumer, pose, individualSmallMarkerPositions[p], individualSmallMarkerPositions[p + 1], individualSmallMarkerPositions[p + 2],
                                    individualLx, individualLy, individualLz, individualUx, individualUy, individualUz, individualSmallMarkerColors[i]);
                        }
                        for (int i = 0, p = 0; i < batchedSmallCount; i++, p += 3) {
                            emitQuad(consumer, pose, batchedSmallMarkerPositions[p], batchedSmallMarkerPositions[p + 1], batchedSmallMarkerPositions[p + 2],
                                    batchedLx, batchedLy, batchedLz, batchedUx, batchedUy, batchedUz, batchedSmallMarkerColors[i]);
                        }
                    } finally {
                        ExcavatorProfiler.end(ExcavatorProfiler.Section.SMALL_TRANSPORT_MARKER_RENDER, smallProfile);
                    }
                }

                buffers.endBatch(MARKER_RENDER_TYPE);

                if (profiling) {
                    int total = largeCount + smallCount;
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.TRANSPORT_MARKER_PRIMITIVES_EMITTED, total);
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.TRANSPORT_MARKER_BATCH_FLUSHES);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.LARGE_TRANSPORT_MARKERS_EMITTED, largeCount);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.SMALL_TRANSPORT_MARKERS_EMITTED, smallCount);
                }
            } finally {
                clear();
                ExcavatorProfiler.end(ExcavatorProfiler.Section.TRANSPORT_MARKER_FRAME_RENDER, totalProfile);
            }
        }

        public static void clear() {
            largeMarkerCount = 0;
            individualSmallMarkerCount = 0;
            batchedSmallMarkerCount = 0;
        }

        private static void emitQuad(
                VertexConsumer consumer,
                PoseStack.Pose pose,
                float px,
                float py,
                float pz,
                float lx,
                float ly,
                float lz,
                float ux,
                float uy,
                float uz,
                int rgb
        ) {
            int red = (rgb >>> 16) & 0xFF;
            int green = (rgb >>> 8) & 0xFF;
            int blue = rgb & 0xFF;
            primitiveVertex(consumer, pose, px - lx - ux, py - ly - uy, pz - lz - uz, red, green, blue);
            primitiveVertex(consumer, pose, px + lx - ux, py + ly - uy, pz + lz - uz, red, green, blue);
            primitiveVertex(consumer, pose, px + lx + ux, py + ly + uy, pz + lz + uz, red, green, blue);
            primitiveVertex(consumer, pose, px - lx + ux, py - ly + uy, pz - lz + uz, red, green, blue);
        }

        private static void primitiveVertex(
                VertexConsumer consumer,
                PoseStack.Pose pose,
                float vx,
                float vy,
                float vz,
                int red,
                int green,
                int blue
        ) {
            consumer.addVertex(pose, vx, vy, vz).setColor(red, green, blue, ALPHA);
        }

        private static void ensureLargeMarkerCapacity(int requiredMarkers) {
            int required = requiredMarkers * 3;
            if (required <= largeMarkerPositions.length) return;
            int next = Math.max(required, largeMarkerPositions.length << 1);
            largeMarkerPositions = Arrays.copyOf(largeMarkerPositions, next);
            largeMarkerColors = Arrays.copyOf(largeMarkerColors, next / 3);
        }

        private static void ensureIndividualSmallMarkerCapacity(int requiredMarkers) {
            int required = requiredMarkers * 3;
            if (required <= individualSmallMarkerPositions.length) return;
            int next = Math.max(required, individualSmallMarkerPositions.length << 1);
            individualSmallMarkerPositions = Arrays.copyOf(individualSmallMarkerPositions, next);
            individualSmallMarkerColors = Arrays.copyOf(individualSmallMarkerColors, next / 3);
        }

        private static void ensureBatchedSmallMarkerCapacity(int requiredMarkers) {
            int required = requiredMarkers * 3;
            if (required <= batchedSmallMarkerPositions.length) return;
            int next = Math.max(required, batchedSmallMarkerPositions.length << 1);
            batchedSmallMarkerPositions = Arrays.copyOf(batchedSmallMarkerPositions, next);
            batchedSmallMarkerColors = Arrays.copyOf(batchedSmallMarkerColors, next / 3);
        }
    }
}
