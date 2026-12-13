package de.balto.laserexcavator.block.renderer;

import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorArea;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

final class ExcavatorLaserRenderer {
    private static final float MEDIUM_LASER_SIDE_OFFSET = 0.056F;
    private static final float LASER_PULSE_ANGULAR_SCALE = Mth.PI * 4.0F;

    private long preparedLaserGameTime = Long.MIN_VALUE;
    private int preparedLaserPartialBits = Integer.MIN_VALUE;
    private Vec3 preparedCameraPos = Vec3.ZERO;
    private double preparedMidLaserDistanceSqr;
    private double preparedFarLaserDistanceSqr;

    void render(ExcavatorBlockEntity blockEntity, ClientLevel level, float partialTick, ExcavatorLineGeometry lines,
                ExcavatorArea displayArea, int fieldWorldY, ExcavatorClientVisuals.VisualSet visuals,
                boolean profiling) {
        if (visuals.lasers().isEmpty()) return;
        BlockPos origin = blockEntity.getBlockPos();
        long laserProfile = ExcavatorProfiler.begin(profiling, ExcavatorProfiler.Section.LASER_RENDER);
        prepareLaserFrame(level, partialTick);

        // Reuse one laser frame state, pose and line buffer per block entity.
        double laserRenderGameTime = level.getGameTime() + partialTick;
        float laserTopY = fieldWorldY - origin.getY();
        Vec3 cameraPos = preparedCameraPos;
        int fullLaserCount = 0;
        int midLaserCount = 0;
        int farLaserCount = 0;

        // Use the excavation midpoint for distant LOD before per-laser distance checks.
        double laserCenterX = (displayArea.min().getX() + displayArea.max().getX() + 1.0D) * 0.5D;
        double laserCenterZ = (displayArea.min().getZ() + displayArea.max().getZ() + 1.0D) * 0.5D;
        double centerDx = laserCenterX - cameraPos.x;
        double centerDz = laserCenterZ - cameraPos.z;
        boolean wholeExcavatorFar = centerDx * centerDx + centerDz * centerDz
                >= preparedFarLaserDistanceSqr;

        int midLaserSkippedCount = 0;
        int farLaserSkippedCount = 0;

        if (profiling) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.LASER_CENTER_FAR_FAST_PATH_TESTS);
            if (wholeExcavatorFar) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.LASER_CENTER_FAR_FAST_PATH_HITS);
            }
        }

        if (wholeExcavatorFar) {
            for (ExcavatorClientVisuals.LaserVisual laser : visuals.lasers()) {
                // FAR keeps a stable half of lasers to avoid popping as visuals change.
                if (!shouldRenderFarLaser(laser)) {
                    farLaserSkippedCount++;
                    continue;
                }
                renderFarDistanceLaser(laser, laserTopY, lines);
                farLaserCount++;
            }
        } else {
            for (ExcavatorClientVisuals.LaserVisual laser : visuals.lasers()) {
                double worldX = origin.getX() + laser.localX();
                double worldZ = origin.getZ() + laser.localZ();
                double worldMidY = origin.getY() + (laser.localBottomY() + laserTopY) * 0.5D;
                double dx = worldX - cameraPos.x;
                double dy = worldMidY - cameraPos.y;
                double dz = worldZ - cameraPos.z;
                double distanceSqr = dx * dx + dy * dy + dz * dz;

                if (distanceSqr >= preparedFarLaserDistanceSqr) {
                    if (!shouldRenderFarLaser(laser)) {
                        farLaserSkippedCount++;
                        continue;
                    }
                    renderFarDistanceLaser(laser, laserTopY, lines);
                    farLaserCount++;
                } else if (distanceSqr >= preparedMidLaserDistanceSqr) {
                    if (!shouldRenderMidLaser(laser)) {
                        midLaserSkippedCount++;
                        continue;
                    }
                    renderMidDistanceLaser(
                            laser, laserRenderGameTime, laserTopY, origin, cameraPos, lines
                    );
                    midLaserCount++;
                } else {
                    renderLaser(
                            laser, laserRenderGameTime, laserTopY, lines
                    );
                    fullLaserCount++;
                }
            }
        }
        if (profiling) {
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.LASERS_FULL_RENDERED, fullLaserCount);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.LASERS_MID_RENDERED, midLaserCount);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.LASERS_FAR_RENDERED, farLaserCount);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.LASERS_MID_DENSITY_SKIPPED, midLaserSkippedCount);
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.LASERS_FAR_DENSITY_SKIPPED, farLaserSkippedCount);
        }
        ExcavatorProfiler.end(ExcavatorProfiler.Section.LASER_RENDER, laserProfile);
    }

    private void prepareLaserFrame(ClientLevel level, float partialTick) {
        long gameTime = level.getGameTime();
        int partialBits = Float.floatToRawIntBits(partialTick);
        if (preparedLaserGameTime == gameTime && preparedLaserPartialBits == partialBits) return;
        preparedLaserGameTime = gameTime;
        preparedLaserPartialBits = partialBits;
        preparedCameraPos = Minecraft.getInstance().gameRenderer.getMainCamera().position();
        double midLaserDistance = LaserExcavatorClientConfig.LASER_MID_LOD_DISTANCE.get();
        double farLaserDistance = Math.max(midLaserDistance, LaserExcavatorClientConfig.LASER_FAR_LOD_DISTANCE.get());
        preparedMidLaserDistanceSqr = midLaserDistance * midLaserDistance;
        preparedFarLaserDistanceSqr = farLaserDistance * farLaserDistance;
    }

    /** Hash source coordinates and start time for stable per-laser LOD thinning. */
    private static int laserDensityHash(ExcavatorClientVisuals.LaserVisual laser) {
        long h = laser.startGameTime();
        h ^= (long) Float.floatToRawIntBits(laser.localX()) * 0x9E3779B97F4A7C15L;
        h ^= (long) Float.floatToRawIntBits(laser.localZ()) * 0xC2B2AE3D27D4EB4FL;
        h ^= (long) Float.floatToRawIntBits(laser.localBottomY()) * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        return (int) h;
    }

    private static boolean shouldRenderMidLaser(ExcavatorClientVisuals.LaserVisual laser) {
        return Math.floorMod(laserDensityHash(laser), 3) != 0;
    }

    private static boolean shouldRenderFarLaser(ExcavatorClientVisuals.LaserVisual laser) {
        return (laserDensityHash(laser) & 1) == 0;
    }

    private void renderLaser(
            ExcavatorClientVisuals.LaserVisual laser,
            double renderGameTime,
            float topY,
            ExcavatorLineGeometry lines
    ) {
        float x = laser.localX();
        float z = laser.localZ();
        float bottomY = laser.localBottomY();

        float progress = Mth.clamp(
                (float) (renderGameTime - laser.startGameTime()) * laser.invDurationTicks(),
                0.0F,
                1.0F
        );

        float pulse = 0.5F + 0.5F * Mth.sin(progress * LASER_PULSE_ANGULAR_SCALE);
        float outerRadius = 0.038F + 0.010F * pulse;

        int outerGreen = Mth.clamp((int) ((0.82F + 0.12F * pulse) * 255.0F), 0, 255);

        // Keep opaque outer cyan lines visible against the force field.
        lines.lineY(x - outerRadius, bottomY, topY, z - outerRadius, 94, outerGreen, 255, 255);
        lines.lineY(x + outerRadius, bottomY, topY, z - outerRadius, 94, outerGreen, 255, 255);
        lines.lineY(x + outerRadius, bottomY, topY, z + outerRadius, 94, outerGreen, 255, 255);
        lines.lineY(x - outerRadius, bottomY, topY, z + outerRadius, 94, outerGreen, 255, 255);

        // A single white core line avoids three redundant full-length lines.
        lines.lineY(x, bottomY - 0.02F, topY + 0.02F, z, 224, 255, 255, 255);
    }

    /** MID LOD draws three camera-facing lines (cyan/core/cyan) using full-beam colors. */
    private static void renderMidDistanceLaser(
            ExcavatorClientVisuals.LaserVisual laser,
            double renderGameTime,
            float topY,
            BlockPos origin,
            Vec3 cameraPos,
            ExcavatorLineGeometry lines
    ) {
        float x = laser.localX();
        float z = laser.localZ();
        float bottomY = laser.localBottomY();

        double worldX = origin.getX() + x;
        double worldZ = origin.getZ() + z;
        double toLaserX = worldX - cameraPos.x;
        double toLaserZ = worldZ - cameraPos.z;
        double horizontalLength = Math.sqrt(toLaserX * toLaserX + toLaserZ * toLaserZ);

        float rightX;
        float rightZ;
        if (horizontalLength > 1.0E-5D) {
            rightX = (float) (-toLaserZ / horizontalLength);
            rightZ = (float) (toLaserX / horizontalLength);
        } else {
            rightX = 1.0F;
            rightZ = 0.0F;
        }

        float progress = Mth.clamp(
                (float) (renderGameTime - laser.startGameTime()) * laser.invDurationTicks(),
                0.0F,
                1.0F
        );
        float pulse = 0.5F + 0.5F * Mth.sin(progress * LASER_PULSE_ANGULAR_SCALE);
        int coronaGreen = Mth.clamp((int) ((0.75F + 0.15F * pulse) * 255.0F), 0, 255);

        float offsetX = rightX * MEDIUM_LASER_SIDE_OFFSET;
        float offsetZ = rightZ * MEDIUM_LASER_SIDE_OFFSET;
        int opaqueSideGreen = Math.max(178, coronaGreen * 4 / 5);

        lines.lineY(x - offsetX, bottomY, topY, z - offsetZ, 78, opaqueSideGreen, 228, 255);
        lines.lineY(x + offsetX, bottomY, topY, z + offsetZ, 78, opaqueSideGreen, 228, 255);
        lines.lineY(x, bottomY - 0.02F, topY + 0.02F, z, 224, 255, 255, 255);
    }

    /** FAR LOD draws one vertical core line using the full-beam core color. */
    private static void renderFarDistanceLaser(
            ExcavatorClientVisuals.LaserVisual laser,
            float topY,
            ExcavatorLineGeometry lines
    ) {
        lines.lineY(
                laser.localX(),
                laser.localBottomY() - 0.02F,
                topY + 0.02F,
                laser.localZ(),
                224, 255, 255, 255
        );
    }
}
