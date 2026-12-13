package de.balto.laserexcavator;

import de.balto.laserexcavator.block.blockentities.ModBlockEntities;
import de.balto.laserexcavator.block.renderer.ExcavatorRenderer;
import de.balto.laserexcavator.block.renderer.ExcavatorGpuForceFieldRenderer;
import de.balto.laserexcavator.block.renderer.ExcavatorGpuLaserRenderer;
import de.balto.laserexcavator.block.renderer.ExcavatorGpuTransportRenderer;
import de.balto.laserexcavator.block.renderer.ExcavatorTransportRenderer;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.config.LaserExcavatorConfig;
import de.balto.laserexcavator.client.renderer.ExcavatorForceFieldManager;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.event.config.ModConfigEvent;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import de.balto.laserexcavator.screen.ExcavatorScreen;
import de.balto.laserexcavator.screen.ModMenuTypes;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = LaserExcavator.MODID, dist = Dist.CLIENT)
public final class LaserExcavatorClient {
    public LaserExcavatorClient(IEventBus modBus, ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        container.registerConfig(ModConfig.Type.CLIENT, LaserExcavatorClientConfig.SPEC, "laserexcavator-client.toml");
        modBus.addListener(LaserExcavatorClient::registerScreens);
        modBus.addListener(LaserExcavatorClient::registerRenderers);
        modBus.addListener(LaserExcavatorClient::onServerConfigReloaded);
        NeoForge.EVENT_BUS.addListener(LaserExcavatorClient::renderExcavatorTransportMarkers);
        NeoForge.EVENT_BUS.addListener(ExcavatorGpuTransportRenderer::captureFrustum);
        NeoForge.EVENT_BUS.addListener(LaserExcavatorClient::cleanupGpuFields);
    }

    /** Config reload callbacks can execute off-thread: refresh BE stores on the client thread. */
    private static void onServerConfigReloaded(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() != LaserExcavatorConfig.SPEC) return;
        Minecraft.getInstance().execute(ExcavatorForceFieldManager::refreshLoadedForConfigChange);
    }

    public static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(ModMenuTypes.EXCAVATOR_MENU.get(), ExcavatorScreen::new);
    }

    public static void renderExcavatorTransportMarkers(RenderLevelStageEvent.AfterOpaqueFeatures event) {
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.CLIENT_FRAMES);
        ExcavatorGpuForceFieldRenderer.flush(event);
        ExcavatorGpuLaserRenderer.flush(event);
        ExcavatorGpuTransportRenderer.flush(event);
        if (LaserExcavatorClientConfig.isGpuBackend())
            ExcavatorTransportRenderer.clearMarkers();
        else ExcavatorTransportRenderer.flushMarkers(event);
    }

    public static void cleanupGpuFields(ClientTickEvent.Post event) {
        ExcavatorGpuForceFieldRenderer.cleanupDisconnected();
        ExcavatorGpuLaserRenderer.cleanupDisconnected();
        ExcavatorGpuTransportRenderer.cleanupDisconnected();
    }

    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(
                ModBlockEntities.EXCAVATOR.get(),
                ExcavatorRenderer::new
        );
    }
}
