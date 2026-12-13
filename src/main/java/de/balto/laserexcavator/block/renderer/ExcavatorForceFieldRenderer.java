package de.balto.laserexcavator.block.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorArea;
import de.balto.laserexcavator.block.excavator.ExcavatorBlock;
import de.balto.laserexcavator.block.excavator.ExcavatorScanState;
import de.balto.laserexcavator.client.renderer.ExcavatorForceFieldStore;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Map;

final class ExcavatorForceFieldRenderer {
    private static final double FORCE_FIELD_FULL_GEOMETRY_DISTANCE_SQR = 80.0D * 80.0D;
    private static final double FORCE_FIELD_MID_GEOMETRY_DISTANCE_SQR = 160.0D * 160.0D;

    private enum ForceFieldLod {FULL, MID, FAR}

    private record GridKey(int width, int length, int spacing) {}
    private record GridTemplate(int[] xOffsets, int[] zOffsets) {}
    private static final int MAX_GRID_TEMPLATES = 64;
    private final Map<GridKey, GridTemplate> gridTemplates = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<GridKey, GridTemplate> eldest) {
            return size() > MAX_GRID_TEMPLATES;
        }
    };

    private long preparedForceFieldGameTime = Long.MIN_VALUE;
    private int preparedForceFieldPartialBits = Integer.MIN_VALUE;
    private Vec3 preparedCameraPos = Vec3.ZERO;
    private float preparedSweepAnimation;
    private float preparedPillarOuterRadius;
    private float preparedPillarCoreRadius;
    private float preparedPillarNodeRadius;
    private int preparedGridSpacing = 1;
    private final float[] preparedOuterCorners = new float[8];
    private final float[] preparedCoreCorners = new float[8];

    ExcavatorLineGeometry render(
            ExcavatorBlockEntity blockEntity,
            Level level,
            float partialTick,
            PoseStack.Pose pose,
            VertexConsumer opaqueLines,
            ExcavatorArea area,
            ExcavatorScanState state,
            int fieldWorldY,
            boolean energized,
            boolean profiling
    ) {
        long setupProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.LEGACY_SETUP);
        ExcavatorForceFieldStore store = blockEntity.getClientForceFieldStore();
        float minX = store.minX(), maxX = store.maxX(), minZ = store.minZ(), maxZ = store.maxZ();
        float fieldY = store.fieldY(), bottomY = store.bottomY();

        int forceFieldColor = forceFieldColor(state);
        int outlineRed = (forceFieldColor >>> 16) & 0xFF;
        int outlineGreen = (forceFieldColor >>> 8) & 0xFF;
        int outlineBlue = forceFieldColor & 0xFF;

        ExcavatorLineGeometry lines = new ExcavatorLineGeometry(pose, opaqueLines);
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_SETUP, setupProfile);
        long outlineProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.LEGACY_OUTLINE);

        lines.lineX(minX, maxX, fieldY, minZ, outlineRed, outlineGreen, outlineBlue, 255);
        lines.lineX(minX, maxX, fieldY, maxZ, outlineRed, outlineGreen, outlineBlue, 255);
        lines.lineZ(minX, fieldY, minZ, maxZ, outlineRed, outlineGreen, outlineBlue, 255);
        lines.lineZ(maxX, fieldY, minZ, maxZ, outlineRed, outlineGreen, outlineBlue, 255);

        if (!energized) {
            lines.lineY(minX, bottomY, fieldY, minZ, outlineRed, outlineGreen, outlineBlue, 255);
            lines.lineY(maxX, bottomY, fieldY, minZ, outlineRed, outlineGreen, outlineBlue, 255);
            lines.lineY(minX, bottomY, fieldY, maxZ, outlineRed, outlineGreen, outlineBlue, 255);
            lines.lineY(maxX, bottomY, fieldY, maxZ, outlineRed, outlineGreen, outlineBlue, 255);
            ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_OUTLINE, outlineProfile);
            if (profiling) ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELD_LEGACY_INACTIVE);
            return lines;
        }

        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_OUTLINE, outlineProfile);
        long lodProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.LEGACY_LOD);
        prepareForceFieldFrame(level, partialTick);

        double fieldDistanceSqr = distanceToForceFieldSqr(area, fieldWorldY);
        ForceFieldLod lod = selectForceFieldLod(fieldDistanceSqr);
        if (profiling) {
            switch (lod) {
                case FULL -> ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELDS_FULL_GEOMETRY);
                case MID -> ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELDS_MID_GEOMETRY);
                case FAR -> ExcavatorProfiler.increment(ExcavatorProfiler.Counter.FORCE_FIELDS_FAR_GEOMETRY);
            }
        }

        int gridSpacing = switch (lod) {
            case FULL -> preparedGridSpacing;
            case MID -> preparedGridSpacing * 2;
            case FAR -> preparedGridSpacing * 4;
        };

        // The color differs based on LOD, further away grids are darker to be less visible
        int gridRed = switch (lod) {
            case FULL -> 68;
            case MID -> 52;
            case FAR -> 42;
        };
        int gridGreen = switch (lod) {
            case FULL -> 188;
            case MID -> 154;
            case FAR -> 132;
        };
        int gridBlue = switch (lod) {
            case FULL -> 232;
            case MID -> 201;
            case FAR -> 176;
        };

        int width = area.max().getX() - area.min().getX() + 1;
        int length = area.max().getZ() - area.min().getZ() + 1;

        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_LOD, lodProfile);

        long gridProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.LEGACY_GRID);

        GridTemplate grid = gridTemplate(width, length, gridSpacing);
        for (int xOffset : grid.xOffsets()) {
            lines.lineZ(minX + xOffset, fieldY, minZ, maxZ, gridRed, gridGreen, gridBlue, 255);
        }
        for (int zOffset : grid.zOffsets()) {
            lines.lineX(minX, maxX, fieldY, minZ + zOffset, gridRed, gridGreen, gridBlue, 255);
        }
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_GRID, gridProfile);

        if (profiling) {
            int gridLineCount = grid.xOffsets().length + grid.zOffsets().length;
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.FORCE_FIELD_LEGACY_GRID_LINES, gridLineCount);
        }

        long sweepProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.LEGACY_SWEEP);
        renderSweep(blockEntity, lines, minX, maxX, minZ, maxZ, fieldY, lod);
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_SWEEP, sweepProfile);

        long pillarProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.LEGACY_PILLARS);
        renderCornerPillars(lines, minX, maxX, minZ, maxZ, bottomY, fieldY, lod);
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_PILLARS, pillarProfile);

        long emitterProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.ForceFieldSubsection.LEGACY_EMITTER);
        renderEmitterBeam(lines, fieldY, lod);
        ExcavatorProfiler.end(ExcavatorProfiler.ForceFieldSubsection.LEGACY_EMITTER, emitterProfile);

        return lines;
    }

    private static int forceFieldColor(ExcavatorScanState state) {
        return switch (state) {
            case IDLE -> 0x40F2FF;
            case SCANNING -> 0xFFB840;
            case READY, COMPLETE -> 0x59FF80;
            case EXCAVATING -> 0x33D9FF;
            case STORAGE_FULL -> 0xFF4D40;
        };
    }

    private void prepareForceFieldFrame(Level level, float partialTick) {
        long gameTime = level.getGameTime();
        int partialBits = Float.floatToRawIntBits(partialTick);
        if (preparedForceFieldGameTime == gameTime && preparedForceFieldPartialBits == partialBits) {
            return;
        }

        preparedForceFieldGameTime = gameTime;
        preparedForceFieldPartialBits = partialBits;
        preparedCameraPos = Minecraft.getInstance().gameRenderer.getMainCamera().position();

        float renderTime = gameTime + partialTick;
        preparedSweepAnimation = (renderTime % 80.0F) / 80.0F;
        float pulse = 0.5F + 0.5F * Mth.sin(renderTime * 0.12F);
        preparedPillarOuterRadius = LaserExcavatorClientConfig.PILLAR_OUTER_RADIUS.get().floatValue() + 0.025F * pulse;
        preparedPillarCoreRadius = LaserExcavatorClientConfig.PILLAR_CORE_RADIUS.get().floatValue() + 0.010F * pulse;
        preparedPillarNodeRadius = 0.16F + 0.035F * pulse;
        preparedGridSpacing = Math.max(1, LaserExcavatorClientConfig.FORCE_FIELD_GRID_SPACING.get());
        writeSquareCornerOffsets(preparedOuterCorners, preparedPillarOuterRadius);
        writeSquareCornerOffsets(preparedCoreCorners, preparedPillarCoreRadius);
    }

    private static void writeSquareCornerOffsets(float[] result, float radius) {
        result[0] = -radius; result[1] = -radius;
        result[2] =  radius; result[3] = -radius;
        result[4] =  radius; result[5] =  radius;
        result[6] = -radius; result[7] =  radius;
    }

    private GridTemplate gridTemplate(int width, int length, int spacing) {
        GridKey key = new GridKey(width, length, spacing);
        GridTemplate cached = gridTemplates.get(key);
        if (cached != null) return cached;

        int[] xOffsets = new int[Math.max(0, (width - 1) / spacing)];
        int[] zOffsets = new int[Math.max(0, (length - 1) / spacing)];

        for (int index = 0, offset = spacing; index < xOffsets.length; index++, offset += spacing)
            xOffsets[index] = offset;

        for (int index = 0, offset = spacing; index < zOffsets.length; index++, offset += spacing)
            zOffsets[index] = offset;

        GridTemplate template = new GridTemplate(xOffsets, zOffsets);
        gridTemplates.put(key, template);
        return template;
    }

    private static ForceFieldLod selectForceFieldLod(double distanceSqr) {
        if (distanceSqr < FORCE_FIELD_FULL_GEOMETRY_DISTANCE_SQR) return ForceFieldLod.FULL;
        if (distanceSqr < FORCE_FIELD_MID_GEOMETRY_DISTANCE_SQR) return ForceFieldLod.MID;
        return ForceFieldLod.FAR;
    }

    private double distanceToForceFieldSqr(ExcavatorArea area, int forceFieldY) {
        double nearestX = Mth.clamp(preparedCameraPos.x, area.min().getX(), area.max().getX() + 1.0D);
        double nearestY = Mth.clamp(preparedCameraPos.y, Math.min(area.min().getY(), forceFieldY), Math.max(area.min().getY(), forceFieldY));
        double nearestZ = Mth.clamp(preparedCameraPos.z, area.min().getZ(), area.max().getZ() + 1.0D);
        double dx = preparedCameraPos.x - nearestX;
        double dy = preparedCameraPos.y - nearestY;
        double dz = preparedCameraPos.z - nearestZ;
        return dx * dx + dy * dy + dz * dz;
    }

    private void renderSweep(
            ExcavatorBlockEntity blockEntity,
            ExcavatorLineGeometry lines,
            float minX,
            float maxX,
            float minZ,
            float maxZ,
            float fieldY,
            ForceFieldLod lod
    ) {
        BlockState state = blockEntity.getBlockState();
        Direction facing = state.hasProperty(ExcavatorBlock.FACING) ? state.getValue(ExcavatorBlock.FACING) : Direction.NORTH;
        float progress = facing.getAxisDirection() == Direction.AxisDirection.NEGATIVE ? 1.0F - preparedSweepAnimation : preparedSweepAnimation;

        final float sweepHalfWidth = 0.035F;
        if (facing.getAxis() == Direction.Axis.Z)
        {
            float z = minZ + (maxZ - minZ) * progress;
            lines.lineX(minX, maxX, fieldY, z, 194, 242, 248, 255);
            if (lod == ForceFieldLod.FULL) {
                lines.lineX(minX, maxX, fieldY, z - sweepHalfWidth, 112, 224, 250, 255);
                lines.lineX(minX, maxX, fieldY, z + sweepHalfWidth, 112, 224, 250, 255);
            }
        }
        else
        {
            float x = minX + (maxX - minX) * progress;
            lines.lineZ(x, fieldY, minZ, maxZ, 194, 242, 248, 255);
            if (lod == ForceFieldLod.FULL) {
                lines.lineZ(x - sweepHalfWidth, fieldY, minZ, maxZ, 112, 224, 250, 255);
                lines.lineZ(x + sweepHalfWidth, fieldY, minZ, maxZ, 112, 224, 250, 255);
            }
        }
    }

    private void renderCornerPillars(
            ExcavatorLineGeometry lines,
            float minX,
            float maxX,
            float minZ,
            float maxZ,
            float bottomY,
            float fieldY,
            ForceFieldLod lod
    ) {
        renderCornerPillar(lines, minX, minZ, bottomY, fieldY, lod);
        renderCornerPillar(lines, maxX, minZ, bottomY, fieldY, lod);
        renderCornerPillar(lines, minX, maxZ, bottomY, fieldY, lod);
        renderCornerPillar(lines, maxX, maxZ, bottomY, fieldY, lod);
    }

    private void renderCornerPillar(
            ExcavatorLineGeometry lines,
            float x,
            float z,
            float bottomY,
            float fieldY,
            ForceFieldLod lod
    ) {
        if (lod == ForceFieldLod.FAR) {
            lines.lineY(x, bottomY, fieldY, z, 220, 255, 255, 255);
            return;
        }

        for (int i = 0; i < preparedOuterCorners.length; i += 2) {
            lines.lineY(x + preparedOuterCorners[i], bottomY, fieldY, z + preparedOuterCorners[i + 1], 72, 200, 255, 255);
        }

        if (lod == ForceFieldLod.MID) {
            lines.lineY(x, bottomY, fieldY, z, 220, 255, 255, 255);
            return;
        }

        for (int i = 0; i < preparedCoreCorners.length; i += 2) {
            lines.lineY(x + preparedCoreCorners[i], bottomY, fieldY, z + preparedCoreCorners[i + 1], 220, 255, 255, 255);
        }
    }

    private static void renderEmitterBeam(
            ExcavatorLineGeometry lines,
            float fieldY,
            ForceFieldLod lod
    ) {
        if (lod != ForceFieldLod.FULL) {
            lines.lineY(0.5F, 1.0F, fieldY, 0.5F, 166, 230, 238, 255);
            return;
        }

        final float min = 0.47F;
        final float max = 0.53F;
        lines.lineY(min, 1.0F, fieldY, min, 134, 240, 255, 255);
        lines.lineY(max, 1.0F, fieldY, min, 134, 240, 255, 255);
        lines.lineY(max, 1.0F, fieldY, max, 134, 240, 255, 255);
        lines.lineY(min, 1.0F, fieldY, max, 134, 240, 255, 255);
    }
}
