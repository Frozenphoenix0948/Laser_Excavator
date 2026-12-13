package de.balto.laserexcavator.screen;

import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.RenderPreset;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.RenderBackend;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import static de.balto.laserexcavator.screen.ExcavatorUiStyle.*;

public final class ExcavatorRenderSettingsScreen extends Screen {
    private static final RenderPreset[] PRESETS = {RenderPreset.MINIMAL, RenderPreset.REDUCED, RenderPreset.NORMAL, RenderPreset.ENHANCED, RenderPreset.MAXIMUM};
    private final Screen parent;
    private int panelW, left, top, gpuLeft, gpuRight;

    public ExcavatorRenderSettingsScreen(Screen parent) {
        super(Component.literal("Excavator Rendering"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelW = Math.min(width - 24, 390);
        left = (width - panelW) / 2;
        top = Math.max(12, height / 2 - 86);
        int gap = 4, buttonW = (panelW - 24 - gap * 4) / 5, x = left + 12, y = top + 48;
        for (int i = 0; i < PRESETS.length; i++) {
            RenderPreset preset = PRESETS[i];
            addRenderableWidget(ExcavatorStyledButton.text(x + i * (buttonW + gap), y, buttonW, 20,
                    Component.literal(preset.label()), b -> {
                        LaserExcavatorClientConfig.applyRenderPreset(preset);
                        LaserExcavatorClientConfig.saveRendering();
                    }, () -> LaserExcavatorClientConfig.renderPreset() == preset));
        }
        int by = top + 132;
        addRenderableWidget(ExcavatorStyledButton.text(left + 12, by, 92, 20, Component.literal("Advanced..."), b -> minecraft.setScreen(new ExcavatorRenderAdvancedScreen(this))));
        int backendLeft = left + 108, backendWidth = panelW - 188, backendGap = 4;
        int backendButtonW = (backendWidth - backendGap) / 2;
        addRenderableWidget(ExcavatorStyledButton.text(backendLeft, by, backendButtonW, 20,
                Component.literal("Legacy"), b -> selectBackend(RenderBackend.LEGACY),
                () -> LaserExcavatorClientConfig.activeRenderBackend() == RenderBackend.LEGACY));
        gpuLeft = backendLeft + backendButtonW + backendGap;
        gpuRight = gpuLeft + backendButtonW;
        var gpuButton = addRenderableWidget(ExcavatorStyledButton.text(gpuLeft, by,
                backendButtonW, 20, Component.literal("GPU"), b -> selectBackend(RenderBackend.GPU),
                () -> LaserExcavatorClientConfig.activeRenderBackend() == RenderBackend.GPU));
        gpuButton.active = LaserExcavatorClientConfig.isRenderBackendAvailable(RenderBackend.GPU);
        addRenderableWidget(ExcavatorStyledButton.text(left + panelW - 76, by, 64, 20, Component.literal("Done"), b -> onClose()));
    }

    private void selectBackend(RenderBackend backend) {
        LaserExcavatorClientConfig.setRenderBackend(backend);
        LaserExcavatorClientConfig.saveRendering();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {}

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int bottom = top + 164;
        graphics.fill(0, 0, width, height, 0x33000000);
        drawPanel(graphics, left, top, left + panelW, bottom, 1, SCREEN_BG);
        graphics.fill(left + 1, top + 1, left + panelW - 1, top + 25, PANEL_HEADER);
        graphics.fill(left + 9, top + 78, left + panelW - 9, top + 122, PANEL_INNER);
        graphics.centeredText(font, title, width / 2, top + 8, TEXT);
        graphics.centeredText(font, "Client-side visual settings", width / 2, top + 30, MUTED);
        RenderPreset preset = LaserExcavatorClientConfig.renderPreset();
        graphics.centeredText(font, preset == RenderPreset.CUSTOM ? "Custom" : preset.label(), width / 2, top + 87, preset == RenderPreset.CUSTOM ? GOLD : ACCENT);
        graphics.centeredText(font, switch (preset) {
            case MINIMAL -> "Renders transports only as dots - best performance for large setups";
            case REDUCED -> "Reduces transport detail and rendering distances";
            case NORMAL -> "Balances visual quality and rendering performance";
            case ENHANCED -> "Increases transport detail and rendering distances";
            case MAXIMUM -> "Greatly increases transport detail and rendering distances";
            case CUSTOM -> "Custom settings are used";
        }, width / 2, top + 102, MUTED);
        if (LaserExcavatorClientConfig.activeRenderBackend() == RenderBackend.GPU)
            graphics.centeredText(font, "GPU force fields, lasers and transports", width / 2, top + 113, MUTED);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        if (inside(mouseX, mouseY, gpuLeft, top + 132, gpuRight - gpuLeft, 20))
            graphics.setTooltipForNextFrame(font, Component.literal("Offload most calculation to the GPU."), mouseX, mouseY);
    }

    void closeExcavatorMenu() {
        if (parent instanceof ExcavatorScreen) parent.onClose();
        else minecraft.setScreen(null);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == 256 || minecraft.options.keyInventory.matches(event)) {
            closeExcavatorMenu();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() { minecraft.setScreen(parent); }
}
