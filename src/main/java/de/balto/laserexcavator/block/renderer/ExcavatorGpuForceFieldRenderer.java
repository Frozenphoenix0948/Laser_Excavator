package de.balto.laserexcavator.block.renderer;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorArea;
import de.balto.laserexcavator.block.excavator.ExcavatorBlock;
import de.balto.laserexcavator.client.renderer.ExcavatorForceFieldStore;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.OptionalDouble;
import java.util.OptionalInt;

public final class ExcavatorGpuForceFieldRenderer {
    private static final int RECORD_BYTES = 48;
    private static final int PAGE_SIZE = 256;
    private static final int BASE_SEGMENTS = 47;
    private static final int FRAME_BYTES = 96;
    // Retain records at low load; large populations trigger aged removal, while off-screen records are not drawn.
    private static final int SLOT_PRESSURE_START = 768; // 3 full 256-slot pages
    private static final int SLOT_PRESSURE_STOP = 512;  // hysteresis: 2 pages
    private static final int MAX_TIMED_SLOT_REMOVALS_PER_TICK = 16;
    private static final long INVISIBLE_SLOT_KEEP_TICKS = 200;
    private static final long EMPTY_PAGE_KEEP_TICKS = 20; // pressure only
    private static final int MAX_EMPTY_PAGES = 4;

    private static final Vector4f WHITE = new Vector4f(1F, 1F, 1F, 1F);
    private static final Vector3f ZERO = new Vector3f();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final ArrayList<Page> pages = new ArrayList<>();
    private static final ByteBuffer FRAME = ByteBuffer.allocateDirect(FRAME_BYTES).order(ByteOrder.nativeOrder());
    private static final Long2ObjectOpenHashMap<Slot> slots = new Long2ObjectOpenHashMap<>();

    private static int gridCapacity, requiredGridCapacity;
    private static long lastPruneTick = Long.MIN_VALUE;
    private static boolean underSlotPressure;
    private static float partialTick;
    private static double anchorX, anchorY, anchorZ;

    private static ClientLevel level;
    private static GpuBuffer vertices, indices, frameBuffer;

    private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/gpu_force_fields"))
            .withVertexShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/force_field_gpu"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/force_field_gpu"))
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.DEBUG_LINES)
            .withUniform("FieldFrame", UniformType.UNIFORM_BUFFER)
            .withUniform("FieldInstances", UniformType.UNIFORM_BUFFER)
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();

    private static int profiledTracksSinceFlush;

    private ExcavatorGpuForceFieldRenderer() {}

    public static void track(ExcavatorBlockEntity blockEntity, ExcavatorForceFieldStore state, ClientLevel clientLevel, float partial) {
        boolean profiling = ExcavatorProfiler.isEnabled();
        long trackProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.GPU_TRACK);
        if (level != clientLevel) reset(clientLevel);
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();

        // Reanchor and reset GPU pages when the player gets too far away to avoid large coordinate offsets.
        if (Math.abs(camera.x - anchorX) > 2048 || Math.abs(camera.y - anchorY) > 2048 || Math.abs(camera.z - anchorZ) > 2048)
            reset(clientLevel);
        if (profiling) {
            profiledTracksSinceFlush++;
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_TRACKED);
        }
        partialTick = partial;
        BlockPos origin = blockEntity.getBlockPos();
        ExcavatorArea area = state.area();

        requiredGridCapacity = Math.max(requiredGridCapacity, Math.max(area.max().getX() - area.min().getX(), area.max().getZ() - area.min().getZ()));

        long key = origin.asLong();
        Slot slot = slots.get(key);
        if (slot != null && slot.entity != blockEntity) {
            remove(slot);
            slot = null;
        }
        if (slot == null) {
            Page page = availablePage();
            slot = new Slot(origin, blockEntity, page, page.count++);
            page.entries[slot.index] = slot;
            page.dirty(slot.index); // A recycled slot may still contain old GPU data.
            slots.put(key, slot);
        }
        slot.seen = true;
        slot.lastSeenTick = clientLevel.getGameTime();
        makeVisible(slot);
        BlockState blockState = blockEntity.getBlockState();
        Direction facing = blockState.hasProperty(ExcavatorBlock.FACING) ? blockState.getValue(ExcavatorBlock.FACING) : Direction.NORTH;
        ByteBuffer data = slot.page.records;
        int offset = slot.index * RECORD_BYTES;
        boolean changed = false;
        changed |= putIfChanged(data, offset, (float) (area.min().getX() - anchorX));
        changed |= putIfChanged(data, offset + 4, (float) (area.min().getY() - anchorY));
        changed |= putIfChanged(data, offset + 8, (float) (area.min().getZ() - anchorZ));
        changed |= putIfChanged(data, offset + 12, state.scanState().id());
        changed |= putIfChanged(data, offset + 16, (float) (area.max().getX() + 1.0 - anchorX));
        changed |= putIfChanged(data, offset + 20, (float) (state.forceFieldY() - anchorY));
        changed |= putIfChanged(data, offset + 24, (float) (area.max().getZ() + 1.0 - anchorZ));
        changed |= putIfChanged(data, offset + 28, state.energized() ? 1F : 0F);
        changed |= putIfChanged(data, offset + 32, (float) (origin.getX() + 0.5 - anchorX));
        changed |= putIfChanged(data, offset + 36, (float) (origin.getY() - anchorY));
        changed |= putIfChanged(data, offset + 40, (float) (origin.getZ() + 0.5 - anchorZ));
        float facingCode = facing.getAxis() == Direction.Axis.Z ? 2F : 0F;
        if (facing.getAxisDirection() == Direction.AxisDirection.NEGATIVE) facingCode += 1F;
        changed |= putIfChanged(data, offset + 44, facingCode);
        if (changed) {
            slot.page.dirty(slot.index);
            if (profiling) ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_CHANGED);
        }
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_TRACK, trackProfile);
    }

    private static boolean putIfChanged(ByteBuffer data, int offset, float value) {
        int bits = Float.floatToRawIntBits(value);
        if (data.getInt(offset) == bits) return false;
        data.putInt(offset, bits);
        return true;
    }

    public static void cleanupDisconnected() {
        if (level != null && Minecraft.getInstance().level != level) reset(null);
    }

    public static void flush(RenderLevelStageEvent.AfterOpaqueFeatures event) {
        if (!LaserExcavatorClientConfig.isGpuBackend() || LaserExcavatorClientConfig.isAllRenderingDisabled()) {
            if (level != null) reset(null);
            ExcavatorProfiler.recordGpuForceFieldActiveInstances(0);
            return;
        }
        if (level == null) return;
        if (Minecraft.getInstance().level != level) {
            reset(null);
            return;
        }

        boolean profiling = ExcavatorProfiler.isEnabled();
        long profile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.Section.FORCE_FIELD_RENDER);
        long pruneProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.GPU_PRUNE);
        long tick = level.getGameTime();
        if (tick != lastPruneTick) {
            lastPruneTick = tick;
            if (slots.size() >= SLOT_PRESSURE_START) underSlotPressure = true;
            else if (slots.size() <= SLOT_PRESSURE_STOP) underSlotPressure = false;
            int timedRemovals = 0;
            Iterator<Slot> iterator = slots.values().iterator();
            while (iterator.hasNext()) {
                Slot slot = iterator.next();
                // Unloaded or replaced fields are invalidated immediately, regardless of cleanup budgets.
                boolean invalid = !level.hasChunkAt(slot.pos) || slot.entity.isRemoved()
                        || level.getBlockEntity(slot.pos) != slot.entity;
                boolean stale = underSlotPressure
                        && timedRemovals < MAX_TIMED_SLOT_REMOVALS_PER_TICK
                        && tick - slot.lastSeenTick > INVISIBLE_SLOT_KEEP_TICKS;
                if (invalid || stale) {
                    removeFromPage(slot);
                    iterator.remove();
                    if (stale && !invalid) {
                        timedRemovals++;
                        if (slots.size() <= SLOT_PRESSURE_STOP)
                            underSlotPressure = false;
                    }
                }
            }
        }
        // Compact visible records into a page prefix; retain hidden records without drawing them.
        int visibleInstances = 0;
        for (Page page : pages) {
            int index = 0;
            while (index < page.visibleCount) {
                Slot slot = page.entries[index];
                if (slot.seen) {
                    slot.seen = false;
                    index++;
                } else makeInvisible(slot);
            }
            visibleInstances += page.visibleCount;
            if (page.count != 0) page.emptySinceTick = Long.MIN_VALUE;
        }
        // Empty buffers survive a short visibility transition for reuse.
        int keptEmptyPages = 0;
        Iterator<Page> pageIterator = pages.iterator();
        while (pageIterator.hasNext()) {
            Page page = pageIterator.next();
            if (page.count != 0) continue;
            if (page.emptySinceTick == Long.MIN_VALUE) page.emptySinceTick = tick;
            if (keptEmptyPages < MAX_EMPTY_PAGES
                    && (!underSlotPressure || tick - page.emptySinceTick < EMPTY_PAGE_KEEP_TICKS)) {
                keptEmptyPages++;
                continue;
            }
            page.gpu.close();
            pageIterator.remove();
        }
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_PRUNE, pruneProfile);

        ExcavatorProfiler.recordGpuForceFieldActiveInstances(visibleInstances);

        // Keep a small record cache when fields leave view; fully reset on world or backend changes.
        if (visibleInstances == 0) {
            profiledTracksSinceFlush = 0;
            ExcavatorProfiler.end(ExcavatorProfiler.Section.FORCE_FIELD_RENDER, profile);
            return;
        }
        if (profiling) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_FLUSHES);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_ACTIVE_RECORD_SAMPLES, visibleInstances);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_NOT_TRACKED_SAMPLES,
                    Math.max(0, slots.size() - visibleInstances));
        }

        profiledTracksSinceFlush = 0;

        long templateProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.GPU_TEMPLATE);
        initializeGeometry();
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_TEMPLATE, templateProfile);

        if (profiling) ExcavatorProfiler.recordMax(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_MAX_GRID_CAPACITY, gridCapacity);
        long frameProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.GPU_FRAME);
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        FRAME.clear();
        event.getPoseStack().last().pose().get(0, FRAME);
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();
        double time = tick + (double) partialTick;
        float pulse = 0.5F + 0.5F * (float) Math.sin(time * 0.12);
        float sweepProgress = (float) (((tick % 80L) + (double) partialTick) / 80.0);
        FRAME.position(64);
        FRAME.putFloat((float) (anchorX - camera.x));
        FRAME.putFloat((float) (anchorY - camera.y));
        FRAME.putFloat((float) (anchorZ - camera.z));
        FRAME.putFloat(sweepProgress);
        FRAME.putFloat(LaserExcavatorClientConfig.PILLAR_OUTER_RADIUS.get().floatValue() + 0.025F * pulse);
        FRAME.putFloat(LaserExcavatorClientConfig.PILLAR_CORE_RADIUS.get().floatValue() + 0.010F * pulse);
        FRAME.putFloat(Math.max(1, LaserExcavatorClientConfig.FORCE_FIELD_GRID_SPACING.get()));
        FRAME.putFloat(gridCapacity);
        FRAME.flip();
        encoder.writeToBuffer(frameBuffer.slice(), FRAME);
        if (profiling) ExcavatorProfiler.add(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_FRAME_UPLOAD_BYTES, FRAME_BYTES);
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_FRAME, frameProfile);

        long uploadProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.GPU_RECORD_UPLOAD);
        for (Page page : pages) {
            if (page.visibleCount == 0 || page.dirtyEnd <= page.dirtyStart) continue;
            int visibleDirtyEnd = Math.min(page.dirtyEnd, page.visibleCount);
            if (page.dirtyStart >= visibleDirtyEnd) continue;
            int start = page.dirtyStart * RECORD_BYTES;
            int length = (visibleDirtyEnd - page.dirtyStart) * RECORD_BYTES;
            ByteBuffer data = page.records.duplicate().order(ByteOrder.nativeOrder());
            data.position(start).limit(start + length);
            encoder.writeToBuffer(page.gpu.slice(start, length), data);
            if (profiling) {
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_FORCE_FIELD_RECORD_UPLOADS, length / RECORD_BYTES);
                ExcavatorProfiler.add(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_RECORD_UPLOAD_BYTES, length);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_DIRTY_PAGES);
            }
            page.dirtyStart = Integer.MAX_VALUE;
            page.dirtyEnd = 0;
        }
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_RECORD_UPLOAD, uploadProfile);

        long passProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.GPU_PASS_SETUP);
        var target = Minecraft.getInstance().getMainRenderTarget();
        var color = RenderSystem.outputColorTextureOverride != null ? RenderSystem.outputColorTextureOverride : target.getColorTextureView();
        var depth = RenderSystem.outputDepthTextureOverride != null ? RenderSystem.outputDepthTextureOverride : target.getDepthTextureView();
        var dynamicTransforms = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrix(), WHITE, ZERO, IDENTITY);
        try (var pass = encoder.createRenderPass(() -> "Laser Excavator GPU force fields", color, OptionalInt.empty(), depth, OptionalDouble.empty())) {
            pass.setPipeline(PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", dynamicTransforms);
            pass.setUniform("FieldFrame", frameBuffer);
            pass.setVertexBuffer(0, vertices);
            pass.setIndexBuffer(indices, VertexFormat.IndexType.SHORT);
            ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_PASS_SETUP, passProfile);
            long drawProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.GPU_DRAW);
            // Only the visible prefix of each page is submitted; cached off-screen slots are not drawn.
            for (Page page : pages) {
                if (page.visibleCount == 0) continue;
                pass.setUniform("FieldInstances", page.gpu);
                pass.drawIndexed(0, 0, (BASE_SEGMENTS + gridCapacity * 2) * 2, page.visibleCount);
                if (profiling) {
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_FORCE_FIELD_DRAW_SUBMISSIONS);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_DRAW_INSTANCES, page.visibleCount);
                    ExcavatorProfiler.add(ExcavatorProfiler.Counter.FORCE_FIELD_GPU_DRAW_VERTICES, (long) (BASE_SEGMENTS + gridCapacity * 2) * 2 * page.visibleCount);
                }
            }
            ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.GPU_DRAW, drawProfile);
        }
        ExcavatorProfiler.end(ExcavatorProfiler.Section.FORCE_FIELD_RENDER, profile);
    }

    private static Page availablePage() {
        for (Page page : pages) if (page.count < PAGE_SIZE) return page;
        Page page = new Page();
        pages.add(page);
        return page;
    }

    private static void remove(Slot slot) {
        slots.remove(slot.pos.asLong());
        removeFromPage(slot);
    }

    private static void swapEntries(Page page, int a, int b) {
        if (a == b) return;
        Slot first = page.entries[a];
        Slot second = page.entries[b];
        int aOffset = a * RECORD_BYTES, bOffset = b * RECORD_BYTES;
        for (int i = 0; i < RECORD_BYTES; i += 4) {
            int tmp = page.records.getInt(aOffset + i);
            page.records.putInt(aOffset + i, page.records.getInt(bOffset + i));
            page.records.putInt(bOffset + i, tmp);
        }
        page.entries[a] = second;
        page.entries[b] = first;
        first.index = b;
        second.index = a;
        page.dirty(a);
        page.dirty(b);
    }

    private static void makeVisible(Slot slot) {
        Page page = slot.page;
        if (slot.index < page.visibleCount) return;
        swapEntries(page, slot.index, page.visibleCount);
        page.visibleCount++;
    }

    private static void makeInvisible(Slot slot) {
        Page page = slot.page;
        if (slot.index >= page.visibleCount) return;
        int lastVisible = --page.visibleCount;
        swapEntries(page, slot.index, lastVisible);
        slot.seen = false;
    }

    private static void removeFromPage(Slot slot) {
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_FORCE_FIELD_RECORD_REMOVALS);
        Page page = slot.page;
        // Remove from the visible partition before compacting live records; update both swapped indices.
        makeInvisible(slot);
        int last = --page.count;
        swapEntries(page, slot.index, last);
        page.entries[last] = null;
        if (page.count == 0) page.visibleCount = 0;
    }

    // Resize template buffers only when requiredGridCapacity exceeds capacity. Geometry is generated by the
    // shader, so one template serves all excavators.
    private static void initializeGeometry() {
        int requested = Math.max(16, requiredGridCapacity);
        if (vertices != null && !vertices.isClosed() && gridCapacity >= requested) return;
        if (vertices != null) vertices.close();
        if (indices != null) indices.close();
        gridCapacity = Math.max(requested, gridCapacity * 2);
        int vertexCount = (BASE_SEGMENTS + gridCapacity * 2) * 2;
        ByteBuffer v = ByteBuffer.allocateDirect(vertexCount * 12).order(ByteOrder.nativeOrder());
        ByteBuffer i = ByteBuffer.allocateDirect(vertexCount * 2).order(ByteOrder.nativeOrder());
        for (int at = 0; at < vertexCount; at++) {
            v.putFloat(at / 2).putFloat(at & 1).putFloat(0F);
            i.putShort((short) at);
        }
        v.flip();
        i.flip();
        var device = RenderSystem.getDevice();
        vertices = device.createBuffer(() -> "Excavator force-field template", GpuBuffer.USAGE_VERTEX, v);
        indices = device.createBuffer(() -> "Excavator force-field indices", GpuBuffer.USAGE_INDEX, i);
        if (frameBuffer == null || frameBuffer.isClosed())
            frameBuffer = device.createBuffer(() -> "Excavator force-field frame", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) FRAME_BYTES);
    }

    private static void reset(ClientLevel nextLevel) {
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_FORCE_FIELD_RECORD_REMOVALS, slots.size());
        ExcavatorProfiler.recordGpuForceFieldActiveInstances(0);
        for (Page page : pages) page.gpu.close();
        pages.clear();
        slots.clear();
        level = nextLevel;
        requiredGridCapacity = 0;
        gridCapacity = 0;
        lastPruneTick = Long.MIN_VALUE;
        underSlotPressure = false;
        profiledTracksSinceFlush = 0;
        if (vertices != null) vertices.close();
        if (indices != null) indices.close();
        if (frameBuffer != null) frameBuffer.close();
        vertices = indices = frameBuffer = null;
        if (nextLevel != null) {
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();
            anchorX = Math.floor(camera.x / 1024.0) * 1024.0;
            anchorY = Math.floor(camera.y / 1024.0) * 1024.0;
            anchorZ = Math.floor(camera.z / 1024.0) * 1024.0;
        }
    }

    private static final class Slot {
        final BlockPos pos;
        final ExcavatorBlockEntity entity;
        final Page page;
        int index;
        boolean seen;
        long lastSeenTick = Long.MIN_VALUE;
        Slot(BlockPos pos, ExcavatorBlockEntity entity, Page page, int index) {
            this.pos = pos;
            this.entity = entity;
            this.page = page;
            this.index = index;
        }
    }

    private static final class Page {
        final GpuBuffer gpu = RenderSystem.getDevice().createBuffer(() -> "Excavator force-field instances", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) PAGE_SIZE * RECORD_BYTES);
        final ByteBuffer records = ByteBuffer.allocateDirect(PAGE_SIZE * RECORD_BYTES).order(ByteOrder.nativeOrder());
        final Slot[] entries = new Slot[PAGE_SIZE];
        int count, visibleCount;
        long emptySinceTick = Long.MIN_VALUE;
        int dirtyStart = Integer.MAX_VALUE;
        int dirtyEnd;
        void dirty(int index) {
            dirtyStart = Math.min(dirtyStart, index);
            dirtyEnd = Math.max(dirtyEnd, index + 1);
        }
    }
}

