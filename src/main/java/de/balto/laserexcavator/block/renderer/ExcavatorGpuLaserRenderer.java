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
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.LaserVisual;
import de.balto.laserexcavator.client.renderer.ExcavatorForceFieldStore;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.RenderBackend;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.renderer.RenderPipelines;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/** Renders the lasers. */
public final class ExcavatorGpuLaserRenderer {
    private static final int PAGE_SIZE = 256;
    private static final int OWNER_BYTES = 32;
    private static final int LASER_BYTES = 32;
    private static final int FRAME_BYTES = 96;
    private static final int SEGMENTS = 5;
    private static final float TIME_PERIOD = 65536F;
    private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("laserexcavator", "pipeline/gpu_lasers"))
            .withVertexShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/laser_gpu"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("laserexcavator", "core/laser_gpu"))
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.DEBUG_LINES)
            .withUniform("LaserFrame", UniformType.UNIFORM_BUFFER)
            .withUniform("LaserOwners", UniformType.UNIFORM_BUFFER)
            .withUniform("LaserInstances", UniformType.UNIFORM_BUFFER)
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withCull(false)
            .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, true))
            .build();
    private static final Vector4f WHITE = new Vector4f(1F, 1F, 1F, 1F);
    private static final Vector3f ZERO = new Vector3f();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final ByteBuffer FRAME = ByteBuffer.allocateDirect(FRAME_BYTES).order(ByteOrder.nativeOrder());
    private static final Long2ObjectOpenHashMap<Owner> owners = new Long2ObjectOpenHashMap<>();
    private static final ArrayList<OwnerPage> ownerPages = new ArrayList<>();
    private static final ArrayList<LaserPage> laserPages = new ArrayList<>();
    private static ClientLevel level;
    private static double anchorX, anchorY, anchorZ;
    private static GpuBuffer vertices, indices, frameBuffer;
    private static float partialTick;
    private static long lastPruneTick = Long.MIN_VALUE;

    private ExcavatorGpuLaserRenderer() {}

    public static void track(ExcavatorBlockEntity entity, ExcavatorForceFieldStore forceField,
                             ExcavatorClientVisuals.VisualSet visuals, ClientLevel clientLevel, float partial) {
        if (level != clientLevel) reset(clientLevel);
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();
        if (Math.abs(camera.x - anchorX) > 2048 || Math.abs(camera.y - anchorY) > 2048 || Math.abs(camera.z - anchorZ) > 2048)
            reset(clientLevel);
        partialTick = partial;
        BlockPos pos = entity.getBlockPos();
        Owner owner = owners.get(pos.asLong());
        if (owner != null && owner.entity != entity) {
            removeOwner(owner);
            owner = null;
        }
        if (owner == null) {
            OwnerPage page = availableOwnerPage();
            int index = page.allocate();
            owner = new Owner(pos, entity, page, index);
            owners.put(pos.asLong(), owner);
        }
        updateOwner(owner, forceField.forceFieldY());
        synchronize(owner, visuals);
    }

    private static void updateOwner(Owner owner, int topY) {
        ByteBuffer data = owner.page.records;
        int offset = owner.index * OWNER_BYTES;
        boolean changed = false;
        changed |= write(data, offset, (float) (topY - anchorY));
        changed |= write(data, offset + 4, 94F / 255F);
        changed |= write(data, offset + 8, 1F);
        changed |= write(data, offset + 12, 224F / 255F);
        changed |= write(data, offset + 16, 1F);
        changed |= write(data, offset + 20, 78F / 255F);
        changed |= write(data, offset + 24, 228F / 255F);
        changed |= write(data, offset + 28, 0.056F);
        if (changed) owner.page.dirty(owner.index);
    }

    private static boolean write(ByteBuffer data, int offset, float value) {
        int bits = Float.floatToRawIntBits(value);
        if (data.getInt(offset) == bits) return false;
        data.putInt(offset, bits);
        return true;
    }

    private static void synchronize(Owner owner, ExcavatorClientVisuals.VisualSet visuals) {
        if (owner.visuals == visuals && owner.syncedRevision == visuals.laserRevision()) return;
        owner.visuals = visuals;
        owner.syncedRevision = visuals.laserRevision();
        long token = ++owner.syncToken;
        for (LaserVisual laser : visuals.lasers()) {
            LaserKey key = new LaserKey(Float.floatToRawIntBits(laser.localX()),
                    Float.floatToRawIntBits(laser.localBottomY()), Float.floatToRawIntBits(laser.localZ()));
            LaserSlot slot = owner.lasers.get(key);
            if (slot == null) {
                LaserPage page = availableLaserPage(owner.page);
                slot = new LaserSlot(page, page.count++);
                page.entries[slot.index] = slot;
                owner.lasers.put(key, slot);
            }
            slot.seenToken = token;
            int offset = slot.index * LASER_BYTES;
            ByteBuffer data = slot.page.records;
            boolean changed = false;
            changed |= write(data, offset, (float) (owner.pos.getX() + laser.localX() - anchorX));
            changed |= write(data, offset + 4, (float) (owner.pos.getY() + laser.localBottomY() - anchorY));
            changed |= write(data, offset + 8, (float) (owner.pos.getZ() + laser.localZ() - anchorZ));
            changed |= write(data, offset + 12, Math.floorMod(laser.startGameTime(), (long) TIME_PERIOD));
            changed |= write(data, offset + 16, laser.invDurationTicks());
            changed |= write(data, offset + 20, owner.index);
            changed |= write(data, offset + 24, densityFlags(laser));
            changed |= write(data, offset + 28, 0F);
            if (changed) slot.page.dirty(slot.index);
        }
        Iterator<Map.Entry<LaserKey, LaserSlot>> iterator = owner.lasers.entrySet().iterator();
        while (iterator.hasNext()) {
            LaserSlot slot = iterator.next().getValue();
            if (slot.seenToken != token) {
                removeLaser(slot);
                iterator.remove();
            }
        }
    }

    private static int densityFlags(LaserVisual laser) {
        long hash = laser.startGameTime();
        hash ^= (long) Float.floatToRawIntBits(laser.localX()) * 0x9E3779B97F4A7C15L;
        hash ^= (long) Float.floatToRawIntBits(laser.localZ()) * 0xC2B2AE3D27D4EB4FL;
        hash ^= (long) Float.floatToRawIntBits(laser.localBottomY()) * 0x165667B19E3779F9L;
        hash ^= hash >>> 33;
        hash *= 0xff51afd7ed558ccdL;
        hash ^= hash >>> 33;
        int h = (int) hash;
        return (Math.floorMod(h, 3) != 0 ? 1 : 0) | ((h & 1) == 0 ? 2 : 0);
    }

    private static OwnerPage availableOwnerPage() {
        for (OwnerPage page : ownerPages) if (page.count < PAGE_SIZE) return page;
        OwnerPage page = new OwnerPage();
        ownerPages.add(page);
        return page;
    }

    private static LaserPage availableLaserPage(OwnerPage ownerPage) {
        for (LaserPage page : laserPages) if (page.ownerPage == ownerPage && page.count < PAGE_SIZE) return page;
        LaserPage page = new LaserPage(ownerPage);
        laserPages.add(page);
        return page;
    }

    private static void removeLaser(LaserSlot slot) {
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_LASER_REMOVALS);
        LaserPage page = slot.page;
        int end = --page.count;
        if (slot.index != end) {
            LaserSlot moved = page.entries[end];
            int target = slot.index * LASER_BYTES;
            int source = end * LASER_BYTES;
            for (int i = 0; i < LASER_BYTES; i += 4)
                page.records.putInt(target + i, page.records.getInt(source + i));
            page.entries[slot.index] = moved;
            moved.index = slot.index;
            page.dirty(slot.index);
        }
        page.entries[end] = null;
    }

    private static void removeOwner(Owner owner) {
        owners.remove(owner.pos.asLong());
        for (LaserSlot laser : owner.lasers.values()) removeLaser(laser);
        owner.lasers.clear();
        OwnerPage page = owner.page;
        page.release(owner.index);
    }

    public static void cleanupDisconnected() {
        if (level != null && Minecraft.getInstance().level != level) reset(null);
    }

    public static void flush(RenderLevelStageEvent.AfterOpaqueFeatures event) {
        if (LaserExcavatorClientConfig.activeRenderBackend() != RenderBackend.GPU
                || LaserExcavatorClientConfig.isAllRenderingDisabled()
                || !LaserExcavatorClientConfig.LASERS_ENABLED.get()) {
            if (level != null) reset(null);
            ExcavatorProfiler.recordGpuLaserActive(0, 0);
            return;
        }
        if (level == null) return;
        if (Minecraft.getInstance().level != level) {
            reset(null);
            return;
        }
        long tick = level.getGameTime();
        if (lastPruneTick != tick) {
            lastPruneTick = tick;
            for (Owner owner : new ArrayList<>(owners.values())) {
                if (!level.hasChunkAt(owner.pos) || owner.entity.isRemoved() || level.getBlockEntity(owner.pos) != owner.entity)
                    removeOwner(owner);
                else synchronize(owner, ExcavatorClientVisuals.get(level, owner.pos));
            }
            Iterator<LaserPage> laserIterator = laserPages.iterator();
            while (laserIterator.hasNext()) {
                LaserPage page = laserIterator.next();
                if (page.count == 0) {
                    page.gpu.close();
                    laserIterator.remove();
                }
            }
            Iterator<OwnerPage> ownerIterator = ownerPages.iterator();
            while (ownerIterator.hasNext()) {
                OwnerPage page = ownerIterator.next();
                if (page.count == 0) {
                    page.gpu.close();
                    ownerIterator.remove();
                }
            }
        }
        int activeLasers = 0;
        for (LaserPage page : laserPages) activeLasers += page.count;
        ExcavatorProfiler.recordGpuLaserActive(owners.size(), activeLasers);
        if (owners.isEmpty()) {
            reset(null);
            return;
        }
        if (activeLasers == 0) return;
        long profile = ExcavatorProfiler.begin(ExcavatorProfiler.isEnabled(), ExcavatorProfiler.Section.LASER_RENDER);
        initializeGeometry();
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        FRAME.clear();
        event.getPoseStack().last().pose().get(0, FRAME);
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();
        FRAME.position(64);
        FRAME.putFloat((float) (anchorX - camera.x));
        FRAME.putFloat((float) (anchorY - camera.y));
        FRAME.putFloat((float) (anchorZ - camera.z));
        FRAME.putFloat(Math.floorMod(tick, (long) TIME_PERIOD) + partialTick);
        double mid = LaserExcavatorClientConfig.LASER_MID_LOD_DISTANCE.get();
        double far = Math.max(mid, LaserExcavatorClientConfig.LASER_FAR_LOD_DISTANCE.get());
        FRAME.putFloat((float) (mid * mid));
        FRAME.putFloat((float) (far * far));
        FRAME.putFloat(TIME_PERIOD);
        FRAME.putFloat(0F);
        FRAME.flip();
        encoder.writeToBuffer(frameBuffer.slice(), FRAME);
        for (OwnerPage page : ownerPages) {
            if (page.dirtyEnd <= page.dirtyStart) continue;
            int start = page.dirtyStart * OWNER_BYTES;
            int length = (page.dirtyEnd - page.dirtyStart) * OWNER_BYTES;
            ByteBuffer data = page.records.duplicate().order(ByteOrder.nativeOrder());
            data.position(start).limit(start + length);
            encoder.writeToBuffer(page.gpu.slice(start, length), data);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_LASER_OWNER_UPLOADS, length / OWNER_BYTES);
            page.dirtyStart = Integer.MAX_VALUE;
            page.dirtyEnd = 0;
        }
        for (LaserPage page : laserPages) {
            if (page.count == 0 || page.dirtyEnd <= page.dirtyStart) continue;
            int start = page.dirtyStart * LASER_BYTES;
            int length = (page.dirtyEnd - page.dirtyStart) * LASER_BYTES;
            ByteBuffer data = page.records.duplicate().order(ByteOrder.nativeOrder());
            data.position(start).limit(start + length);
            encoder.writeToBuffer(page.gpu.slice(start, length), data);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_LASER_UPLOADS, length / LASER_BYTES);
            page.dirtyStart = Integer.MAX_VALUE;
            page.dirtyEnd = 0;
        }
        var target = Minecraft.getInstance().getMainRenderTarget();
        var color = RenderSystem.outputColorTextureOverride != null ? RenderSystem.outputColorTextureOverride : target.getColorTextureView();
        var depth = RenderSystem.outputDepthTextureOverride != null ? RenderSystem.outputDepthTextureOverride : target.getDepthTextureView();
        var transform = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrix(), WHITE, ZERO, IDENTITY);
        try (var pass = encoder.createRenderPass(() -> "Laser Excavator GPU lasers", color, OptionalInt.empty(), depth, OptionalDouble.empty())) {
            pass.setPipeline(PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transform);
            pass.setUniform("LaserFrame", frameBuffer);
            pass.setVertexBuffer(0, vertices);
            pass.setIndexBuffer(indices, VertexFormat.IndexType.SHORT);
            for (LaserPage page : laserPages) {
                if (page.count == 0) continue;
                pass.setUniform("LaserOwners", page.ownerPage.gpu);
                pass.setUniform("LaserInstances", page.gpu);
                pass.drawIndexed(0, 0, SEGMENTS * 2, page.count);
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.GPU_LASER_DRAWS);
            }
        }
        ExcavatorProfiler.end(ExcavatorProfiler.Section.LASER_RENDER, profile);
    }

    private static void initializeGeometry() {
        if (vertices != null && !vertices.isClosed()) return;
        ByteBuffer v = ByteBuffer.allocateDirect(SEGMENTS * 2 * 12).order(ByteOrder.nativeOrder());
        ByteBuffer i = ByteBuffer.allocateDirect(SEGMENTS * 2 * 2).order(ByteOrder.nativeOrder());
        for (int index = 0; index < SEGMENTS * 2; index++) {
            v.putFloat(index / 2).putFloat(index & 1).putFloat(0F);
            i.putShort((short) index);
        }
        v.flip();
        i.flip();
        var device = RenderSystem.getDevice();
        vertices = device.createBuffer(() -> "Excavator GPU laser template", GpuBuffer.USAGE_VERTEX, v);
        indices = device.createBuffer(() -> "Excavator GPU laser indices", GpuBuffer.USAGE_INDEX, i);
        frameBuffer = device.createBuffer(() -> "Excavator GPU laser frame",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) FRAME_BYTES);
    }

    private static void reset(ClientLevel next) {
        ExcavatorProfiler.add(ExcavatorProfiler.Counter.GPU_LASER_REMOVALS,
                laserPages.stream().mapToInt(page -> page.count).sum());
        ExcavatorProfiler.recordGpuLaserActive(0, 0);
        for (LaserPage page : laserPages) page.gpu.close();
        for (OwnerPage page : ownerPages) page.gpu.close();
        laserPages.clear();
        ownerPages.clear();
        owners.clear();
        level = next;
        lastPruneTick = Long.MIN_VALUE;
        if (vertices != null) vertices.close();
        if (indices != null) indices.close();
        if (frameBuffer != null) frameBuffer.close();
        vertices = indices = frameBuffer = null;
        if (next != null) {
            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().position();
            anchorX = Math.floor(camera.x / 1024.0) * 1024.0;
            anchorY = Math.floor(camera.y / 1024.0) * 1024.0;
            anchorZ = Math.floor(camera.z / 1024.0) * 1024.0;
        }
    }

    private record LaserKey(int x, int y, int z) {}

    private static final class Owner {
        final BlockPos pos;
        final ExcavatorBlockEntity entity;
        final OwnerPage page;
        final int index;
        final Map<LaserKey, LaserSlot> lasers = new HashMap<>();
        ExcavatorClientVisuals.VisualSet visuals;
        long syncedRevision = Long.MIN_VALUE;
        long syncToken;
        Owner(BlockPos pos, ExcavatorBlockEntity entity, OwnerPage page, int index) {
            this.pos = pos;
            this.entity = entity;
            this.page = page;
            this.index = index;
        }
    }

    private static final class LaserSlot {
        final LaserPage page;
        int index;
        long seenToken;
        LaserSlot(LaserPage page, int index) {
            this.page = page;
            this.index = index;
        }
    }

    private static final class OwnerPage {
        final GpuBuffer gpu = RenderSystem.getDevice().createBuffer(() -> "Excavator GPU laser owners",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) PAGE_SIZE * OWNER_BYTES);
        final ByteBuffer records = ByteBuffer.allocateDirect(PAGE_SIZE * OWNER_BYTES).order(ByteOrder.nativeOrder());
        final int[] free = new int[PAGE_SIZE];
        int freeCount, next, count;
        int dirtyStart = Integer.MAX_VALUE, dirtyEnd;
        int allocate() {
            count++;
            return freeCount > 0 ? free[--freeCount] : next++;
        }
        void release(int index) {
            free[freeCount++] = index;
            count--;
        }
        void dirty(int index) {
            dirtyStart = Math.min(dirtyStart, index);
            dirtyEnd = Math.max(dirtyEnd, index + 1);
        }
    }

    private static final class LaserPage {
        final OwnerPage ownerPage;
        final GpuBuffer gpu = RenderSystem.getDevice().createBuffer(() -> "Excavator GPU laser instances",
                GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, (long) PAGE_SIZE * LASER_BYTES);
        final ByteBuffer records = ByteBuffer.allocateDirect(PAGE_SIZE * LASER_BYTES).order(ByteOrder.nativeOrder());
        final LaserSlot[] entries = new LaserSlot[PAGE_SIZE];
        int count, dirtyStart = Integer.MAX_VALUE, dirtyEnd;
        LaserPage(OwnerPage ownerPage) { this.ownerPage = ownerPage; }
        void dirty(int index) {
            dirtyStart = Math.min(dirtyStart, index);
            dirtyEnd = Math.max(dirtyEnd, index + 1);
        }
    }
}
