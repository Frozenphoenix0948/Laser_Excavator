package de.balto.laserexcavator.client.renderer;

import de.balto.laserexcavator.block.excavator.ExcavatorArea;
import de.balto.laserexcavator.block.excavator.ExcavatorScanState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

public final class ExcavatorForceFieldStore {
    private ExcavatorArea area;
    private ExcavatorScanState scanState;
    private AABB bounds;
    private int forceFieldY = Integer.MIN_VALUE;
    private boolean energized;
    private float minX, maxX, minZ, maxZ, fieldY, bottomY;

    void update(ExcavatorArea nextArea, ExcavatorScanState nextState, BlockPos origin, int nextFieldY) {
        if (bounds == null || forceFieldY != nextFieldY || !area.min().equals(nextArea.min()) || !area.max().equals(nextArea.max())) {
            double minX = Math.min(nextArea.min().getX(), origin.getX());
            double minY = Math.min(nextArea.min().getY(), origin.getY());
            double minZ = Math.min(nextArea.min().getZ(), origin.getZ());
            double maxX = Math.max(nextArea.max().getX() + 1.0D, origin.getX() + 1.0D);
            double maxZ = Math.max(nextArea.max().getZ() + 1.0D, origin.getZ() + 1.0D);
            double maxY = Math.max(origin.getY() + 1.0D, nextFieldY + 1.0D);
            bounds = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
            this.minX = nextArea.min().getX() - origin.getX();
            this.maxX = nextArea.max().getX() - origin.getX() + 1.0F;
            this.minZ = nextArea.min().getZ() - origin.getZ();
            this.maxZ = nextArea.max().getZ() - origin.getZ() + 1.0F;
            fieldY = nextFieldY - origin.getY();
            bottomY = nextArea.min().getY() - origin.getY();
        }
        area = nextArea;
        scanState = nextState;
        forceFieldY = nextFieldY;
    }

    public static ExcavatorForceFieldStore preview(ExcavatorArea area, ExcavatorScanState state, BlockPos origin, int fieldY, boolean energized) {
        ExcavatorForceFieldStore store = new ExcavatorForceFieldStore();
        store.update(area, state, origin, fieldY);
        store.setEnergized(energized);
        return store;
    }

    void setEnergized(boolean energized) {
        this.energized = energized;
    }

    public ExcavatorArea area() { return area; }
    public ExcavatorScanState scanState() { return scanState; }
    public AABB bounds() { return bounds; }
    public int forceFieldY() { return forceFieldY; }
    public boolean energized() { return energized; }
    public float minX() { return minX; }
    public float maxX() { return maxX; }
    public float minZ() { return minZ; }
    public float maxZ() { return maxZ; }
    public float fieldY() { return fieldY; }
    public float bottomY() { return bottomY; }
}
