package de.balto.laserexcavator.dev.stress.client;

import de.balto.laserexcavator.LaserExcavator;
import de.balto.laserexcavator.block.renderer.ExcavatorTransportStressHarness;
import de.balto.laserexcavator.commands.ExcavatorRenderDebugCommands;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Automatically registered only when src/dev/java participates in the build. */
@EventBusSubscriber(modid = LaserExcavator.MODID, value = Dist.CLIENT)
public final class ExcavatorStressClientHooks {
    private ExcavatorStressClientHooks() {}

    @SubscribeEvent
    public static void registerCommands(RegisterClientCommandsEvent event) {
        ExcavatorRenderDebugCommands.register(event);
        ExcavatorTransportStressCommands.register(event);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        ExcavatorTransportStressHarness.onClientTick(event);
    }

    // The harness adds synthetic events to the normal rendering buffers, so it must run
    // ahead of LaserExcavatorClient's buffer flush (which uses default priority).
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void beforeRenderFlush(RenderLevelStageEvent.AfterOpaqueFeatures event) {
        ExcavatorTransportStressHarness.render(event);
    }
}
