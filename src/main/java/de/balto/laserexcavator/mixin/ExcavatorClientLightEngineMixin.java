package de.balto.laserexcavator.mixin;

import de.balto.laserexcavator.client.ExcavatorLightDebugContext;
import de.balto.laserexcavator.client.ExcavatorClientBlockUpdates;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.BlockUpdateDebugMode;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only loaded on physical clients. NEVER cancels server/integrated-server lighting. */
@Mixin(LevelLightEngine.class)
public abstract class ExcavatorClientLightEngineMixin {
    @Unique private long laserexcavator$lightRunStart;

    @Inject(method = "checkBlock", at = @At("HEAD"), cancellable = true)
    private void laserexcavator$checkExcavatorBlockLight(BlockPos pos, CallbackInfo ci) {
        BlockUpdateDebugMode mode = ExcavatorLightDebugContext.scopeMode();
        if (mode == null) return;
        if (mode == BlockUpdateDebugMode.NO_LIGHT) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_BLOCK_LIGHT_CHECKS_SUPPRESSED);
            ci.cancel();
        } else if (mode != BlockUpdateDebugMode.DIRECT_LIGHT
                && ExcavatorLightDebugContext.isRowSweepCheck(pos)
                && ExcavatorClientBlockUpdates.captureRowLightingCheck(pos)) {
            // Only row-sweep removals are delayed; unrelated updates retain vanilla behavior.
            ci.cancel();
        } else {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_BLOCK_LIGHT_CHECKS);
        }
    }

    @Inject(method = "updateSectionStatus(Lnet/minecraft/core/SectionPos;Z)V", at = @At("HEAD"), cancellable = true)
    private void laserexcavator$checkExcavatorSectionLight(SectionPos pos, boolean empty, CallbackInfo ci) {
        BlockUpdateDebugMode mode = ExcavatorLightDebugContext.scopeMode();
        if (mode == null) return;
        if (mode == BlockUpdateDebugMode.NO_LIGHT) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_LIGHT_SECTION_STATUS_SUPPRESSED);
            ci.cancel();
        } else {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_LIGHT_SECTION_STATUS);
        }
    }

    @Inject(method = "runLightUpdates", at = @At("HEAD"))
    private void laserexcavator$beginClientLightRun(CallbackInfoReturnable<Integer> cir) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null
                || minecraft.level.getChunkSource().getLightEngine() != (Object) this
                || !ExcavatorProfiler.isEnabled()) {
            laserexcavator$lightRunStart = 0L;
            return;
        }
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_LIGHT_ENGINE_RUNS);
        if (((LevelLightEngine) (Object) this).hasLightWork()) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_LIGHT_ENGINE_PENDING_BEFORE);
        }
        laserexcavator$lightRunStart = ExcavatorProfiler.begin(ExcavatorProfiler.Section.CLIENT_LIGHT_PROPAGATION);
    }

    @Inject(method = "runLightUpdates", at = @At("RETURN"))
    private void laserexcavator$endClientLightRun(CallbackInfoReturnable<Integer> cir) {
        long start = laserexcavator$lightRunStart;
        laserexcavator$lightRunStart = 0L;
        if (start == 0L) return;
        ExcavatorProfiler.end(ExcavatorProfiler.Section.CLIENT_LIGHT_PROPAGATION, start);
        Integer units = cir.getReturnValue();
        if (units != null && units > 0) {
            ExcavatorProfiler.add(ExcavatorProfiler.Counter.CLIENT_LIGHT_ENGINE_WORK_UNITS, units);
        }
    }
}
