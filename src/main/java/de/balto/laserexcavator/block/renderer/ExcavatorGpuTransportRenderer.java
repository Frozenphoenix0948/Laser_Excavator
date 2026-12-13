package de.balto.laserexcavator.block.renderer;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.TransportVisual;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.RenderBackend;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.LightLayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/** Renders the transports */
public final class ExcavatorGpuTransportRenderer {
    private static final int PAGE_SIZE = 256;
    private static final int LARGE_TRANSPORT_PAGE_SIZE = 1024;

    private static final int OWNER_GROUP_SIZE = 64;
    private static final int OWNER_BYTES = 16;
    private static final int TRANSPORT_BYTES = 64;

    private static final int UV_BYTES = 16;

    private static final int LIGHT_BYTES = 16;

    private static final int FRAME_BYTES = 176;
    private static final float TIME_PERIOD = 65536F;

    private static final int MAX_TRANSPORTS = 1_048_576;
    private static final int INDEX_COUNT = 6;
    private static final int CUBE_INDEX_COUNT = 18;
    private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/gpu_transport_markers"))
            .withVertexShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_marker_gpu"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_marker_gpu"))
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.TRIANGLES)
            .withUniform("TransportFrame", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportOwners", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportInstances", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportLights", UniformType.UNIFORM_BUFFER)
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();
    private static final RenderPipeline BILLBOARD_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/gpu_transport_billboards"))
            .withVertexShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_billboard_gpu"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_billboard_gpu"))
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.TRIANGLES)
            .withUniform("TransportFrame", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportOwners", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportInstances", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportLights", UniformType.UNIFORM_BUFFER)
            .withUniform("Lighting", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportUvRects", UniformType.UNIFORM_BUFFER)
            .withSampler("Sampler0") // block atlas
            .withSampler("Sampler1") // item atlas
            .withSampler("Sampler2") // current Minecraft world lightmap
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();
    private static final RenderPipeline CUBE_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/gpu_transport_cubes"))
            .withVertexShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_cube_gpu"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_billboard_gpu"))
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.TRIANGLES)
            .withUniform("TransportFrame", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportOwners", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportInstances", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportLights", UniformType.UNIFORM_BUFFER)
            .withUniform("Lighting", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportUvRects", UniformType.UNIFORM_BUFFER)
            .withSampler("Sampler0")
            .withSampler("Sampler1")
            .withSampler("Sampler2")
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();
    private static final RenderPipeline LARGE_MARKER_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/gpu_transport_markers_large"))
            .withVertexShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_marker_gpu_large"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_marker_gpu"))
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.TRIANGLES)
            .withUniform("TransportFrame", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportOwners", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportInstances", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportLights", UniformType.UNIFORM_BUFFER)
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();
    private static final RenderPipeline LARGE_BILLBOARD_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/gpu_transport_billboards_large"))
            .withVertexShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_billboard_gpu_large"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_billboard_gpu"))
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.TRIANGLES)
            .withUniform("TransportFrame", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportOwners", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportInstances", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportLights", UniformType.UNIFORM_BUFFER)
            .withUniform("Lighting", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportUvRects", UniformType.UNIFORM_BUFFER)
            .withSampler("Sampler0") // block atlas
            .withSampler("Sampler1") // item atlas
            .withSampler("Sampler2") // current Minecraft world lightmap
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();
    private static final RenderPipeline LARGE_CUBE_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/gpu_transport_cubes_large"))
            .withVertexShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_cube_gpu_large"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/transport_billboard_gpu"))
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.TRIANGLES)
            .withUniform("TransportFrame", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportOwners", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportInstances", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportLights", UniformType.UNIFORM_BUFFER)
            .withUniform("Lighting", UniformType.UNIFORM_BUFFER)
            .withUniform("TransportUvRects", UniformType.UNIFORM_BUFFER)
            .withSampler("Sampler0")
            .withSampler("Sampler1")
            .withSampler("Sampler2")
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();
    private static final Vector4f WHITE = new Vector4f(1F, 1F, 1F, 1F);
    private static final Vector3f ZERO = new Vector3f();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final ByteBuffer FRAME = ByteBuffer.allocateDirect(FRAME_BYTES).order(ByteOrder.nativeOrder());

    private static final BlockPos.MutableBlockPos lightSamplePos = new BlockPos.MutableBlockPos();

    private static final int LIGHT_REGION_SHIFT = 4;
    private static final int MAX_REGION_LIGHT_ENTRIES = 8192;
    private static final long REGION_LIGHT_TTL_TICKS = 40;
    private static final Long2LongOpenHashMap regionLightCache = new Long2LongOpenHashMap();
    private static final Long2ObjectOpenHashMap<Owner> owners = new Long2ObjectOpenHashMap<>();
    private static final ArrayList<OwnerPage> ownerPages = new ArrayList<>();
    private static final ArrayList<TransportPage> transportPages = new ArrayList<>();
    private static final ArrayList<TransportPage> visiblePages = new ArrayList<>();

    private static final long OWNER_INITIAL_PRESSURE_IDLE_TICKS = 200;
    private static final long OWNER_PRESSURE_IDLE_TICKS = 60;
    private static final long OWNER_CRITICAL_IDLE_TICKS = 20;
    private static final long SYNTHETIC_OWNER_IDLE_TICKS = 40;

    private static final int PRESSURE_START = MAX_TRANSPORTS * 80 / 100;
    private static final int PRESSURE_STOP = MAX_TRANSPORTS * 70 / 100;
    private static final int MODERATE_PRESSURE = MAX_TRANSPORTS * 92 / 100;
    private static final int CRITICAL_PRESSURE = MAX_TRANSPORTS * 98 / 100;
    private static final int MAX_OWNER_EVICTIONS_PER_TICK = 4;
    private static final int MAX_RECORD_EVICTIONS_PER_TICK = 2048;

    private static final int MAX_PRIORITY_ADMISSIONS_PER_TICK = 2048;

    private static final int EMERGENCY_CAPACITY_THRESHOLD = MAX_TRANSPORTS - MAX_PRIORITY_ADMISSIONS_PER_TICK;
    private static final double OFFSCREEN_PREFETCH_RADIUS_SQ = 128D * 128D;
    private static final long EMERGENCY_OFFSCREEN_GRACE_TICKS = 2;

    private static final double VISIBLE_REPLACEMENT_DISTANCE_RATIO_SQ = 2.25D;

    private static final long EMPTY_PAGE_KEEP_TICKS = 20;
    private static final int MAX_EMPTY_TRANSPORT_PAGES = 16;
    private static final int MAX_EMPTY_OWNER_PAGES = 8;
    private static ClientLevel level;
    private static double anchorX, anchorY, anchorZ;
    private static GpuBuffer vertices, indices, cubeVertices, cubeIndices, frameBuffer;
    private static float partialTick;
    private static long lastPruneTick = Long.MIN_VALUE;
    private static RenderBackend lastBackend;
    private static int activeTransports;
    private static int transportPageSize = PAGE_SIZE;
    private static boolean underTransportPressure;

    private ExcavatorGpuTransportRenderer() {}

    public static void track(ExcavatorBlockEntity entity, ExcavatorClientVisuals.VisualSet visuals,
                             ClientLevel clientLevel, float partial) {
        trackInternal(entity, visuals, clientLevel, partial, false);
    }

    public static void trackSynthetic(ExcavatorBlockEntity entity, ExcavatorClientVisuals.VisualSet visuals,
                                      ClientLevel clientLevel, float partial) {
        trackInternal(entity, visuals, clientLevel, partial, true);
    }

    public static void untrack(BlockPos pos) {
        Owner owner = owners.get(pos.asLong());
        if (owner != null && owner.synthetic) removeOwner(owner);
    }

    private static void trackInternal(ExcavatorBlockEntity entity, ExcavatorClientVisuals.VisualSet visuals,
                                      ClientLevel clientLevel, float partial, boolean synthetic) {
        RenderBackend backend = LaserExcavatorClientConfig.activeRenderBackend();
        if (level != clientLevel || lastBackend != backend) {
            reset(clientLevel);
            lastBackend = backend;
        }
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();
        if (Math.abs(camera.x - anchorX) > 2048 || Math.abs(camera.y - anchorY) > 2048 || Math.abs(camera.z - anchorZ) > 2048)
            reset(clientLevel);
        lastBackend = backend;
        if (owners.isEmpty() && transportPages.isEmpty())
            transportPageSize = supportedTransportPageSize();
        partialTick = partial;
        BlockPos pos = entity.getBlockPos();
        Owner owner = owners.get(pos.asLong());
        if (owner != null && (owner.entity != entity || owner.synthetic != synthetic)) {
            removeOwner(owner);
            owner = null;
        }
        if (owner == null) {
            OwnerPage page = availableOwnerPage(pos);
            int index = page.allocate();
            owner = new Owner(pos, entity, page, index, synthetic);
            owners.put(pos.asLong(), owner);
            int offset = index * OWNER_BYTES;
            page.records.putFloat(offset, (float) (pos.getX() - anchorX));
            page.records.putFloat(offset + 4, (float) (pos.getY() - anchorY));
            page.records.putFloat(offset + 8, (float) (pos.getZ() - anchorZ));
            page.records.putFloat(offset + 12, 0F);
            page.dirty(index);
        }
        owner.lastTrackedTick = clientLevel.getGameTime();
        owner.latestVisuals = visuals;

        if (underTransportPressure || activeTransports >= PRESSURE_START)
            synchronizeRemovals(owner, visuals);
        else synchronize(owner, visuals);
    }

    private static void synchronize(Owner owner, ExcavatorClientVisuals.VisualSet visuals) {
        synchronize(owner, visuals, Integer.MAX_VALUE);
    }

    private static int synchronize(Owner owner, ExcavatorClientVisuals.VisualSet visuals, int budget) {
        synchronizeRemovals(owner, visuals);
        var source = visuals.transports();
        if (source.isEmpty() || source.getLast().sequenceId() <= owner.lastAddedSequence || budget <= 0) return 0;
        int admitted = 0;
        int from = firstNewTransport(source, owner.lastAddedSequence);
        for (int i = from; i < source.size(); i++) {
            if (admitted == budget) return admitted;
            if (activeTransports >= MAX_TRANSPORTS) {
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_LIMIT_SKIPS, source.size() - i);
                // Rejected records remain pending for a later distance-priority admission.
                return admitted;
            }
            TransportVisual visual = source.get(i);
            addTransport(owner, visual);
            owner.lastAddedSequence = visual.sequenceId();
            admitted++;
        }
        return admitted;
    }

    private static void synchronizeRemovals(Owner owner, ExcavatorClientVisuals.VisualSet visuals) {
        if (owner.visuals != visuals || owner.resetRevision != visuals.transportResetRevision()) {
            for (TransportSlot slot : owner.transports.values()) removeTransport(slot);
            owner.transports.clear();
            owner.visuals = visuals;
            owner.resetRevision = visuals.transportResetRevision();
            owner.removalRevision = visuals.transportRemovalRevision();
            owner.lastAddedSequence = Long.MIN_VALUE;
        } else {
            long currentRevision = visuals.transportRemovalRevision();
            boolean stale = false;
            for (long revision = owner.removalRevision + 1; revision <= currentRevision; revision++) {
                long id = visuals.transportRemovalSequence(revision);
                if (id == Long.MIN_VALUE) { stale = true; break; }
                TransportSlot removed = owner.transports.remove(id);
                if (removed != null) removeTransport(removed);
            }
            owner.removalRevision = currentRevision;
            if (stale) {
                Long2ObjectOpenHashMap<TransportSlot> remaining = new Long2ObjectOpenHashMap<>();
                for (TransportVisual visual : visuals.transports()) {
                    TransportSlot slot = owner.transports.get(visual.sequenceId());
                    if (slot != null) remaining.put(visual.sequenceId(), slot);
                }
                for (var entry : owner.transports.long2ObjectEntrySet()) {
                    if (!remaining.containsKey(entry.getLongKey())) removeTransport(entry.getValue());
                }
                owner.transports.clear();
                owner.transports.putAll(remaining);
            }
        }
    }

    private static ExcavatorClientVisuals.VisualSet ownerSource(Owner owner) {
        if (owner.synthetic) return owner.latestVisuals;
        if (owner.lastTrackedTick == level.getGameTime() && owner.latestVisuals != null)
            return owner.latestVisuals;
        return ExcavatorClientVisuals.get(level, owner.pos);
    }

    private static boolean hasPendingTransports(Owner owner, ExcavatorClientVisuals.VisualSet visuals) {
        if (visuals == null) return false;
        var list = visuals.transports();
        return !list.isEmpty() && (owner.visuals != visuals
                || owner.resetRevision != visuals.transportResetRevision()
                || list.getLast().sequenceId() > owner.lastAddedSequence);
    }

    private static double ownerDistanceSquared(Owner owner, Vec3 camera) {
        double dx = owner.pos.getX() + 0.5 - camera.x;
        double dy = owner.pos.getY() + 0.5 - camera.y;
        double dz = owner.pos.getZ() + 0.5 - camera.z;
        return dx * dx + dy * dy + dz * dz;
    }

    private static int firstNewTransport(List<TransportVisual> source, long sequence) {
        int low = 0, high = source.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (source.get(mid).sequenceId() <= sequence) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    private static int supportedTransportPageSize() {
        return GL11.glGetInteger(GL31.GL_MAX_UNIFORM_BLOCK_SIZE) >= LARGE_TRANSPORT_PAGE_SIZE * TRANSPORT_BYTES
                ? LARGE_TRANSPORT_PAGE_SIZE : PAGE_SIZE;
    }

    private static void addTransport(Owner owner, TransportVisual visual) {
        TransportPage page = availableTransportPage(owner.page);
        int index = page.count++;
        TransportSlot slot = new TransportSlot(page, index);
        page.entries[index] = slot;
        owner.transports.put(visual.sequenceId(), slot);
        writeTransport(page, index * TRANSPORT_BYTES, owner, visual);
        // Bookkeep arrivals in O(1); no per-frame CPU transport position or region migration.
        if (page.uvRecords.getFloat(index * UV_BYTES) >= 0F) {
            page.blockCount++;
            page.includeTrajectory(owner, visual);
        }
        page.includeVisibilityTrajectory(owner, visual);
        page.dirty(index);
        activeTransports++;
    }

    private static void writeTransport(TransportPage page, int offset, Owner owner, TransportVisual visual) {
        ByteBuffer data = page.records;
        data.putFloat(offset, visual.sourceX());
        data.putFloat(offset + 4, visual.sourceY());
        data.putFloat(offset + 8, visual.sourceZ());
        data.putFloat(offset + 12, Math.floorMod(visual.startGameTime(), (long) TIME_PERIOD));
        data.putFloat(offset + 16, visual.liftDeltaY());
        data.putFloat(offset + 20, visual.fieldDeltaX());
        data.putFloat(offset + 24, visual.fieldDeltaZ());
        data.putFloat(offset + 28, visual.descentDeltaY());
        data.putFloat(offset + 32, visual.invLiftTicks());
        data.putFloat(offset + 36, visual.invFieldTicks());
        data.putFloat(offset + 40, visual.invDescentTicks());
        data.putFloat(offset + 44, visual.liftEndTicks());

        int uvOffset = (offset / TRANSPORT_BYTES) * UV_BYTES;
        ByteBuffer uvs = page.uvRecords;
        int rgb;
        if (visual.blockItem() && visual.visualStack().getItem() instanceof BlockItem blockItem) {
            var texture = ExcavatorClientVisuals.resolveBlockTexture(blockItem);
            rgb = texture.markerRgb();
            uvs.putFloat(uvOffset, texture.u0());
            uvs.putFloat(uvOffset + 4, texture.v0());
            uvs.putFloat(uvOffset + 8, texture.u1());
            uvs.putFloat(uvOffset + 12, texture.v1());
        } else if (!visual.visualStack().isEmpty()) {
            int seed = (int) visual.sequenceId();
            rgb = ExcavatorClientVisuals.resolveItemMarkerColor(visual.visualStack(), level, seed);
            var texture = ExcavatorClientVisuals.resolveItemTexture(visual.visualStack(), level, seed);
            uvs.putFloat(uvOffset, (texture.blockAtlas() ? -2F : -4F) - texture.u0());
            uvs.putFloat(uvOffset + 4, texture.v0());
            uvs.putFloat(uvOffset + 8, texture.u1());
            uvs.putFloat(uvOffset + 12, texture.v1());
        } else {
            rgb = 0xAAAAAA;
            uvs.putFloat(uvOffset, -6F);
            uvs.putFloat(uvOffset + 4, 0F);
            uvs.putFloat(uvOffset + 8, 0F);
            uvs.putFloat(uvOffset + 12, 0F);
        }
        data.putFloat(offset + 48, visual.fieldEndTicks());
        data.putFloat(offset + 52, visual.totalDurationTicks());
        data.putFloat(offset + 56, rgb & 0xFFFFFF); // exact integer representation in float32
        data.putFloat(offset + 60, owner.index);
        writeTransportLighting(page, offset / TRANSPORT_BYTES, owner, visual);
    }

    /**
     * Only 16 light samples per path are precalculated an then used
     */
    private static void writeTransportLighting(TransportPage page, int index,
                                               Owner owner, TransportVisual visual) {
        float sx = visual.sourceX(), sy = visual.sourceY(), sz = visual.sourceZ();
        float fieldY = sy + visual.liftDeltaY();
        int minimum = Mth.clamp(LaserExcavatorClientConfig.MIN_TRANSPORT_BLOCK_LIGHT.get(), 0, 15);
        int offset = index * LIGHT_BYTES;
        long lightingProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.GPU_TRANSPORT_LIGHT_PREPARATION);
        for (int word = 0; word < 4; word++) {
            int packed = 0;
            for (int k = 0; k < 4; k++) {
                int i = word * 4 + k;
                float x, y, z;
                if (i < 8) {
                    float t = i / 7F;
                    x = sx; y = sy + visual.liftDeltaY() * t; z = sz;
                } else if (i < 12) {
                    float t = (i - 8) / 3F;
                    x = sx + visual.fieldDeltaX() * t;
                    y = fieldY;
                    z = sz + visual.fieldDeltaZ() * t;
                } else {
                    float t = (i - 12) / 3F;
                    x = sx + visual.fieldDeltaX();
                    y = fieldY + visual.descentDeltaY() * t;
                    z = sz + visual.fieldDeltaZ();
                }
                packed |= sampleLight(owner, x, y, z, minimum) << (8 * k);
            }
            page.lightRecords.putInt(offset + word * Integer.BYTES, packed);
        }
        ExcavatorProfiler.end(ExcavatorProfiler.Section.GPU_TRANSPORT_LIGHT_PREPARATION, lightingProfile);
    }

    private static int sampleLight(Owner owner, float x, float y, float z, int minimum) {
        int regionX = (owner.pos.getX() + Mth.floor(x)) >> LIGHT_REGION_SHIFT;
        int regionY = (owner.pos.getY() + Mth.floor(y)) >> LIGHT_REGION_SHIFT;
        int regionZ = (owner.pos.getZ() + Mth.floor(z)) >> LIGHT_REGION_SHIFT;
        long key = BlockPos.asLong(regionX, regionY, regionZ);
        long tick = level.getGameTime();
        long cached = regionLightCache.getOrDefault(key, -1L);
        int raw;
        if (cached >= 0 && tick >= (cached >>> 8)
                && tick - (cached >>> 8) < REGION_LIGHT_TTL_TICKS) {
            raw = (int) (cached & 255L);
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_REGION_LIGHT_HITS);
        } else {
            lightSamplePos.set((regionX << 4) + 8, (regionY << 4) + 8, (regionZ << 4) + 8);
            if (level.hasChunkAt(lightSamplePos)) {
                int block = Mth.clamp(level.getBrightness(LightLayer.BLOCK, lightSamplePos), 0, 15);
                int sky = Mth.clamp(level.getBrightness(LightLayer.SKY, lightSamplePos), 0, 15);
                raw = block | (sky << 4);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_REGION_LIGHT_WORLD_SAMPLES);
            } else {
                raw = 0;
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_REGION_LIGHT_UNLOADED);
            }
            if (regionLightCache.size() >= MAX_REGION_LIGHT_ENTRIES && cached < 0) {
                regionLightCache.clear();
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_REGION_LIGHT_RESETS);
            }
            regionLightCache.put(key, (tick << 8) | raw);
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_REGION_LIGHT_MISSES);
        }
        int adjustedBlock = Math.max(minimum, raw & 15);
        return adjustedBlock | (raw & 0xF0);
    }

    private static OwnerPage availableOwnerPage(BlockPos pos) {
        // Group owners in O(1); no CPU transport timing wheel or position-based LOD.
        long group = ownerGroupKey(pos);
        for (OwnerPage page : ownerPages)
            if (page.groupKey == group && page.count < PAGE_SIZE) return page;
        OwnerPage page = new OwnerPage(group);
        ownerPages.add(page);
        return page;
    }

    private static long ownerGroupKey(BlockPos pos) {
        long x = Math.floorDiv(pos.getX(), OWNER_GROUP_SIZE);
        long z = Math.floorDiv(pos.getZ(), OWNER_GROUP_SIZE);
        return (x << 32) ^ (z & 0xffffffffL);
    }

    private static TransportPage availableTransportPage(OwnerPage ownerPage) {
        // New and recently recycled slots are generally in the final page.
        for (int i = ownerPage.pages.size() - 1; i >= 0; i--) {
            TransportPage page = ownerPage.pages.get(i);
            if (page.count < page.capacity) {
                page.emptySinceTick = Long.MIN_VALUE;
                return page;
            }
        }
        TransportPage page = new TransportPage(ownerPage);
        ownerPage.pages.add(page);
        transportPages.add(page);
        return page;
    }

    private static void removeTransport(TransportSlot slot) {
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_REMOVALS);
        TransportPage page = slot.page;
        int end = --page.count;
        activeTransports--;
        if (page.uvRecords.getFloat(slot.index * UV_BYTES) >= 0F) page.blockCount--;
        if (slot.index != end) {
            TransportSlot moved = page.entries[end];
            int dst = slot.index * TRANSPORT_BYTES;
            int src = end * TRANSPORT_BYTES;
            for (int i = 0; i < TRANSPORT_BYTES; i += 4)
                page.records.putInt(dst + i, page.records.getInt(src + i));
            page.entries[slot.index] = moved;
            moved.index = slot.index;
            int uvDst = slot.index * UV_BYTES;
            int uvSrc = end * UV_BYTES;
            for (int i = 0; i < UV_BYTES; i += 4)
                page.uvRecords.putInt(uvDst + i, page.uvRecords.getInt(uvSrc + i));
            int lightDst = slot.index * LIGHT_BYTES;
            int lightSrc = end * LIGHT_BYTES;
            for (int i = 0; i < LIGHT_BYTES; i += 4)
                page.lightRecords.putInt(lightDst + i, page.lightRecords.getInt(lightSrc + i));
            page.dirty(slot.index);
        }
        page.entries[end] = null;
        if (page.count == 0) {
            page.resetCubeBounds();
            page.resetVisibilityBounds();
            page.removalsSinceBounds = 0;
        } else page.removalsSinceBounds++;
    }

    private static void removeOwner(Owner owner) {
        owners.remove(owner.pos.asLong());
        releaseOwner(owner);
    }

    private static void releaseOwner(Owner owner) {
        for (TransportSlot slot : owner.transports.values()) removeTransport(slot);
        owner.transports.clear();
        owner.page.release(owner.index);
    }

    public static void cleanupDisconnected() {
        if (level != null && Minecraft.getInstance().level != level) reset(null);
    }

    private static net.minecraft.client.renderer.culling.Frustum extractedFrustum;
    private static Object extractedRenderState;

    public static void captureFrustum(ExtractLevelRenderStateEvent event) {
        extractedFrustum = event.getFrustum();
        extractedRenderState = event.getRenderState();
    }

    public static void flush(RenderLevelStageEvent.AfterOpaqueFeatures event) {
        if (!LaserExcavatorClientConfig.isGpuBackend()
                || LaserExcavatorClientConfig.isAllRenderingDisabled()
                || !LaserExcavatorClientConfig.TRANSPORTS_ENABLED.get()) {
            if (level != null) reset(null);
            ExcavatorProfiler.recordGpuTransportActive(0, 0, 0);
            return;
        }
        if (level == null) return;
        if (Minecraft.getInstance().level != level) { reset(null); return; }
        long tick = level.getGameTime();
        if (lastPruneTick != tick) {
            long syncProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.GPU_TRANSPORT_TICK_SYNC);
            lastPruneTick = tick;
            Vec3 cameraPosition = Minecraft.getInstance().gameRenderer.getMainCamera().position();
            Iterator<Owner> ownerIterator = owners.values().iterator();
            while (ownerIterator.hasNext()) {
                Owner owner = ownerIterator.next();
                long idleTicks = tick - owner.lastTrackedTick;
                if ((!owner.synthetic && (!level.hasChunkAt(owner.pos) || owner.entity.isRemoved()
                        || (idleTicks != 0 && level.getBlockEntity(owner.pos) != owner.entity)))
                        || owner.synthetic && idleTicks > SYNTHETIC_OWNER_IDLE_TICKS) {
                    ownerIterator.remove();
                    releaseOwner(owner);
                } else if (!owner.synthetic && idleTicks > 0) {
                    ExcavatorClientVisuals.VisualSet visuals = ExcavatorClientVisuals.get(level, owner.pos);
                    // At capacity, retire only expired unseen records before prioritized admission.
                    if (!underTransportPressure && activeTransports < PRESSURE_START)
                        synchronize(owner, visuals);
                    else if (!owner.transports.isEmpty())
                        synchronizeRemovals(owner, visuals);
                }
            }
            if (activeTransports >= PRESSURE_START) underTransportPressure = true;
            else if (activeTransports <= PRESSURE_STOP) underTransportPressure = false;
            if (underTransportPressure) {
                ArrayList<Owner> prioritized = new ArrayList<>(owners.values());
                prioritized.sort((a, b) -> {
                    boolean aVisible = a.lastTrackedTick == tick;
                    boolean bVisible = b.lastTrackedTick == tick;
                    if (aVisible != bVisible) return aVisible ? -1 : 1;
                    int distance = Double.compare(ownerDistanceSquared(a, cameraPosition),
                            ownerDistanceSquared(b, cameraPosition));
                    return distance != 0 ? distance : Long.compare(a.pos.asLong(), b.pos.asLong());
                });

                // Find the nearest visible owner awaiting records before evicting distant cached records.
                double nearestWaitingSq = Double.POSITIVE_INFINITY;
                for (Owner owner : prioritized) {
                    if (owner.lastTrackedTick != tick) break;
                    if (hasPendingTransports(owner, ownerSource(owner))) {
                        nearestWaitingSq = ownerDistanceSquared(owner, cameraPosition);
                        break;
                    }
                }

                long grace = activeTransports >= CRITICAL_PRESSURE ? OWNER_CRITICAL_IDLE_TICKS
                        : activeTransports >= MODERATE_PRESSURE ? OWNER_PRESSURE_IDLE_TICKS
                        : OWNER_INITIAL_PRESSURE_IDLE_TICKS;
                boolean emergency = activeTransports >= EMERGENCY_CAPACITY_THRESHOLD
                        && nearestWaitingSq < Double.POSITIVE_INFINITY;
                ArrayList<Owner> candidates = new ArrayList<>();
                for (Owner owner : owners.values()) {
                    if (owner.transports.isEmpty()) continue;
                    long idle = tick - owner.lastTrackedTick;
                    double distanceSq = ownerDistanceSquared(owner, cameraPosition);
                    boolean oldOffscreen = !owner.synthetic && idle > grace;
                    // At critical pressure, admit nearby visible records ahead of off-screen grace retention.
                    boolean distantOffscreen = emergency && idle > EMERGENCY_OFFSCREEN_GRACE_TICKS
                            && distanceSq > nearestWaitingSq;
                    // As a last resort, replace much farther visible records for a nearer waiting owner.
                    boolean distantVisible = emergency && idle == 0
                            && distanceSq > nearestWaitingSq * VISIBLE_REPLACEMENT_DISTANCE_RATIO_SQ;
                    if (oldOffscreen || distantOffscreen || distantVisible) candidates.add(owner);
                }
                candidates.sort((a, b) -> {
                    int distance = Double.compare(ownerDistanceSquared(b, cameraPosition),
                            ownerDistanceSquared(a, cameraPosition));
                    return distance != 0 ? distance : Long.compare(a.pos.asLong(), b.pos.asLong());
                });
                int removedOwners = 0;
                int removedRecords = 0;
                for (Owner owner : candidates) {
                    if (removedOwners >= MAX_OWNER_EVICTIONS_PER_TICK
                            || removedRecords >= MAX_RECORD_EVICTIONS_PER_TICK) break;
                    // Distance eviction requires a nearer waiting visible owner; grace expiry works at lower
                    // occupancy.
                    int records = owner.transports.size();
                    removeOwner(owner);
                    removedOwners++;
                    removedRecords += records;
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_PRIORITY_EVICTED_RECORDS, records);
                    if (activeTransports <= PRESSURE_STOP) {
                        underTransportPressure = false;
                        break;
                    }
                    if (emergency && activeTransports < EMERGENCY_CAPACITY_THRESHOLD) break;
                }

                // Admit visible transports nearest-first, then nearby off-screen ones. Unadmitted IDs remain
                // pending.
                int remainingBudget = MAX_PRIORITY_ADMISSIONS_PER_TICK;
                for (Owner owner : prioritized) {
                    if (!underTransportPressure || remainingBudget == 0
                            || activeTransports >= MAX_TRANSPORTS) break;
                    // Eviction may have removed this owner from the table.
                    if (owners.get(owner.pos.asLong()) != owner) continue;
                    if (owner.lastTrackedTick != tick
                            && ownerDistanceSquared(owner, cameraPosition) > OFFSCREEN_PREFETCH_RADIUS_SQ)
                        continue;
                    ExcavatorClientVisuals.VisualSet visuals = ownerSource(owner);
                    if (visuals == null || !hasPendingTransports(owner, visuals)) continue;
                    int admitted = synchronize(owner, visuals, remainingBudget);
                    remainingBudget -= admitted;
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_PRIORITY_ADMISSIONS, admitted);
                }
            }
            // Prune empty reusable pages from both indexes after grace expiry or pool overflow.
            int retainedEmptyTransportPages = 0;
            Iterator<TransportPage> pageIterator = transportPages.iterator();
            while (pageIterator.hasNext()) {
                TransportPage page = pageIterator.next();
                if (page.count != 0) {
                    page.emptySinceTick = Long.MIN_VALUE;
                    continue;
                }
                if (page.emptySinceTick == Long.MIN_VALUE) page.emptySinceTick = tick;
                if (retainedEmptyTransportPages < MAX_EMPTY_TRANSPORT_PAGES
                        && (!underTransportPressure || tick - page.emptySinceTick < EMPTY_PAGE_KEEP_TICKS)) {
                    retainedEmptyTransportPages++;
                    continue;
                }
                page.gpu.close();
                page.uvGpu.close();
                page.lightGpu.close();
                page.ownerPage.pages.remove(page);
                pageIterator.remove();
            }
            int retainedEmptyOwnerPages = 0;
            Iterator<OwnerPage> emptyPageIterator = ownerPages.iterator();
            while (emptyPageIterator.hasNext()) {
                OwnerPage page = emptyPageIterator.next();
                if (page.count != 0) {
                    page.emptySinceTick = Long.MIN_VALUE;
                    continue;
                }
                // A retained transport page still references its owner UBO.
                if (!page.pages.isEmpty()) continue;
                if (page.emptySinceTick == Long.MIN_VALUE) page.emptySinceTick = tick;
                if (retainedEmptyOwnerPages < MAX_EMPTY_OWNER_PAGES
                        && (!underTransportPressure || tick - page.emptySinceTick < EMPTY_PAGE_KEEP_TICKS)) {
                    retainedEmptyOwnerPages++;
                    continue;
                }
                page.gpu.close();
                emptyPageIterator.remove();
            }
            ExcavatorProfiler.end(ExcavatorProfiler.Section.GPU_TRANSPORT_TICK_SYNC, syncProfile);
        }
        ExcavatorProfiler.recordGpuTransportActive(owners.size(), activeTransports, transportPages.size());
        // Retain reusable pages across brief zero-owner frames; reset for world/backend changes.
        if (owners.isEmpty()) return;
        if (activeTransports == 0) return;
        long profile = ExcavatorProfiler.begin(ExcavatorProfiler.isEnabled(), ExcavatorProfiler.Section.TRANSPORT_RENDER);
        try {
            long setupProfile = ExcavatorProfiler.begin(ExcavatorProfiler.TransportSubsection.GPU_FRAME_SETUP);
            initializeGeometry();
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();
            var cam = Minecraft.getInstance().gameRenderer.getMainCamera();
            var right = cam.leftVector();
            var up = cam.upVector();
            float markerSize = LaserExcavatorClientConfig.TRANSPORT_MARKER_HALF_SIZE.get().floatValue();
            // Legacy LOD distances are per-frame uniforms, not per-transport uploads.
            float billboardDist = LaserExcavatorClientConfig.BILLBOARD_DISTANCE.get().floatValue();
            float largeDist = Math.max(billboardDist,
                    LaserExcavatorClientConfig.TRANSPORT_LARGE_MARKER_DISTANCE.get().floatValue());
            float smallDist = Math.max(largeDist,
                    LaserExcavatorClientConfig.TRANSPORT_SMALL_MARKER_DISTANCE.get().floatValue());
            float batchDist = Math.max(smallDist,
                    LaserExcavatorClientConfig.TRANSPORT_BATCH_DISTANCE.get().floatValue());
            float maxDist = Math.max(batchDist,
                    LaserExcavatorClientConfig.TRANSPORT_MAX_RENDER_DISTANCE.get().floatValue());
            FRAME.clear();
            event.getPoseStack().last().pose().get(0, FRAME);
            FRAME.position(64);
            FRAME.putFloat((float) (anchorX - camera.x));
            FRAME.putFloat((float) (anchorY - camera.y));
            FRAME.putFloat((float) (anchorZ - camera.z));
            FRAME.putFloat(Math.floorMod(tick, (long) TIME_PERIOD) + partialTick);
            FRAME.putFloat(right.x() * markerSize);
            FRAME.putFloat(right.y() * markerSize);
            FRAME.putFloat(right.z() * markerSize);
            FRAME.putFloat(TIME_PERIOD);
            FRAME.putFloat(up.x() * markerSize);
            FRAME.putFloat(up.y() * markerSize);
            FRAME.putFloat(up.z() * markerSize);
            FRAME.putFloat(maxDist * maxDist);
            float blockHalfSize = LaserExcavatorClientConfig.BLOCK_VISUAL_HALF_SIZE.get().floatValue();
            float itemHalfSize = LaserExcavatorClientConfig.ITEM_VISUAL_HALF_SIZE.get().floatValue();
            float safeMarker = Math.max(markerSize, 0.001F);
            // Individual small-marker scale from the Legacy marker geometry.
            FRAME.putFloat(blockHalfSize / safeMarker)
                    .putFloat(itemHalfSize / safeMarker)
                    .putFloat(0.5625F * 1.45F * 0.70710677F)
                    .putFloat(billboardDist * billboardDist); // Reserved.w: near-cube threshold
            // Squared distances avoid per-vertex square roots for LOD classification.
            float blockShrinkStart = billboardDist + (largeDist - billboardDist) * 0.5F;
            FRAME.putFloat(blockShrinkStart * blockShrinkStart)
                    .putFloat(largeDist * largeDist)
                    .putFloat(smallDist * smallDist)
                    .putFloat(batchDist * batchDist);
            int batchMax = Math.max(1, LaserExcavatorClientConfig.TRANSPORT_BATCH_MAX_MARKERS.get());
            int batchMin = Math.min(batchMax,
                    Math.max(1, LaserExcavatorClientConfig.TRANSPORT_BATCH_MIN_MARKERS.get()));
            FRAME.putFloat(batchMin / (float) batchMax)
                    .putFloat(LaserExcavatorClientConfig.TRANSPORT_BATCH_FALLOFF_EXPONENT.get().floatValue())
                    .putFloat(1F / Math.max(1F, maxDist * maxDist - batchDist * batchDist))
                    .putFloat(0F);
            // Compute full-time rotation once per frame, avoiding repeated per-vertex trigonometry and 65536-tick
            // wrap.
            double cubeAngle = (tick + (double) partialTick) * (Math.PI / 36.0);
            FRAME.putFloat((float) Math.cos(cubeAngle))
                    .putFloat((float) Math.sin(cubeAngle))
                    .putFloat(0F).putFloat(0F);
            FRAME.flip();
            ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.GPU_FRAME_SETUP, setupProfile);
            long uploadsProfile = ExcavatorProfiler.begin(ExcavatorProfiler.TransportSubsection.GPU_ALL_UPLOADS);
            encoder.writeToBuffer(frameBuffer.slice(), FRAME);
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_COMMANDS);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_BYTES, FRAME_BYTES);
            for (OwnerPage page : ownerPages) {
                if (page.dirtyEnd <= page.dirtyStart) continue;
                int start = page.dirtyStart * OWNER_BYTES;
                int length = (page.dirtyEnd - page.dirtyStart) * OWNER_BYTES;
                ByteBuffer data = page.records.duplicate().order(ByteOrder.nativeOrder());
                data.position(start).limit(start + length);
                encoder.writeToBuffer(page.gpu.slice(start, length), data);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_COMMANDS);
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_BYTES, length);
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_OWNER_UPLOADS, length / OWNER_BYTES);
                page.dirtyStart = Integer.MAX_VALUE;
                page.dirtyEnd = 0;
            }
            for (TransportPage page : transportPages) {
                if (page.count == 0 || page.dirtyEnd <= page.dirtyStart) continue;
                int first = page.dirtyStart, last = Math.min(page.count, page.dirtyEnd);
                if (first >= last) { page.clearDirty(); continue; }
                long scanProfile = ExcavatorProfiler.begin(ExcavatorProfiler.TransportSubsection.GPU_DIRTY_RANGE_SCAN);
                // Merge dirty ranges across gaps of up to three records; use one upload if fragmented (>16 runs)
                // or mostly dirty.
                int runs = 0, cursor = first;
                while (cursor < last) {
                    while (cursor < last && !page.isDirty(cursor)) cursor++;
                    if (cursor >= last) break;
                    int from = cursor++, to = cursor;
                    while (cursor < last) {
                        if (page.isDirty(cursor)) {
                            to = ++cursor;
                        } else {
                            int next = cursor;
                            while (next < last && next - cursor < 4 && !page.isDirty(next)) next++;
                            if (next < last && page.isDirty(next)) {
                                cursor = next;
                                to = ++cursor;
                            } else break;
                        }
                    }
                    if (runs == page.rangeStarts.length) { runs = -1; break; }
                    page.rangeStarts[runs] = from;
                    page.rangeEnds[runs] = to;
                    runs++;
                    cursor = to;
                }
                if (runs < 0 || runs > 8) {
                    page.rangeStarts[0] = first;
                    page.rangeEnds[0] = last;
                    runs = 1;
                }
                ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.GPU_DIRTY_RANGE_SCAN, scanProfile);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_DIRTY_PAGES);
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_DIRTY_RANGES, runs);
                long pageWriteProfile = ExcavatorProfiler.begin(ExcavatorProfiler.TransportSubsection.GPU_PAGE_BUFFER_WRITES);
                for (int run = 0; run < runs; run++) {
                    int from = page.rangeStarts[run], to = page.rangeEnds[run];
                    int start = from * TRANSPORT_BYTES, length = (to - from) * TRANSPORT_BYTES;
                    ByteBuffer data = page.records.duplicate().order(ByteOrder.nativeOrder());
                    data.position(start).limit(start + length);
                    encoder.writeToBuffer(page.gpu.slice(start, length), data);
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_COMMANDS);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_BYTES, length);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_UPLOADS, to - from);
                    int uvStart = from * UV_BYTES, uvLength = (to - from) * UV_BYTES;
                    ByteBuffer uvData = page.uvRecords.duplicate().order(ByteOrder.nativeOrder());
                    uvData.position(uvStart).limit(uvStart + uvLength);
                    encoder.writeToBuffer(page.uvGpu.slice(uvStart, uvLength), uvData);
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_COMMANDS);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_BYTES, uvLength);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_UV_UPLOADS, to - from);
                    int lightStart = from * LIGHT_BYTES, lightLength = (to - from) * LIGHT_BYTES;
                    ByteBuffer lightData = page.lightRecords.duplicate().order(ByteOrder.nativeOrder());
                    lightData.position(lightStart).limit(lightStart + lightLength);
                    encoder.writeToBuffer(page.lightGpu.slice(lightStart, lightLength), lightData);
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_COMMANDS);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_BUFFER_WRITE_BYTES, lightLength);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_LIGHT_UPLOADS, to - from);
                }
                ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.GPU_PAGE_BUFFER_WRITES, pageWriteProfile);
                page.clearDirty();
            }
            ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.GPU_ALL_UPLOADS, uploadsProfile);
            long passProfile = ExcavatorProfiler.begin(ExcavatorProfiler.TransportSubsection.GPU_PASS_SETUP);
            var target = Minecraft.getInstance().getMainRenderTarget();
            var color = RenderSystem.outputColorTextureOverride != null
                    ? RenderSystem.outputColorTextureOverride : target.getColorTextureView();
            var depth = RenderSystem.outputDepthTextureOverride != null
                    ? RenderSystem.outputDepthTextureOverride : target.getDepthTextureView();
            // Minecraft 26.1.2 may map/resize uniform buffers here: prepare BEFORE the render pass.
            var transforms = RenderSystem.getDynamicUniforms().writeTransform(
                    RenderSystem.getModelViewMatrix(), WHITE, ZERO, IDENTITY);
            boolean markersOnly = LaserExcavatorClientConfig.TRANSPORT_MARKERS_ONLY.get();
            // LOCATION_BLOCKS is a texture location, not an atlas ID; resolve through TextureManager and bind
            // both atlases once.
            var textureManager = Minecraft.getInstance().getTextureManager();
            var blockAtlas = markersOnly ? null : textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS);
            var itemAtlas = markersOnly ? null : textureManager.getTexture(TextureAtlas.LOCATION_ITEMS);
            // Cull with conservative swept page bounds; shaders still compute exact transport positions and LOD.
            var frustum = event.getLevelRenderState() == extractedRenderState
                    ? extractedFrustum : null;
            double visibilityPadding = Math.max(4.0, Math.max(blockHalfSize, itemHalfSize) * 2.0);
            visiblePages.clear();
            double reach = maxDist + visibilityPadding, reachSq = reach * reach;
            for (TransportPage page : transportPages) {
                if (page.count == 0) continue;
                page.rebuildBoundsIfNeeded();
                if (!page.mightContainWithinDistance(camera, reachSq)) continue;
                if (page.isInFrustum(frustum, visibilityPadding)) visiblePages.add(page);
            }
            // Sort whole pages near-first for early depth rejection; avoid per-transport CPU animation.
            visiblePages.sort((a, b) -> Double.compare(a.distanceSquaredTo(camera), b.distanceSquaredTo(camera)));
            // Texture/sampler and dynamic uniforms must be ready BEFORE opening a pass.
            var atlasSampler = markersOnly ? null : RenderSystem.getSamplerCache()
                    .getClampToEdge(FilterMode.NEAREST);
            // The same 16x16 lightmap vanilla world geometry uses; unlike a
            // baked RGB approximation, it responds to daylight, gamma and effects.
            var worldLightmap = markersOnly ? null : Minecraft.getInstance().gameRenderer.levelLightmap();
            boolean largePageShader = transportPageSize == LARGE_TRANSPORT_PAGE_SIZE;
            try (var pass = encoder.createRenderPass(() -> "Laser Excavator GPU transports",
                    color, OptionalInt.empty(), depth, OptionalDouble.empty())) {
                pass.setPipeline(markersOnly ? (largePageShader ? LARGE_MARKER_PIPELINE : PIPELINE)
                        : (largePageShader ? LARGE_BILLBOARD_PIPELINE : BILLBOARD_PIPELINE));
                if (!markersOnly) {
                    pass.bindTexture("Sampler0", blockAtlas.getTextureView(), atlasSampler);
                    pass.bindTexture("Sampler1", itemAtlas.getTextureView(), atlasSampler);
                    pass.bindTexture("Sampler2", worldLightmap, atlasSampler);
                }
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transforms);
                pass.setUniform("TransportFrame", frameBuffer);
                pass.setVertexBuffer(0, vertices);
                pass.setIndexBuffer(indices, VertexFormat.IndexType.SHORT);
                ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.GPU_PASS_SETUP, passProfile);
                long quadProfile = ExcavatorProfiler.begin(ExcavatorProfiler.TransportSubsection.GPU_QUAD_SUBMISSIONS);
                for (TransportPage page : visiblePages) {
                    pass.setUniform("TransportOwners", page.ownerPage.gpu);
                    pass.setUniform("TransportInstances", page.gpu);
                    pass.setUniform("TransportLights", page.lightGpu);
                    if (!markersOnly) pass.setUniform("TransportUvRects", page.uvGpu);
                    pass.drawIndexed(0, 0, INDEX_COUNT, page.count);
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_DRAWS);
                }
                ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.GPU_QUAD_SUBMISSIONS, quadProfile);
                if (!markersOnly) {
                    long cubeProfile = ExcavatorProfiler.begin(ExcavatorProfiler.TransportSubsection.GPU_CUBE_SUBMISSIONS);
                    // Check page-level swept bounds before cube draws; exact current-position LOD remains on the
                    // GPU.
                    pass.setPipeline(largePageShader ? LARGE_CUBE_PIPELINE : CUBE_PIPELINE);
                    // Rebind explicitly when switching pipeline within a pass.
                    RenderSystem.bindDefaultUniforms(pass);
                    pass.setUniform("DynamicTransforms", transforms);
                    pass.setUniform("TransportFrame", frameBuffer);
                    pass.bindTexture("Sampler0", blockAtlas.getTextureView(), atlasSampler);
                    pass.bindTexture("Sampler1", itemAtlas.getTextureView(), atlasSampler);
                    pass.bindTexture("Sampler2", worldLightmap, atlasSampler);
                    pass.setVertexBuffer(0, cubeVertices);
                    pass.setIndexBuffer(cubeIndices, VertexFormat.IndexType.SHORT);
                    float cubeReach = billboardDist + 1.7321F * blockHalfSize;
                    double nearSq = (double) cubeReach * cubeReach;
                    for (TransportPage page : visiblePages) {
                        if (page.blockCount == 0) continue;
                        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_CUBE_PAGE_CHECKS);
                        if (!page.mightContainNearCube(camera, nearSq)) {
                            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_CUBE_PAGE_REJECTS);
                            continue;
                        }
                        pass.setUniform("TransportOwners", page.ownerPage.gpu);
                        pass.setUniform("TransportInstances", page.gpu);
                        pass.setUniform("TransportLights", page.lightGpu);
                        pass.setUniform("TransportUvRects", page.uvGpu);
                        pass.drawIndexed(0, 0, CUBE_INDEX_COUNT, page.count);
                        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_CUBE_DRAWS);
                        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_TRANSPORT_DRAWS);
                    }
                    ExcavatorProfiler.end(ExcavatorProfiler.TransportSubsection.GPU_CUBE_SUBMISSIONS, cubeProfile);
                }
            }
        } finally {
            ExcavatorProfiler.end(ExcavatorProfiler.Section.TRANSPORT_RENDER, profile);
        }
    }

    private static void initializeGeometry() {
        if (vertices != null && !vertices.isClosed()) return;
        ByteBuffer v = ByteBuffer.allocateDirect(4 * 12).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 4; i++)
            v.putFloat(i == 1 || i == 2 ? 1F : -1F)
                    .putFloat(i >= 2 ? 1F : -1F).putFloat(0F);
        v.flip();
        ByteBuffer indicesData = ByteBuffer.allocateDirect(INDEX_COUNT * 2).order(ByteOrder.nativeOrder());
        for (short index : new short[]{0, 1, 2, 0, 2, 3}) indicesData.putShort(index);
        indicesData.flip();
        ByteBuffer cubeV = ByteBuffer.allocateDirect(12 * 12).order(ByteOrder.nativeOrder());
        ByteBuffer cubeI = ByteBuffer.allocateDirect(CUBE_INDEX_COUNT * 2).order(ByteOrder.nativeOrder());
        // Three virtual faces: choose exactly one side of each opposing pair
        // in the GPU based on the camera direction and animated block rotation.
        for (int face = 0; face < 3; face++) {
            for (int corner = 0; corner < 4; corner++) {
                cubeV.putFloat(corner == 1 || corner == 2 ? 1F : -1F)
                        .putFloat(corner >= 2 ? 1F : -1F).putFloat(face);
            }
            int v0 = face * 4;
            for (int offset : new int[]{0, 1, 2, 0, 2, 3}) cubeI.putShort((short) (v0 + offset));
        }
        cubeV.flip();
        cubeI.flip();
        var device = RenderSystem.getDevice();
        cubeVertices = device.createBuffer(() -> "Excavator GPU cube face vertices", GpuBuffer.USAGE_VERTEX, cubeV);
        cubeIndices = device.createBuffer(() -> "Excavator GPU cube face indices", GpuBuffer.USAGE_INDEX, cubeI);
        vertices = device.createBuffer(() -> "Excavator GPU marker quad", GpuBuffer.USAGE_VERTEX, v);
        indices = device.createBuffer(() -> "Excavator GPU marker indices", GpuBuffer.USAGE_INDEX, indicesData);
        frameBuffer = device.createBuffer(() -> "Excavator GPU marker frame",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) FRAME_BYTES);
    }

    private static void reset(ClientLevel next) {
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_TRANSPORT_REMOVALS, activeTransports);
        ExcavatorProfiler.recordGpuTransportActive(0, 0, 0);
        for (TransportPage page : transportPages) {
            page.gpu.close();
            page.uvGpu.close();
            page.lightGpu.close();
        }
        for (OwnerPage page : ownerPages) page.gpu.close();
        transportPages.clear();
        visiblePages.clear();
        ownerPages.clear();
        owners.clear();
        regionLightCache.clear();
        activeTransports = 0;
        underTransportPressure = false;
        level = next;
        lastPruneTick = Long.MIN_VALUE;
        lastBackend = null;
        transportPageSize = PAGE_SIZE;
        if (vertices != null) vertices.close();
        if (indices != null) indices.close();
        if (cubeVertices != null) cubeVertices.close();
        if (cubeIndices != null) cubeIndices.close();
        cubeVertices = cubeIndices = null;
        if (frameBuffer != null) frameBuffer.close();
        vertices = indices = frameBuffer = null;
        if (next != null) {
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();
            anchorX = Math.floor(camera.x / 1024.0) * 1024.0;
            anchorY = Math.floor(camera.y / 1024.0) * 1024.0;
            anchorZ = Math.floor(camera.z / 1024.0) * 1024.0;
        }
    }

    private static final class Owner {
        final BlockPos pos;
        final ExcavatorBlockEntity entity;
        final boolean synthetic;
        final OwnerPage page;
        final int index;
        final Long2ObjectOpenHashMap<TransportSlot> transports = new Long2ObjectOpenHashMap<>();
        ExcavatorClientVisuals.VisualSet visuals;
        // Most recent source passed by the render extractor. In particular,
        // synthetic stress owners cannot be looked up by world position.
        ExcavatorClientVisuals.VisualSet latestVisuals;
        long resetRevision = Long.MIN_VALUE;
        long removalRevision;
        long lastAddedSequence = Long.MIN_VALUE;
        long lastTrackedTick = Long.MIN_VALUE;
        Owner(BlockPos pos, ExcavatorBlockEntity entity, OwnerPage page, int index, boolean synthetic) {
            this.pos = pos;
            this.entity = entity;
            this.synthetic = synthetic;
            this.page = page;
            this.index = index;
        }
    }

    private static final class TransportSlot {
        final TransportPage page;
        int index;
        TransportSlot(TransportPage page, int index) { this.page = page; this.index = index; }
    }

    private static final class OwnerPage {
        final long groupKey;
        OwnerPage(long groupKey) { this.groupKey = groupKey; }
        final GpuBuffer gpu = RenderSystem.getDevice().createBuffer(() -> "Excavator GPU transport owners",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) PAGE_SIZE * OWNER_BYTES);
        final ByteBuffer records = ByteBuffer.allocateDirect(PAGE_SIZE * OWNER_BYTES).order(ByteOrder.nativeOrder());
        final int[] free = new int[PAGE_SIZE];
        final ArrayList<TransportPage> pages = new ArrayList<>();
        int freeCount, next, count;
        long emptySinceTick = Long.MIN_VALUE;
        int dirtyStart = Integer.MAX_VALUE, dirtyEnd;
        int allocate() {
            count++;
            emptySinceTick = Long.MIN_VALUE;
            return freeCount > 0 ? free[--freeCount] : next++;
        }
        void release(int index) { free[freeCount++] = index; count--; }
        void dirty(int index) {
            dirtyStart = Math.min(dirtyStart, index);
            dirtyEnd = Math.max(dirtyEnd, index + 1);
        }
    }

    private static final class TransportPage {
        final OwnerPage ownerPage;
        final int capacity = transportPageSize;
        final GpuBuffer gpu = RenderSystem.getDevice().createBuffer(() -> "Excavator GPU transport instances",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) capacity * TRANSPORT_BYTES);
        final ByteBuffer records = ByteBuffer.allocateDirect(capacity * TRANSPORT_BYTES).order(ByteOrder.nativeOrder());
        final GpuBuffer uvGpu = RenderSystem.getDevice().createBuffer(() -> "Excavator GPU transport UVs",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) capacity * UV_BYTES);
        final ByteBuffer uvRecords = ByteBuffer.allocateDirect(capacity * UV_BYTES).order(ByteOrder.nativeOrder());
        final GpuBuffer lightGpu = RenderSystem.getDevice().createBuffer(() -> "Excavator GPU transport light samples",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) capacity * LIGHT_BYTES);
        final ByteBuffer lightRecords = ByteBuffer.allocateDirect(capacity * LIGHT_BYTES).order(ByteOrder.nativeOrder());
        final TransportSlot[] entries = new TransportSlot[capacity];
        int blockCount;
        float visibleMinX = Float.POSITIVE_INFINITY, visibleMinY = Float.POSITIVE_INFINITY, visibleMinZ = Float.POSITIVE_INFINITY;
        float visibleMaxX = Float.NEGATIVE_INFINITY, visibleMaxY = Float.NEGATIVE_INFINITY, visibleMaxZ = Float.NEGATIVE_INFINITY;
        void resetVisibilityBounds() {
            visibleMinX = visibleMinY = visibleMinZ = Float.POSITIVE_INFINITY;
            visibleMaxX = visibleMaxY = visibleMaxZ = Float.NEGATIVE_INFINITY;
        }
        void includeVisibilityTrajectory(Owner owner, TransportVisual visual) {
            float x = (float) (owner.pos.getX() - anchorX);
            float y = (float) (owner.pos.getY() - anchorY);
            float z = (float) (owner.pos.getZ() - anchorZ);
            float sx = x + visual.sourceX();
            float sy = y + visual.sourceY();
            float sz = z + visual.sourceZ();
            float fx = sx + visual.fieldDeltaX();
            float fy = sy + visual.liftDeltaY();
            float fz = sz + visual.fieldDeltaZ();
            float ey = fy + visual.descentDeltaY();
            // The three shader stages interpolate within these endpoints. The
            // descent stage ends at owner-local x/z = 0.5, not source x/z.
            visibleMinX = Math.min(visibleMinX, Math.min(sx, Math.min(fx, x + 0.5F)));
            visibleMaxX = Math.max(visibleMaxX, Math.max(sx, Math.max(fx, x + 0.5F)));
            visibleMinY = Math.min(visibleMinY, Math.min(sy, Math.min(fy, ey)));
            visibleMaxY = Math.max(visibleMaxY, Math.max(sy, Math.max(fy, ey)));
            visibleMinZ = Math.min(visibleMinZ, Math.min(sz, Math.min(fz, z + 0.5F)));
            visibleMaxZ = Math.max(visibleMaxZ, Math.max(sz, Math.max(fz, z + 0.5F)));
        }
        int removalsSinceBounds;
        void rebuildBoundsIfNeeded() {
            if (removalsSinceBounds < 64) return;
            removalsSinceBounds = 0;
            resetVisibilityBounds();
            resetCubeBounds();
            for (int i = 0; i < count; i++) {
                int offset = i * TRANSPORT_BYTES;
                int ownerIndex = (int) records.getFloat(offset + 60);
                int ownerOffset = ownerIndex * OWNER_BYTES;
                float x = ownerPage.records.getFloat(ownerOffset);
                float y = ownerPage.records.getFloat(ownerOffset + 4);
                float z = ownerPage.records.getFloat(ownerOffset + 8);
                float sx = x + records.getFloat(offset);
                float sy = y + records.getFloat(offset + 4);
                float sz = z + records.getFloat(offset + 8);
                float fx = sx + records.getFloat(offset + 20);
                float fy = sy + records.getFloat(offset + 16);
                float fz = sz + records.getFloat(offset + 24);
                float ey = fy + records.getFloat(offset + 28);
                float loX = Math.min(sx, Math.min(fx, x + 0.5F));
                float hiX = Math.max(sx, Math.max(fx, x + 0.5F));
                float loY = Math.min(sy, Math.min(fy, ey));
                float hiY = Math.max(sy, Math.max(fy, ey));
                float loZ = Math.min(sz, Math.min(fz, z + 0.5F));
                float hiZ = Math.max(sz, Math.max(fz, z + 0.5F));
                visibleMinX = Math.min(visibleMinX, loX);
                visibleMinY = Math.min(visibleMinY, loY);
                visibleMinZ = Math.min(visibleMinZ, loZ);
                visibleMaxX = Math.max(visibleMaxX, hiX);
                visibleMaxY = Math.max(visibleMaxY, hiY);
                visibleMaxZ = Math.max(visibleMaxZ, hiZ);
                if (uvRecords.getFloat(i * UV_BYTES) >= 0F) {
                    blockCount++;
                    minX = Math.min(minX, loX);
                    minY = Math.min(minY, loY);
                    minZ = Math.min(minZ, loZ);
                    maxX = Math.max(maxX, hiX);
                    maxY = Math.max(maxY, hiY);
                    maxZ = Math.max(maxZ, hiZ);
                }
            }
        }
        boolean mightContainWithinDistance(Vec3 camera, double squaredDistance) {
            double x = camera.x - anchorX, y = camera.y - anchorY, z = camera.z - anchorZ;
            double dx = Math.max(0D, Math.max(visibleMinX - x, x - visibleMaxX));
            double dy = Math.max(0D, Math.max(visibleMinY - y, y - visibleMaxY));
            double dz = Math.max(0D, Math.max(visibleMinZ - z, z - visibleMaxZ));
            return dx * dx + dy * dy + dz * dz <= squaredDistance;
        }
        boolean isInFrustum(net.minecraft.client.renderer.culling.Frustum frustum, double padding) {
            if (frustum == null) return true;
            if (visibleMinX == Float.POSITIVE_INFINITY) return true;
            return frustum.isVisible(new AABB(
                    anchorX + visibleMinX - padding, anchorY + visibleMinY - padding, anchorZ + visibleMinZ - padding,
                    anchorX + visibleMaxX + padding, anchorY + visibleMaxY + padding, anchorZ + visibleMaxZ + padding));
        }
        double distanceSquaredTo(Vec3 camera) {
            double x = anchorX + (visibleMinX + visibleMaxX) * 0.5 - camera.x;
            double y = anchorY + (visibleMinY + visibleMaxY) * 0.5 - camera.y;
            double z = anchorZ + (visibleMinZ + visibleMaxZ) * 0.5 - camera.z;
            return x * x + y * y + z * z;
        }
        // Swept block bounds expand at insertion only; stale oversized bounds are safe until the page empties.
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        void resetCubeBounds() {
            minX = minY = minZ = Float.POSITIVE_INFINITY;
            maxX = maxY = maxZ = Float.NEGATIVE_INFINITY;
            blockCount = 0;
        }
        void includeTrajectory(Owner owner, TransportVisual visual) {
            float x = (float) (owner.pos.getX() - anchorX);
            float y = (float) (owner.pos.getY() - anchorY);
            float z = (float) (owner.pos.getZ() - anchorZ);
            float sx = x + visual.sourceX();
            float sy = y + visual.sourceY();
            float sz = z + visual.sourceZ();
            float fx = sx + visual.fieldDeltaX();
            float fy = sy + visual.liftDeltaY();
            float fz = sz + visual.fieldDeltaZ();
            float ey = fy + visual.descentDeltaY();
            minX = Math.min(minX, Math.min(sx, Math.min(fx, x + 0.5F)));
            maxX = Math.max(maxX, Math.max(sx, Math.max(fx, x + 0.5F)));
            minY = Math.min(minY, Math.min(sy, Math.min(fy, ey)));
            maxY = Math.max(maxY, Math.max(sy, Math.max(fy, ey)));
            minZ = Math.min(minZ, Math.min(sz, Math.min(fz, z + 0.5F)));
            maxZ = Math.max(maxZ, Math.max(sz, Math.max(fz, z + 0.5F)));
        }
        boolean mightContainNearCube(Vec3 camera, double distanceSquared) {
            if (blockCount == 0) return false;
            double x = camera.x - anchorX;
            double y = camera.y - anchorY;
            double z = camera.z - anchorZ;
            double dx = Math.max(0D, Math.max(minX - x, x - maxX));
            double dy = Math.max(0D, Math.max(minY - y, y - maxY));
            double dz = Math.max(0D, Math.max(minZ - z, z - maxZ));
            return dx * dx + dy * dy + dz * dz <= distanceSquared;
        }
        int count, dirtyStart = Integer.MAX_VALUE, dirtyEnd;
        long emptySinceTick = Long.MIN_VALUE;
        final long[] dirtyBits = new long[capacity >>> 6];
        // Reused scratch: no per-frame allocations or per-transport animation work.
        final int[] rangeStarts = new int[capacity >>> 4], rangeEnds = new int[capacity >>> 4];
        TransportPage(OwnerPage ownerPage) { this.ownerPage = ownerPage; }
        void dirty(int index) {
            dirtyBits[index >>> 6] |= 1L << (index & 63);
            dirtyStart = Math.min(dirtyStart, index);
            dirtyEnd = Math.max(dirtyEnd, index + 1);
        }
        boolean isDirty(int index) {
            return (dirtyBits[index >>> 6] & (1L << (index & 63))) != 0L;
        }
        void clearDirty() {
            java.util.Arrays.fill(dirtyBits, 0L);
            dirtyStart = Integer.MAX_VALUE;
            dirtyEnd = 0;
        }
    }
}
