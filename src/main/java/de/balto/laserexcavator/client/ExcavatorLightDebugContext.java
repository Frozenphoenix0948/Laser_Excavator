package de.balto.laserexcavator.client;

import de.balto.laserexcavator.config.LaserExcavatorClientConfig.BlockUpdateDebugMode;

/** ThreadLocal scope for applying client excavator AIR packets; integrated server runs on another thread. */
public final class ExcavatorLightDebugContext {
    private static final ThreadLocal<LightScope> BLOCK_SYNC_SCOPE = new ThreadLocal<>();

    private ExcavatorLightDebugContext() {}

    private static final class LightScope {
        final BlockUpdateDebugMode mode;
        long targetPosition;
        boolean rowSweep;

        LightScope(BlockUpdateDebugMode mode) { this.mode = mode; }
    }

    public static void enter(BlockUpdateDebugMode mode) {
        BLOCK_SYNC_SCOPE.set(new LightScope(mode));
    }

    public static void exit() {
        BLOCK_SYNC_SCOPE.remove();
    }

    /** Set per removal; only a matching light-engine check can be queued as row lighting. */
    public static void setRowSweepTarget(net.minecraft.core.BlockPos pos, boolean rowSweep) {
        LightScope scope = BLOCK_SYNC_SCOPE.get();
        if (scope == null) return;
        scope.rowSweep = rowSweep;
        scope.targetPosition = pos.asLong();
    }

    public static boolean isRowSweepCheck(net.minecraft.core.BlockPos pos) {
        LightScope scope = BLOCK_SYNC_SCOPE.get();
        return scope != null && scope.rowSweep && scope.targetPosition == pos.asLong();
    }

    /** null means the caller is unrelated to excavator block synchronization. */
    public static BlockUpdateDebugMode scopeMode() {
        LightScope scope = BLOCK_SYNC_SCOPE.get();
        return scope == null ? null : scope.mode;
    }
}
