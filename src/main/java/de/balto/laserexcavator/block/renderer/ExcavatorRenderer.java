package de.balto.laserexcavator.block.renderer;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorArea;
import de.balto.laserexcavator.block.excavator.ExcavatorScanState;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals;
import de.balto.laserexcavator.client.renderer.ExcavatorForceFieldStore;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.RenderBackend;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.culling.Frustum;
import org.jetbrains.annotations.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;

public class ExcavatorRenderer implements BlockEntityRenderer<ExcavatorBlockEntity, ExcavatorRenderer.ExcavatorRenderState> {
    public static final class ExcavatorRenderState extends BlockEntityRenderState {
        private ExcavatorBlockEntity blockEntity;
        private float partialTick;
    }
    private static WeakReference<ExcavatorRenderer> activeRenderer = new WeakReference<>(null);

    /** Shared opaque, depth-writing line geometry lets shader packs reject obscured field and laser fragments. */
    private static final RenderPipeline OPAQUE_DEPTH_LINES_PIPELINE = RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/opaque_depth_lines"))
            .withVertexFormat(DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH, VertexFormat.Mode.LINES)
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();

    private static final RenderType OPAQUE_DEPTH_LINES = RenderType.create("laser_excavator_opaque_depth_lines", RenderSetup.builder(OPAQUE_DEPTH_LINES_PIPELINE).createRenderSetup());

    // Stagger eviction of hidden transport caches (~32 ticks) to release ItemStacks without per-frame map
    // removals.
    private static final long OFFSCREEN_TRANSPORT_CACHE_CLEANUP_MASK = 31L;

    private final ExcavatorTransportRenderer transportRenderer = new ExcavatorTransportRenderer();
    private final ExcavatorLaserRenderer laserRenderer = new ExcavatorLaserRenderer();

    private final ExcavatorForceFieldRenderer forceFieldRenderer = new ExcavatorForceFieldRenderer();

    public ExcavatorRenderer(BlockEntityRendererProvider.Context context) {
        activeRenderer = new WeakReference<>(this);
    }

    public static void clearCachedTransportStates() {
        ExcavatorRenderer renderer = activeRenderer.get();
        if (renderer != null) renderer.transportRenderer.clearAllCachedStates();
    }

    @Override
    public ExcavatorRenderState createRenderState() {
        return new ExcavatorRenderState();
    }

    @Override
    public void extractRenderState(ExcavatorBlockEntity blockEntity, ExcavatorRenderState state, float partialTick, Vec3 cameraPos, @Nullable ModelFeatureRenderer.CrumblingOverlay crumblingOverlay) {
        BlockEntityRenderer.super.extractRenderState(blockEntity, state, partialTick, cameraPos, crumblingOverlay);
        state.blockEntity = blockEntity;
        state.partialTick = partialTick;
    }

    @Override
    public void submit(ExcavatorRenderState renderState, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState) {
        if (LaserExcavatorClientConfig.isAllRenderingDisabled()) return;
        if (LaserExcavatorClientConfig.activeRenderBackend() == RenderBackend.LEGACY) submitLegacy(renderState, poseStack, collector, cameraState);
        else submitGpu(renderState, poseStack, collector, cameraState);
    }

    private void submitLegacy(ExcavatorRenderState renderState, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState) {
        ExcavatorBlockEntity blockEntity = renderState.blockEntity;
        if (blockEntity == null || !(blockEntity.getLevel() instanceof ClientLevel clientLevel)) return;
        boolean profiling = ExcavatorProfiler.isEnabled();
        long submitProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.LEGACY_SUBMIT);
        Frustum frustum = ExcavatorViewFrustum.current(cameraState);
        ExcavatorForceFieldStore forceField = blockEntity.getClientForceFieldStore();
        if (profiling) ExcavatorProfiler.increment(ExcavatorProfiler.Counter.EXCAVATOR_FRUSTUM_TESTS);
        if (!frustum.isVisible(forceField.bounds())) {
            if (shouldClearOffscreenTransportCache(blockEntity.getBlockPos(), clientLevel.getGameTime())) transportRenderer.clearCachedStateIfInactive(blockEntity, clientLevel.getGameTime());
            if (profiling) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.EXCAVATOR_FRUSTUM_CULLED);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_LEGACY_CULLED);
            }
            ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_SUBMIT, submitProfile);
            return;
        }
        if (profiling) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.RENDER_CALLS);
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_LEGACY_VISIBLE);
        }
        BlockPos origin = blockEntity.getBlockPos();
        ExcavatorScanState scanState = forceField.scanState();
        ExcavatorArea area = forceField.area();
        ExcavatorClientVisuals.VisualSet visuals = ExcavatorClientVisuals.get(clientLevel, origin);
        boolean energized = forceField.energized();
        float partialTick = renderState.partialTick;
        collector.submitCustomGeometry(poseStack, OPAQUE_DEPTH_LINES,
                (pose, consumer) -> renderLines(blockEntity, clientLevel, partialTick, pose, consumer, area, scanState, forceField.forceFieldY(), energized, visuals, profiling));
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_SUBMIT, submitProfile);
        if (!LaserExcavatorClientConfig.TRANSPORTS_ENABLED.get()) return;
        var transportPreparation = transportRenderer.newFramePreparation();
        collector.submitCustomGeometry(poseStack, ExcavatorTransportRenderer.atlasRenderType(),
                (pose, consumer) -> transportRenderer.render(visuals, clientLevel, blockEntity, partialTick, pose, consumer, frustum, transportPreparation));
        collector.submitCustomGeometry(poseStack, ExcavatorTransportRenderer.itemAtlasRenderType(),
                (pose, consumer) -> transportRenderer.renderItemBillboards(visuals, clientLevel, blockEntity, partialTick, pose, consumer, frustum, transportPreparation));
    }

    private void submitGpu(ExcavatorRenderState renderState, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState) {
        ExcavatorBlockEntity blockEntity = renderState.blockEntity;
        if (blockEntity == null || !(blockEntity.getLevel() instanceof ClientLevel clientLevel)) return;
        boolean profiling = ExcavatorProfiler.isEnabled();
        long submitProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.GPU_SUBMIT);
        ExcavatorForceFieldStore forceField = blockEntity.getClientForceFieldStore();
        Frustum frustum = ExcavatorViewFrustum.current(cameraState);
        if (profiling) ExcavatorProfiler.increment(ExcavatorProfiler.Counter.EXCAVATOR_FRUSTUM_TESTS);
        if (!frustum.isVisible(forceField.bounds())) {
            if (shouldClearOffscreenTransportCache(blockEntity.getBlockPos(), clientLevel.getGameTime()))
                transportRenderer.clearCachedStateIfInactive(blockEntity, clientLevel.getGameTime());
            if (profiling) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.EXCAVATOR_FRUSTUM_CULLED);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_CULLED);
            }
            ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_SUBMIT, submitProfile);
            return;
        }
        if (profiling) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.RENDER_CALLS);
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_VISIBLE);
        }
        BlockPos origin = blockEntity.getBlockPos();
        ExcavatorClientVisuals.VisualSet visuals = ExcavatorClientVisuals.get(clientLevel, origin);
        ExcavatorGpuForceFieldRenderer.track(blockEntity, forceField, clientLevel, renderState.partialTick);
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_SUBMIT, submitProfile);
        if (LaserExcavatorClientConfig.LASERS_ENABLED.get())
            ExcavatorGpuLaserRenderer.track(blockEntity, forceField, visuals, clientLevel, renderState.partialTick);
        if (LaserExcavatorClientConfig.TRANSPORTS_ENABLED.get())
            ExcavatorGpuTransportRenderer.track(blockEntity, visuals, clientLevel, renderState.partialTick);
    }

    private void renderLines(ExcavatorBlockEntity blockEntity, ClientLevel level, float partialTick, PoseStack.Pose pose,
                             VertexConsumer consumer, ExcavatorArea displayArea, ExcavatorScanState state, int fieldWorldY, boolean energized,
                             ExcavatorClientVisuals.VisualSet visuals, boolean profiling) {
        long fieldProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.Section.FORCE_FIELD_RENDER);
        // The extraction event provides frustum state absent from the render callback.
        ExcavatorLineGeometry lines = forceFieldRenderer.render(
                blockEntity, level, partialTick, pose, consumer, displayArea, state, fieldWorldY, energized, profiling);
        ExcavatorProfiler.end(ExcavatorProfiler.Section.FORCE_FIELD_RENDER, fieldProfile);
        if (LaserExcavatorClientConfig.LASERS_ENABLED.get())
            laserRenderer.render(blockEntity, level, partialTick, lines, displayArea, fieldWorldY, visuals, profiling);
    }

    public AABB getRenderBoundingBox(ExcavatorBlockEntity blockEntity) {
        return blockEntity.getClientForceFieldStore().bounds();
    }

    private static boolean shouldClearOffscreenTransportCache(BlockPos pos, long gameTime) {
        long key = pos.asLong();
        long mixed = key ^ (key >>> 17) ^ (key >>> 37);
        return ((gameTime + mixed) & OFFSCREEN_TRANSPORT_CACHE_CLEANUP_MASK) == 0L;
    }

    @Override
    public boolean shouldRenderOffScreen() {
        return true;
    }

    @Override
    public int getViewDistance() {
        return LaserExcavatorClientConfig.RENDER_DISTANCE.get();
     }
}
