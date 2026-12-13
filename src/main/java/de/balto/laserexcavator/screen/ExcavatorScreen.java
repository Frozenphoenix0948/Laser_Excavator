package de.balto.laserexcavator.screen;

import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorScanState;
import de.balto.laserexcavator.block.excavator.ExcavatorExcavationPattern;
import de.balto.laserexcavator.block.excavator.ExcavatorSolarManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.List;

import static de.balto.laserexcavator.screen.ExcavatorUiStyle.*;

public class ExcavatorScreen extends AbstractContainerScreen<ExcavatorMenu> {
    private static final int ENERGY_EMPTY = 0xFF35171B;
    private static final int ENERGY_FILL = 0xFFE34F55;
    private static final int ENERGY_HIGHLIGHT = 0xFFFF8589;
    private static final int ENERGY_LIMIT_MARKER = 0xFFFFD477;
    private static final int FUEL_BAR_EMPTY = 0xFF2A3038;
    private static final int FUEL_BAR_FILL = 0xFFE28A35;
    private static final int FUEL_BAR_HIGHLIGHT = 0xFFFFB45C;
    private static final int SOLAR_ACTIVE = 0xFFFFD45C;
    private static final int SOLAR_NIGHT = 0xFFC6D1E3;
    private static final int SOLAR_BLOCKED = 0xFFFF6B6B;

    private static final int GUI_WIDTH = 205;
    private static final int GUI_HEIGHT = 269;

    private static final int GAP = 5;
    static final int SLOT_STEP = 17;

    private static final int TITLE_BAR_Y = GAP;
    private static final int TITLE_BAR_HEIGHT = 15;
    private static final int TITLE_Y = 9;
    private static final int CONTROL_Y = 25;
    private static final int AXIS_LABEL_Y = 30;
    private static final int CONTROL_GROUP_WIDTH = 61;
    private static final int CONTROL_GROUP_GAP = 6;
    private static final int CONTROL_START_X = GAP;
    private static final int FIELD_WIDTH = 48;
    private static final int FIELD_X_OFFSET = 12;

    private static final int ACTION_X = GAP;
    private static final int ACTION_Y = 48;
    private static final int ACTION_WIDTH = 195;
    private static final int ACTION_BUTTON_WIDTH = (ACTION_WIDTH - GAP) / 2;
    private static final int ACTION_HEIGHT = 16;
    private static final int PROGRESS_Y = 70;
    private static final int STATUS_Y = 80;
    private static final int LIMIT_TILE_X = 190;
    private static final int LIMIT_TILE_Y = 78;
    private static final int LIMIT_TILE_W = 10;
    private static final int LIMIT_TILE_H = 10;

    private static final int OUTPUT_PANEL_X = GAP;
    private static final int OUTPUT_PANEL_Y = 90;
    private static final int OUTPUT_PANEL_BOTTOM = 162;
    private static final int OUTPUT_GRID_X = OUTPUT_PANEL_X + GAP + 1;
    private static final int OUTPUT_GRID_Y = 104;
    private static final int OUTPUT_GRID_RIGHT = OUTPUT_GRID_X + ExcavatorBlockEntity.OUTPUT_COLUMNS * SLOT_STEP;
    private static final int OUTPUT_PANEL_RIGHT = OUTPUT_GRID_RIGHT + GAP;

    private static final int ENERGY_BAR_X = 48;
    private static final int ENERGY_BAR_Y = OUTPUT_PANEL_Y + 5;
    private static final int ENERGY_BAR_W = OUTPUT_GRID_RIGHT - ENERGY_BAR_X;
    private static final int ENERGY_BAR_H = 5;

    private static final int PLAYER_PANEL_X = GAP;
    static final int PLAYER_PANEL_Y = 167;
    private static final int PLAYER_PANEL_RIGHT = OUTPUT_PANEL_RIGHT;
    static final int PLAYER_PANEL_BOTTOM = GUI_HEIGHT - GAP;
    static final int PLAYER_GRID_X = OUTPUT_GRID_X;
    static final int PLAYER_GRID_Y = 183;
    static final int PLAYER_HOTBAR_Y = 240;

    private static final int MOD_PANEL_X = OUTPUT_PANEL_RIGHT + GAP;
    private static final int MOD_PANEL_RIGHT = GUI_WIDTH - GAP;
    private static final int MOD_PANEL_Y_NO_FUEL = OUTPUT_PANEL_Y;
    private static final int MOD_PANEL_Y_WITH_FUEL = 122;
    private static final int MOD_PANEL_BOTTOM = PLAYER_PANEL_BOTTOM;
    private static final int UPGRADE_X = MOD_PANEL_X + 5;
    private static final int UPGRADE_Y_NO_FUEL = 107;
    private static final int UPGRADE_Y_WITH_FUEL = 140;

    private static final int FUEL_PANEL_X = MOD_PANEL_X;
    private static final int FUEL_PANEL_RIGHT = MOD_PANEL_RIGHT;
    private static final int FUEL_PANEL_Y = OUTPUT_PANEL_Y;
    private static final int FUEL_PANEL_BOTTOM = 121;
    private static final int FUEL_X = FUEL_PANEL_X + 5;
    private static final int FUEL_Y = 95;
    private static final int FUEL_BAR_Y = FUEL_Y + 18;
    private static final int FUEL_BAR_W = 18;
    private static final int FUEL_BAR_H = 5;

    private final List<EditBox> configurationFields = new ArrayList<>();
    private EditBox widthField;
    private EditBox heightField;
    private EditBox lengthField;
    private ExcavatorStyledButton scanButton;
    private ExcavatorStyledButton excavationButton;
    private ExcavatorStyledButton filterButton;
    private ExcavatorStyledButton miningPatternButton;
    private final ExcavatorFilterPanel filterPanel;
    private boolean networkFuelOpen;
    private boolean networkFuelDragging;
    private int networkFuelDragValue = -1;
    private int networkFuelPendingValue = -1;
    private boolean energyLimitDragging;
    private int energyLimitDragValue;
    private int energyLimitPendingValue = -1;

    private static final int FILTER_BUTTON_MARGIN = 2;
    private static final int FILTER_BUTTON_W = 11;
    private static final int FILTER_BUTTON_H = TITLE_BAR_HEIGHT - FILTER_BUTTON_MARGIN * 2;
    private static final int FILTER_BUTTON_Y = TITLE_BAR_Y + FILTER_BUTTON_MARGIN;
    private static final int SETTINGS_BUTTON_W = 11;
    private static final int SETTINGS_BUTTON_X = GUI_WIDTH - GAP - FILTER_BUTTON_MARGIN - SETTINGS_BUTTON_W;
    private static final int FILTER_BUTTON_X = SETTINGS_BUTTON_X - FILTER_BUTTON_W - 3;
    private static final int MINING_PATTERN_BUTTON_W = FILTER_BUTTON_W;
    private static final int MINING_PATTERN_BUTTON_X = FILTER_BUTTON_X - MINING_PATTERN_BUTTON_W - 3;
    private static final int NETWORK_FUEL_BUTTON_X = UPGRADE_X - 1;
    private static final int NETWORK_FUEL_BUTTON_W = 7;
    private static final int NETWORK_FUEL_BUTTON_H = 18;
    private static final int NETWORK_FUEL_PANEL_W = 76;
    private static final int NETWORK_FUEL_PANEL_H = 55;
    private static final int NETWORK_FUEL_PANEL_X = UPGRADE_X - NETWORK_FUEL_PANEL_W - 5;
    private static final int NETWORK_FUEL_SLOT_X = 10;
    private static final int NETWORK_FUEL_SLOT_Y = 19;
    private static final int NETWORK_FUEL_SLOT_STEP = 20;
    private static final int NETWORK_FUEL_SLIDER_X = NETWORK_FUEL_SLOT_X;
    private static final int NETWORK_FUEL_SLIDER_Y = 42;
    private static final int NETWORK_FUEL_SLIDER_W = NETWORK_FUEL_SLOT_STEP * 2 + 13;

    public ExcavatorScreen(ExcavatorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, GUI_WIDTH, GUI_HEIGHT);
        titleLabelX = 10;
        titleLabelY = 8;
        inventoryLabelY = 1000;
        filterPanel = new ExcavatorFilterPanel(this);
    }

    public ExcavatorMenu getExcavatorMenu() {
        return menu;
    }

    @Override
    protected void init() {
        super.init();

        configurationFields.clear();
        widthField = addDimensionField(CONTROL_START_X, menu.getSelectionWidth());
        heightField = addDimensionField(CONTROL_START_X + CONTROL_GROUP_WIDTH + CONTROL_GROUP_GAP, menu.getSelectionHeight());
        lengthField = addDimensionField(CONTROL_START_X + (CONTROL_GROUP_WIDTH + CONTROL_GROUP_GAP) * 2, menu.getSelectionLength());

        scanButton = addRenderableWidget(ExcavatorStyledButton.text(
                leftPos + ACTION_X, topPos + ACTION_Y, ACTION_BUTTON_WIDTH, ACTION_HEIGHT,
                Component.literal("Scan Area"), button -> pressMenuButton(ExcavatorMenu.BUTTON_START_SCAN)
        ));

        excavationButton = addRenderableWidget(ExcavatorStyledButton.text(
                leftPos + ACTION_X + ACTION_BUTTON_WIDTH + GAP, topPos + ACTION_Y, ACTION_BUTTON_WIDTH, ACTION_HEIGHT,
                Component.literal("Start Excavation"), button -> pressMenuButton(ExcavatorMenu.BUTTON_TOGGLE_EXCAVATION)
        ));

        miningPatternButton = addRenderableWidget(ExcavatorStyledButton.pattern(
                leftPos + MINING_PATTERN_BUTTON_X, topPos + FILTER_BUTTON_Y,
                MINING_PATTERN_BUTTON_W, FILTER_BUTTON_H,
                button -> pressMenuButton(ExcavatorMenu.BUTTON_TOGGLE_EXCAVATION_PATTERN),
                () -> menu.getExcavationPattern() == ExcavatorExcavationPattern.LAYERS
        ));

        filterButton = addRenderableWidget(ExcavatorStyledButton.filter(
                leftPos + FILTER_BUTTON_X, topPos + FILTER_BUTTON_Y, FILTER_BUTTON_W, FILTER_BUTTON_H,
                Component.literal("Filter"), button -> filterPanel.toggle(), filterPanel::isOpen,
                menu::isUpgradeConfigurationLocked
        ));
        addRenderableWidget(ExcavatorStyledButton.gear(
                leftPos + SETTINGS_BUTTON_X, topPos + FILTER_BUTTON_Y, SETTINGS_BUTTON_W, FILTER_BUTTON_H,
                Component.literal("Rendering settings"), button -> minecraft.setScreen(new ExcavatorRenderSettingsScreen(this))
        ));

        updateControls();
    }

    private EditBox addDimensionField(int groupX, int value) {
        EditBox field = new EditBox(font,
                leftPos + groupX + FIELD_X_OFFSET,
                topPos + CONTROL_Y,
                FIELD_WIDTH,
                18,
                Component.empty());
        field.setValue(Integer.toString(value));
        field.setFilter(text -> text.chars().allMatch(Character::isDigit));
        field.setMaxLength(4);
        field.setTextColor(TEXT);
        field.setTextColorUneditable(MUTED);
        field.setBordered(true);
        configurationFields.add(addRenderableWidget(field));
        return field;
    }

    private boolean isParsableNumber(String value) {
        return !value.isBlank() && value.chars().allMatch(Character::isDigit);
    }

    private boolean hasUnsavedSelection(EditBox field) {
        return isParsableNumber(field.getValue()) && Integer.parseInt(field.getValue()) != selectionValue(field);
    }

    private int selectionValue(EditBox field) {
        return field == widthField ? menu.getSelectionWidth() : field == heightField ? menu.getSelectionHeight() : menu.getSelectionLength();
    }

    private void sendSelectionValue(EditBox field, String text) {
        int dataIndex = field == widthField ? ExcavatorMenu.DATA_WIDTH
                : field == heightField ? ExcavatorMenu.DATA_HEIGHT
                : ExcavatorMenu.DATA_LENGTH;

        int requested = Integer.parseInt(text);
        if (requested == selectionValue(field)) return;

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.gameMode == null) return;

        int buttonId = ExcavatorMenu.encodeSetSelectionButton(dataIndex, requested);
        menu.clickMenuButton(minecraft.player, buttonId);
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
        syncFieldsFromMenu();
        updateControls();
    }

    void pressMenuButton(int id) {
        commitFocusedField();
        sendMenuButton(id);
    }

    void sendMenuButton(int id) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.gameMode == null) return;
        menu.clickMenuButton(minecraft.player, id);
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        updateControls();
    }

    void commitFocusedField() {
        for (EditBox field : configurationFields) {
            if (field.isFocused() && isParsableNumber(field.getValue())) {
                sendSelectionValue(field, field.getValue());
            }
        }
    }

    private void syncFieldsFromMenu() {
        syncField(widthField, menu.getSelectionWidth());
        syncField(heightField, menu.getSelectionHeight());
        syncField(lengthField, menu.getSelectionLength());
    }

    private static void syncField(EditBox field, int value) {
        if (field.isFocused()) return;
        String expected = Integer.toString(value);
        if (!expected.equals(field.getValue())) {
            field.setValue(expected);
        }
    }

    private void updateControls() {
        ExcavatorScanState state = menu.getScanState();
        boolean overheating = menu.isOverheating();
        boolean busy = menu.isUpgradeConfigurationLocked();

        for (EditBox field : configurationFields) {
            field.setEditable(!busy);
            field.setTextColor(busy ? MUTED : TEXT);
        }

        scanButton.active = !overheating && !busy;

        if (overheating) {
            scanButton.setMessage(Component.literal("Overheated"));
        } else if (menu.getPendingItemCount() > 0
                && state != ExcavatorScanState.SCANNING
                && state != ExcavatorScanState.EXCAVATING
                && state != ExcavatorScanState.STORAGE_FULL) {
            scanButton.setMessage(Component.literal("Delivering..."));
        } else {
            scanButton.setMessage(Component.literal(switch (state) {
                case IDLE -> "Scan";
                case SCANNING -> "Scanning...";
                case READY -> "Rescan";
                case EXCAVATING, STORAGE_FULL -> "Locked";
                case COMPLETE -> "Scan Again";
            }));
        }

        miningPatternButton.active = !busy;

        filterButton.visible = menu.getFilterCapacity() > 0;
        filterButton.active = filterButton.visible && !busy;
        if (!filterButton.visible) filterPanel.close();

        excavationButton.active = state == ExcavatorScanState.EXCAVATING || state == ExcavatorScanState.STORAGE_FULL
                || (state == ExcavatorScanState.READY && !overheating && !menu.isRunningLimitReached(menu.getRunningLimitTier()));
        excavationButton.setMessage(Component.literal(overheating && state != ExcavatorScanState.EXCAVATING && state != ExcavatorScanState.STORAGE_FULL ? "Overheated" : switch (state) {
                    case EXCAVATING, STORAGE_FULL -> "Pause";
                    default -> "Excavate";
                }
        ));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        syncFieldsFromMenu();
        updateControls();
        if (!menu.hasNetworkStorage()) networkFuelOpen = false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int x = leftPos;
        int y = topPos;

        drawPanel(graphics, x, y, x + imageWidth, y + imageHeight, 2, PANEL_BG);

        drawPanel(graphics, x + GAP, y + TITLE_BAR_Y, x + imageWidth - GAP, y + TITLE_BAR_Y + TITLE_BAR_HEIGHT, 1, PANEL_HEADER);

        drawMeter(graphics, x + ACTION_X, y + PROGRESS_Y, ACTION_WIDTH, 5, menu.getScanProgress(), PANEL_INNER, ACCENT, 0);
        if (menu.areRunningLimitsEnabled()) drawRunningLimitTile(graphics, x + LIMIT_TILE_X, y + LIMIT_TILE_Y);

        drawPanel(graphics, x + OUTPUT_PANEL_X, y + OUTPUT_PANEL_Y, x + OUTPUT_PANEL_RIGHT, y + OUTPUT_PANEL_BOTTOM, 2, PANEL_INNER);
        drawEnergyBar(graphics, x + ENERGY_BAR_X, y + ENERGY_BAR_Y, ENERGY_BAR_W, ENERGY_BAR_H);
        drawSlotGrid(graphics, x + OUTPUT_GRID_X, y + OUTPUT_GRID_Y,
                ExcavatorBlockEntity.OUTPUT_COLUMNS, ExcavatorBlockEntity.OUTPUT_ROWS, SLOT_STEP);
        if (menu.hasNetworkStorage()) graphics.fill(x + OUTPUT_GRID_X - 1, y + OUTPUT_GRID_Y - 1,
                x + OUTPUT_GRID_RIGHT, y + OUTPUT_GRID_Y + ExcavatorBlockEntity.OUTPUT_ROWS * SLOT_STEP, 0xBD242A33);

        drawPanel(graphics, x + PLAYER_PANEL_X, y + PLAYER_PANEL_Y, x + PLAYER_PANEL_RIGHT, y + PLAYER_PANEL_BOTTOM, 2, PANEL_INNER);
        drawSlotGrid(graphics, x + PLAYER_GRID_X, y + PLAYER_GRID_Y, 9, 3, SLOT_STEP);
        drawSlotGrid(graphics, x + PLAYER_GRID_X, y + PLAYER_HOTBAR_Y, 9, 1, SLOT_STEP);

        boolean fuelEnabled = menu.isFuelSlotEnabled();
        int modPanelY = fuelEnabled ? MOD_PANEL_Y_WITH_FUEL : MOD_PANEL_Y_NO_FUEL;

        if (fuelEnabled) {
            drawPanel(graphics, x + FUEL_PANEL_X, y + FUEL_PANEL_Y, x + FUEL_PANEL_RIGHT, y + FUEL_PANEL_BOTTOM, 2, PANEL_INNER);
            drawSlot(graphics, x + FUEL_X, y + FUEL_Y);
            drawFuelProgressBar(graphics, x + FUEL_X - 1, y + FUEL_BAR_Y);
        }

        drawPanel(graphics, x + MOD_PANEL_X, y + modPanelY, x + MOD_PANEL_RIGHT, y + MOD_PANEL_BOTTOM, 2, PANEL_INNER);
        graphics.fill(x + MOD_PANEL_X + 2, y + modPanelY + 2, x + MOD_PANEL_RIGHT - 2, y + modPanelY + 14, PANEL_HEADER);

        drawSlotGrid(graphics, x + UPGRADE_X, y + upgradeY(), 1, menu.getUpgradeSlotCount(), SLOT_STEP);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        drawScaledString(graphics, getTitle().getString(), GAP + 5, TITLE_Y, TEXT, TITLE_SCALE);

        drawScaledString(graphics, "X:", CONTROL_START_X + 1, AXIS_LABEL_Y, TEXT, LABEL_SCALE);
        drawScaledString(graphics, "Y:", CONTROL_START_X + CONTROL_GROUP_WIDTH + CONTROL_GROUP_GAP + 1, AXIS_LABEL_Y, TEXT, LABEL_SCALE);
        drawScaledString(graphics, "Z:", CONTROL_START_X + (CONTROL_GROUP_WIDTH + CONTROL_GROUP_GAP) * 2 + 1, AXIS_LABEL_Y, TEXT, LABEL_SCALE);

        String status = font.plainSubstrByWidth(statusText(), Math.round((GUI_WIDTH - 12) / STATUS_SCALE));
        drawCenteredScaledString(graphics, status, GUI_WIDTH / 2.0F, STATUS_Y, statusColor(), STATUS_SCALE);

        drawScaledString(graphics, "OUTPUT", OUTPUT_GRID_X, OUTPUT_PANEL_Y + 5, TEXT, LABEL_SCALE);
        if (menu.hasNetworkStorage()) {
            float cx = (OUTPUT_GRID_X + OUTPUT_GRID_RIGHT) / 2.0F;
            drawCenteredScaledString(graphics, "Items transferred directly", cx, OUTPUT_GRID_Y + 17, GOLD, .75F);
            drawCenteredScaledString(graphics, "to network storage", cx, OUTPUT_GRID_Y + 28, MUTED, .75F);
        }
        drawCenteredScaledString(graphics, "MOD", (MOD_PANEL_X + MOD_PANEL_RIGHT) / 2.0F,
                (menu.isFuelSlotEnabled() ? MOD_PANEL_Y_WITH_FUEL : MOD_PANEL_Y_NO_FUEL) + 5, GOLD, LABEL_SCALE);
        drawScaledString(graphics, "INVENTORY", PLAYER_GRID_X, PLAYER_PANEL_Y + 5, TEXT, LABEL_SCALE);
    }

    private void drawRunningLimitTile(GuiGraphicsExtractor graphics, int x, int y) {
        int active = menu.getRunningLimitActive(menu.getRunningLimitTier()), allowed = menu.getRunningLimitAllowed(menu.getRunningLimitTier());
        int color = active >= allowed ? ERROR : active > 0 && active * 2 >= allowed ? WARNING : GOOD;
        drawPanel(graphics, x, y, x + LIMIT_TILE_W, y + LIMIT_TILE_H, 1, PANEL_HEADER);
        graphics.fill(x + 2, y + 2, x + LIMIT_TILE_W - 2, y + LIMIT_TILE_H - 2, color);
    }

    private void renderRunningLimitTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!menu.areRunningLimitsEnabled() || !inside(mouseX, mouseY, leftPos + LIMIT_TILE_X, topPos + LIMIT_TILE_Y, LIMIT_TILE_W, LIMIT_TILE_H)) return;
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal("Server limits active").withStyle(ChatFormatting.GOLD));
        lines.add(Component.literal("Your running excavators:").withStyle(ChatFormatting.GRAY));
        for (int tier = 0; tier <= 5; tier++) {
            int active = menu.getRunningLimitActive(tier), allowed = menu.getRunningLimitAllowed(tier);
            ChatFormatting color = active >= allowed ? ChatFormatting.RED : active > 0 && active * 2 >= allowed ? ChatFormatting.YELLOW : ChatFormatting.GREEN;
            lines.add(Component.literal("Tier " + tier + ": " + active + "/" + allowed).withStyle(color));
        }
        graphics.setComponentTooltipForNextFrame(font, lines, mouseX, mouseY);
    }

    private void renderExcavationLimitTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!menu.isRunningLimitReached(menu.getRunningLimitTier()) || (menu.getScanState() != ExcavatorScanState.READY || menu.isOverheating())
                || !inside(mouseX, mouseY, excavationButton.getX(), excavationButton.getY(), excavationButton.getWidth(), excavationButton.getHeight())) return;
        int tier = menu.getRunningLimitTier();
        graphics.setComponentTooltipForNextFrame(font, List.of(
                Component.literal("Running excavator limit reached").withStyle(ChatFormatting.RED),
                Component.literal("Tier " + tier + ": " + menu.getRunningLimitActive(tier) + "/" + menu.getRunningLimitAllowed(tier)).withStyle(ChatFormatting.YELLOW),
                Component.literal("Pause another excavator of this tier first.").withStyle(ChatFormatting.GRAY)), mouseX, mouseY);
    }

    private void drawFuelProgressBar(GuiGraphicsExtractor graphics, int x, int y) {
        drawMeter(graphics, x, y, FUEL_BAR_W, FUEL_BAR_H, menu.getFuelBurnFraction(), FUEL_BAR_EMPTY, FUEL_BAR_FILL, FUEL_BAR_HIGHLIGHT);
        drawSolarStatusIcon(graphics, x + FUEL_BAR_W - 5, y, menu.getSolarStatus());
    }

    private void drawSolarStatusIcon(GuiGraphicsExtractor graphics, int x, int y, int status) {
        if (status == ExcavatorSolarManager.STATUS_NONE) return;
        graphics.fill(x, y, x + 5, y + 5, 0xDD111820);
        if (status == ExcavatorSolarManager.STATUS_NIGHT) {
            graphics.fill(x + 1, y, x + 4, y + 1, SOLAR_NIGHT);
            graphics.fill(x, y + 1, x + 2, y + 4, SOLAR_NIGHT);
            graphics.fill(x + 1, y + 4, x + 4, y + 5, SOLAR_NIGHT);
            return;
        }

        int color = status == ExcavatorSolarManager.STATUS_ACTIVE ? SOLAR_ACTIVE : 0xFFB89A55;
        graphics.fill(x + 1, y + 1, x + 4, y + 4, color);
        graphics.fill(x + 2, y, x + 3, y + 5, color);
        graphics.fill(x, y + 2, x + 5, y + 3, color);
        if (status == ExcavatorSolarManager.STATUS_BLOCKED) {
            for (int i = 0; i < 5; i++) graphics.fill(x + i, y + i, x + i + 1, y + i + 1, SOLAR_BLOCKED);
        }
    }

    private void drawEnergyBar(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        drawMeter(graphics, x, y, width, height, menu.getEnergyFraction(), ENERGY_EMPTY, ENERGY_FILL, ENERGY_HIGHLIGHT);
        int marker = sliderMarker(x, width, displayedEnergyLimitPercent(), 100);
        graphics.fill(marker - 1, y - 2, marker + 2, y + height + 2, FRAME);
        graphics.fill(marker, y - 1, marker + 1, y + height + 1, ENERGY_LIMIT_MARKER);
    }

    private boolean isOverEnergyLimitSlider(double mx, double my) {
        return !(showNetworkFuelPanel() && insideNetworkFuelPanel(mx, my))
                && inside(mx, my, leftPos + ENERGY_BAR_X, topPos + ENERGY_BAR_Y - 3, ENERGY_BAR_W, ENERGY_BAR_H + 6);
    }

    private static int sliderValue(double mouseX, int left, int width, int maximum) {
        return Math.clamp((int) Math.round((mouseX - (left + 1)) * maximum / (width - 3.0)), 0, maximum);
    }

    private static int sliderMarker(int x, int width, int value, int maximum) {
        return x + 1 + Math.round((width - 3) * value / (float) maximum);
    }

    private int energyLimitSliderValue(double mx) {
        return sliderValue(mx, leftPos + ENERGY_BAR_X, ENERGY_BAR_W, 100);
    }

    private int displayedEnergyLimitPercent() {
        if (energyLimitDragging) return energyLimitDragValue;
        if (energyLimitPendingValue >= 0) {
            if (menu.getEnergyLimitPercent() == energyLimitPendingValue) energyLimitPendingValue = -1;
            else return energyLimitPendingValue;
        }
        return menu.getEnergyLimitPercent();
    }

    private String statusText() {
        ExcavatorScanState state = menu.getScanState();
        int pending = menu.getPendingItemCount();

        if (menu.isOverheating()) {
            return "OVERHEATING  |  Cooling required";
        }

        return switch (state) {
            case IDLE -> "Configure area and scan";
            case SCANNING -> "Scanning " + Math.round(menu.getScanProgress() * 100.0F) + "%  "
                    + menu.getScannedColumns() + "/" + menu.getTotalColumns();
            case READY -> "Ready  |  field Y " + menu.getForceFieldY() + transitText(pending);
            case EXCAVATING -> menu.isWaitingForEnergy()
                    ? "Waiting for energy  |  " + menu.getBlocksExcavated() + " removed" + transitText(pending)
                    : "Excavating  |  " + menu.getBlocksExcavated() + " removed" + transitText(pending);
            case STORAGE_FULL -> "Output full  |  waiting" + transitText(pending);
            case COMPLETE -> pending > 0
                    ? "Finishing delivery" + transitText(pending)
                    : "Complete  |  " + menu.getBlocksExcavated() + " removed";
        };
    }

    private int statusColor() {
        if (menu.isOverheating() || menu.isWaitingForEnergy()) return ERROR;
        return switch (menu.getScanState()) {
            case IDLE -> MUTED;
            case SCANNING -> WARNING;
            case READY, COMPLETE -> GOOD;
            case EXCAVATING -> ACCENT;
            case STORAGE_FULL -> ERROR;
        };
    }

    private static String transitText(int pending) {
        return pending > 0 ? "  |  " + pending + " transit" : "";
    }

    private void drawScaledString(GuiGraphicsExtractor graphics, String text, float x, float y, int color, float scale) {
        ExcavatorUiStyle.drawScaledString(graphics, font, text, x, y, color, scale);
    }

    private void drawCenteredScaledString(GuiGraphicsExtractor graphics, String text, float centerX, float y, int color, float scale) {
        ExcavatorUiStyle.drawCenteredScaledString(graphics, font, text, centerX, y, color, scale);
    }

    private void renderLockedUpgradeIndicators(GuiGraphicsExtractor graphics) {
        graphics.nextStratum();
        int y = topPos + upgradeY();
        for (int slot = 0; slot < menu.getUpgradeSlotCount(); slot++) {
            if (!menu.isUpgradeSlotLocked(slot)) continue;
            int x = leftPos + UPGRADE_X, sy = y + slot * SLOT_STEP;
            graphics.fill(x, sy, x + 16, sy + 16, LOCKED_OVERLAY);
            ExcavatorUiStyle.drawLock(graphics, x + 9, sy + 8, WARNING);
        }
    }

    private boolean isOverLockedUpgradeLock(double mouseX, double mouseY) {
        if (!menu.isUpgradeConfigurationLocked()) return false;
        int y = topPos + upgradeY();
        for (int slot = 0; slot < menu.getUpgradeSlotCount(); slot++) {
            if (!menu.isUpgradeSlotLocked(slot)) continue;
            int x = leftPos + UPGRADE_X, sy = y + slot * SLOT_STEP;
            if (inside(mouseX, mouseY, x + 8, sy + 7, 8, 9)) return true;
        }
        return false;
    }

    private void renderMiningPatternTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!inside(mouseX, mouseY, miningPatternButton.getX(), miningPatternButton.getY(),
                miningPatternButton.getWidth(), miningPatternButton.getHeight())) return;
        graphics.setComponentTooltipForNextFrame(font, List.of(
                Component.literal("Mining pattern").withStyle(ChatFormatting.GOLD),
                Component.literal(menu.getExcavationPattern() == ExcavatorExcavationPattern.LAYERS
                        ? "Layers: highest level first; row-by-row from one corner."
                        : "Random: choose among available columns." ).withStyle(ChatFormatting.GRAY),
                Component.literal("Change when excavation is stopped.").withStyle(ChatFormatting.DARK_GRAY)
        ), mouseX, mouseY);
    }

    private void renderConfigurationLockTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!menu.isUpgradeConfigurationLocked()) return;

        if (filterButton.visible && inside(mouseX, mouseY, filterButton.getX(), filterButton.getY(),
                filterButton.getWidth(), filterButton.getHeight())) {
            renderLockTooltip(graphics, mouseX, mouseY, "filter");
            return;
        }

        if (isOverLockedUpgradeLock(mouseX, mouseY)) {
            renderLockTooltip(graphics, mouseX, mouseY, "upgrade");
        }
    }

    private void renderLockTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY, String target) {
        graphics.setComponentTooltipForNextFrame(font, List.of(
                Component.literal("Locked while active").withStyle(ChatFormatting.GOLD),
                Component.literal("Pause the excavator and wait for all transports").withStyle(ChatFormatting.GRAY),
                Component.literal("to finish before changing this " + target + ".").withStyle(ChatFormatting.GRAY)
        ), mouseX, mouseY);
    }

    private void renderUnsavedSelectionIcons(GuiGraphicsExtractor graphics) {
        for (EditBox field : configurationFields) {
            if (!hasUnsavedSelection(field)) continue;
            int x = field.getX() + field.getWidth() - 12;
            int y = field.getY() + 5;
            graphics.fill(x + 3, y, x + 4, y + 1, WARNING);
            graphics.fill(x + 2, y + 1, x + 5, y + 3, WARNING);
            graphics.fill(x + 1, y + 3, x + 6, y + 5, WARNING);
            graphics.fill(x, y + 5, x + 7, y + 7, WARNING);
            graphics.fill(x, y + 7, x + 7, y + 8, WARNING);
            graphics.fill(x + 3, y + 2, x + 4, y + 5, FRAME);
            graphics.fill(x + 3, y + 6, x + 4, y + 7, FRAME);
        }
    }

    private void renderUnsavedSelectionTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        for (EditBox field : configurationFields) {
            if (!hasUnsavedSelection(field)) continue;
            int x = field.getX() + field.getWidth() - 12;
            int y = field.getY() + 5;
            if (!inside(mouseX, mouseY, x, y, 7, 8)) continue;
            graphics.setComponentTooltipForNextFrame(font, List.of(
                    Component.literal("Unsaved change").withStyle(ChatFormatting.GOLD),
                    Component.literal("Click outside to save it.").withStyle(ChatFormatting.GRAY)
            ), mouseX, mouseY);
            return;
        }
    }

    private void renderEnergyTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!isOverEnergyLimitSlider(mouseX, mouseY)) return;
        int percent = displayedEnergyLimitPercent();
        int maxCharge = percent == 0 ? 0 : (int) Math.max(1L, (long) menu.getEnergyCapacity() * percent / 100L);
        graphics.setComponentTooltipForNextFrame(
                font,
                List.of(
                        Component.literal("Energy").withStyle(ChatFormatting.RED),
                        Component.literal(formatEnergy(menu.getEnergyStored()) + " / "
                                + formatEnergy(menu.getEnergyCapacity()) + " FE").withStyle(ChatFormatting.GRAY),
                        Component.literal("Charge limit: " + percent + "% (" + formatEnergy(maxCharge) + " FE)")
                                .withStyle(ChatFormatting.GOLD),
                        Component.literal("Drag the marker to change the limit.").withStyle(ChatFormatting.DARK_GRAY),
                        Component.literal("Current draw: " + formatEnergy(menu.getEnergyUsagePerTick()) + " FE/t")
                                .withStyle(menu.getEnergyUsagePerTick() > 0 ? ChatFormatting.RED : ChatFormatting.DARK_GRAY),
                        Component.literal("Per block: " + formatEnergy(menu.getEnergyPerBlock()) + " FE")
                                .withStyle(ChatFormatting.DARK_GRAY)
                ),
                mouseX,
                mouseY
        );
    }

    private void renderSolarTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int status = menu.getSolarStatus();
        if (!menu.isFuelSlotEnabled() || status == ExcavatorSolarManager.STATUS_NONE) return;
        int x = leftPos + FUEL_X - 1 + FUEL_BAR_W - 5, y = topPos + FUEL_BAR_Y;
        if (!inside(mouseX, mouseY, x, y, 5, 5)) return;
        String text = switch (status) {
            case ExcavatorSolarManager.STATUS_ACTIVE -> "Solar: Active";
            case ExcavatorSolarManager.STATUS_NIGHT -> "Solar: Night";
            default -> "Solar: Blocked";
        };
        graphics.setTooltipForNextFrame(font, Component.literal(text), mouseX, mouseY);
    }

    private void renderEmptySlotTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (hoveredSlot == null || hoveredSlot.hasItem()) return;

        List<Component> tooltip = null;
        if (menu.isFuelSlotEnabled() && hoveredSlot.x == FUEL_X && hoveredSlot.y == FUEL_Y) {
            tooltip = List.of(
                    Component.literal("Fuel").withStyle(ChatFormatting.GOLD),
                    Component.literal("Burnable items generate internal FE.").withStyle(ChatFormatting.GRAY)
            );
        } else if (hoveredSlot.x == UPGRADE_X) {
            int offset = hoveredSlot.y - upgradeY();
            if (offset >= 0 && offset % SLOT_STEP == 0 && offset / SLOT_STEP < menu.getUpgradeSlotCount()) {
                tooltip = List.of(
                        Component.literal("Upgrade").withStyle(ChatFormatting.GOLD),
                        Component.literal("Insert an excavator upgrade.").withStyle(ChatFormatting.GRAY)
                );
            }
        } else if (hoveredSlot.x >= OUTPUT_GRID_X && hoveredSlot.x < OUTPUT_GRID_RIGHT
                && hoveredSlot.y >= OUTPUT_GRID_Y
                && hoveredSlot.y < OUTPUT_GRID_Y + ExcavatorBlockEntity.OUTPUT_ROWS * SLOT_STEP) {
            int xOffset = hoveredSlot.x - OUTPUT_GRID_X;
            int yOffset = hoveredSlot.y - OUTPUT_GRID_Y;
            if (xOffset % SLOT_STEP == 0 && yOffset % SLOT_STEP == 0) {
                tooltip = List.of(
                        Component.literal("Output").withStyle(ChatFormatting.GOLD),
                        Component.literal("Excavated items are stored here.").withStyle(ChatFormatting.GRAY)
                );
            }
        }

        if (tooltip != null) {
            graphics.setComponentTooltipForNextFrame(font, tooltip, mouseX, mouseY);
        }
    }

    private static String formatEnergy(int value) {
        return String.format(java.util.Locale.ROOT, "%,d", Math.max(0, value));
    }

    int guiLeft() { return leftPos; }
    int guiTop() { return topPos; }
    void clearFilterButtonFocus() {
        filterButton.setFocused(false);
    }

    void renderFilterInventory(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        hoveredSlot = null;
        graphics.pose().pushMatrix();
        graphics.pose().translate(leftPos, topPos);
        for (Slot slot : menu.slots) {
            if (!isPlayerInventorySlot(slot)) continue;
            extractSlot(graphics, slot, mouseX, mouseY);
            if (inside(mouseX, mouseY, leftPos + slot.x, topPos + slot.y, 16, 16)) hoveredSlot = slot;
        }
        if (hoveredSlot != null) graphics.fill(hoveredSlot.x, hoveredSlot.y, hoveredSlot.x + 16, hoveredSlot.y + 16, 0x80FFFFFF);
        graphics.pose().popMatrix();
    }

    void renderFilterInventoryTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (hoveredSlot != null) extractTooltip(graphics, mouseX, mouseY);
    }

    Slot filterInventorySlotAt(double mouseX, double mouseY) {
        for (Slot slot : menu.slots) {
            if (isPlayerInventorySlot(slot) && inside(mouseX, mouseY, leftPos + slot.x, topPos + slot.y, 16, 16)) return slot;
        }
        return null;
    }

    private static boolean isPlayerInventorySlot(Slot slot) {
        int x = slot.x - PLAYER_GRID_X;
        if (x < 0 || x % SLOT_STEP != 0 || x / SLOT_STEP >= 9) return false;
        int y = slot.y - PLAYER_GRID_Y;
        return y >= 0 && y % SLOT_STEP == 0 && y / SLOT_STEP < 3 || slot.y == PLAYER_HOTBAR_Y;
    }

    private int upgradeY() { return menu.isFuelSlotEnabled() ? UPGRADE_Y_WITH_FUEL : UPGRADE_Y_NO_FUEL; }

    private boolean isOverUpgradeSlot(double mouseX, double mouseY) {
        return menu.getUpgradeSlotCount() > 0 && inside(mouseX, mouseY,
                leftPos + UPGRADE_X - 1, topPos + upgradeY() - 1, 18,
                menu.getUpgradeSlotCount() * SLOT_STEP + 1);
    }

    private int networkFuelButtonY() {
        return topPos + upgradeY() + menu.networkUpgradeSlot() * SLOT_STEP - 1;
    }

    private void renderNetworkFuelButton(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!menu.hasNetworkStorage() || menu.networkUpgradeSlot() < 0) return;
        int x = leftPos + NETWORK_FUEL_BUTTON_X, y = networkFuelButtonY();
        boolean hovered = inside(mouseX, mouseY, x, y, NETWORK_FUEL_BUTTON_W, NETWORK_FUEL_BUTTON_H);
        graphics.nextStratum();
        int alpha = 0x99000000;
        graphics.fill(x, y, x + NETWORK_FUEL_BUTTON_W, y + NETWORK_FUEL_BUTTON_H,
                alpha | ((hovered || networkFuelOpen ? ACCENT : FRAME) & 0x00FFFFFF));
        graphics.fill(x + 1, y + 1, x + NETWORK_FUEL_BUTTON_W - 1, y + NETWORK_FUEL_BUTTON_H - 1,
                alpha | ((networkFuelOpen ? BUTTON_SELECTED : hovered ? BUTTON_HOVER : PANEL_HEADER) & 0x00FFFFFF));
        int color = alpha | ((hovered || networkFuelOpen ? ACCENT : TEXT) & 0x00FFFFFF);
        for (int row = -2; row <= 2; row++) graphics.fill(x + 2 + Math.abs(row), y + 9 + row, x + 5, y + 10 + row, color);
    }

    private int networkFuelPanelY() {
        return Math.clamp(networkFuelButtonY() - 34,
                topPos + TITLE_BAR_Y + TITLE_BAR_HEIGHT + 3,
                topPos + PLAYER_PANEL_Y - NETWORK_FUEL_PANEL_H - 4);
    }

    private boolean isOverNetworkFuelButton(double mx, double my) {
        return menu.hasNetworkStorage() && menu.networkUpgradeSlot() >= 0 && inside(mx, my,
                leftPos + NETWORK_FUEL_BUTTON_X, networkFuelButtonY(), NETWORK_FUEL_BUTTON_W, NETWORK_FUEL_BUTTON_H);
    }

    private boolean insideNetworkFuelPanel(double mx, double my) {
        return inside(mx, my, leftPos + NETWORK_FUEL_PANEL_X, networkFuelPanelY(), NETWORK_FUEL_PANEL_W, NETWORK_FUEL_PANEL_H);
    }

    private boolean showNetworkFuelPanel() {
        return networkFuelOpen && menu.hasNetworkStorage() && menu.networkUpgradeSlot() >= 0;
    }

    private int networkFuelSlotAt(double mx, double my) {
        int x = leftPos + NETWORK_FUEL_PANEL_X + NETWORK_FUEL_SLOT_X;
        int y = networkFuelPanelY() + NETWORK_FUEL_SLOT_Y;
        for (int i = 0; i < 3; i++) if (inside(mx, my, x + i * NETWORK_FUEL_SLOT_STEP, y, 16, 16)) return i;
        return -1;
    }
    private boolean isOverNetworkFuelSlider(double mx, double my) {
        return inside(mx, my, leftPos + NETWORK_FUEL_PANEL_X + NETWORK_FUEL_SLIDER_X,
                networkFuelPanelY() + NETWORK_FUEL_SLIDER_Y - 3, NETWORK_FUEL_SLIDER_W, 11);
    }
    private int networkFuelSliderValue(double mx) {
        return sliderValue(mx, leftPos + NETWORK_FUEL_PANEL_X + NETWORK_FUEL_SLIDER_X, NETWORK_FUEL_SLIDER_W, 64);
    }
    private int displayedNetworkFuelTarget() {
        if (networkFuelDragging) return networkFuelDragValue;
        if (networkFuelPendingValue >= 0) {
            if (menu.networkFuelTarget() == networkFuelPendingValue) networkFuelPendingValue = -1;
            else return networkFuelPendingValue;
        }
        return menu.networkFuelTarget();
    }
    private void renderNetworkFuelPanel(GuiGraphicsExtractor graphics, int mx, int my) {
        int x = leftPos + NETWORK_FUEL_PANEL_X, y = networkFuelPanelY();
        graphics.nextStratum();
        graphics.fill(x + 2, y + 3, x + NETWORK_FUEL_PANEL_W + 2, y + NETWORK_FUEL_PANEL_H + 3, 0x88000000);
        drawPanel(graphics, x, y, x + NETWORK_FUEL_PANEL_W, y + NETWORK_FUEL_PANEL_H, 2, PANEL_BG);
        graphics.fill(x + 2, y + 1, x + NETWORK_FUEL_PANEL_W - 2, y + 2, PANEL_BG);
        graphics.fill(x + 2, y + 2, x + NETWORK_FUEL_PANEL_W - 2, y + 13, PANEL_HEADER);
        graphics.fill(x + 2, y + 13, x + NETWORK_FUEL_PANEL_W - 2, y + 14, ACCENT);
        drawScaledString(graphics, "FUEL PRIORITY", x + 5, y + 5, TEXT, .66F);

        int cx = x + NETWORK_FUEL_PANEL_W - 11, cy = y + 3;
        drawCloseButton(graphics, cx, cy, 8, inside(mx, my, cx, cy, 8, 8));

        for (int i = 0; i < 3; i++) {
            int sx = x + NETWORK_FUEL_SLOT_X + i * NETWORK_FUEL_SLOT_STEP;
            int sy = y + NETWORK_FUEL_SLOT_Y;
            boolean hovered = inside(mx, my, sx, sy, 16, 16);
            drawSlot(graphics, sx, sy, hovered ? ACCENT : FRAME, SLOT_INNER);
            ItemStack stack = menu.networkFuel(i);
            if (!stack.isEmpty()) graphics.item(stack, sx, sy);
            if (hovered) {
                if (stack.isEmpty()) graphics.setComponentTooltipForNextFrame(font, List.of(
                        Component.literal("Priority " + (i + 1)).withStyle(ChatFormatting.GOLD),
                        Component.literal("Hold a fuel and click to select; right-click to clear.").withStyle(ChatFormatting.GRAY)
                ), mx, my);
                else graphics.setTooltipForNextFrame(font, stack, mx, my);
            }
        }

        int value = displayedNetworkFuelTarget();
        int sx = x + NETWORK_FUEL_SLIDER_X, sy = y + NETWORK_FUEL_SLIDER_Y;
        graphics.fill(sx, sy, sx + NETWORK_FUEL_SLIDER_W, sy + 5, FRAME);
        graphics.fill(sx + 1, sy + 1, sx + NETWORK_FUEL_SLIDER_W - 1, sy + 4, PANEL_INNER);
        int hx = sliderMarker(sx, NETWORK_FUEL_SLIDER_W, value, 64);
        if (hx > sx + 1) {
            graphics.fill(sx + 1, sy + 1, hx, sy + 4, ACCENT_DIM);
            graphics.fill(sx + 1, sy + 1, hx, sy + 2, FUEL_BAR_FILL);
        }
        graphics.fill(hx - 1, sy - 2, hx + 2, sy + 7, FRAME);
        graphics.fill(hx, sy - 1, hx + 1, sy + 6, isOverNetworkFuelSlider(mx, my) || networkFuelDragging ? ACCENT : ENERGY_LIMIT_MARKER);
        drawCenteredScaledString(graphics, Integer.toString(value), x + NETWORK_FUEL_PANEL_W - 6, y + 42, GOLD, .68F);
        if (isOverNetworkFuelSlider(mx, my)) graphics.setComponentTooltipForNextFrame(font, List.of(
                Component.literal("Network fuel buffer: " + value).withStyle(ChatFormatting.GOLD),
                Component.literal("0: request one item after burning finishes.").withStyle(ChatFormatting.GRAY),
                Component.literal("1-64: keep up to this many items in the fuel slot.").withStyle(ChatFormatting.GRAY)
        ), mx, my);

        graphics.nextStratum();
        for (int i = 0; i < 3; i++) {
            int slotX = x + NETWORK_FUEL_SLOT_X + i * NETWORK_FUEL_SLOT_STEP;
            int slotY = y + NETWORK_FUEL_SLOT_Y;
            String number = Integer.toString(i + 1);
            float numberX = slotX + 15 - font.width(number) * .70F;
            drawScaledString(graphics, number, numberX + .6F, slotY + 10.6F, FRAME, .70F);
            drawScaledString(graphics, number, numberX, slotY + 10, GOLD, .70F);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x(), mouseY = event.y();
        int button = event.button();
        if (!filterPanel.isOpen() && button == 0 && isOverEnergyLimitSlider(mouseX, mouseY)) {
            energyLimitDragging = true;
            energyLimitDragValue = energyLimitSliderValue(mouseX);
            return true;
        }
        if (!filterPanel.isOpen() && isOverNetworkFuelButton(mouseX, mouseY)) {
            if (button == 0) networkFuelOpen = !networkFuelOpen;
            networkFuelDragging = false;
            return true;
        }
        if (!filterPanel.isOpen() && showNetworkFuelPanel()) {
            if (button == 0 && isOverNetworkFuelSlider(mouseX, mouseY)) {
                networkFuelDragging = true;
                networkFuelDragValue = networkFuelSliderValue(mouseX);
                return true;
            }
            int x = leftPos + NETWORK_FUEL_PANEL_X, y = networkFuelPanelY();
            if (inside(mouseX, mouseY, x + NETWORK_FUEL_PANEL_W - 11, y + 3, 8, 8)) {
                networkFuelOpen = false;
                return true;
            }
            int slot = networkFuelSlotAt(mouseX, mouseY);
            if (slot >= 0) {
                ItemStack stack = button == 1 ? ItemStack.EMPTY : menu.getCarried();
                if (!stack.isEmpty() && !ExcavatorBlockEntity.isFuel(stack, minecraft.level.fuelValues())) return true;
                sendMenuButton(ExcavatorMenu.encodeNetworkFuelButton(slot, stack));
                return true;
            }
            if (insideNetworkFuelPanel(mouseX, mouseY)) return true;
            Slot playerSlot = event.hasShiftDown() ? filterInventorySlotAt(mouseX, mouseY) : null;
            if (playerSlot != null) {
                ItemStack stack = playerSlot.getItem();
                if (!stack.isEmpty() && ExcavatorBlockEntity.isFuel(stack, minecraft.level.fuelValues())) {
                    for (int i = 0; i < 3; i++) if (menu.networkFuel(i).isEmpty()) {
                        sendMenuButton(ExcavatorMenu.encodeNetworkFuelButton(i, stack));
                        return true;
                    }
                }
            }
        }
        if (filterPanel.isOpen()) {
            if (filterPanel.mouseClicked(mouseX, mouseY, button, event.hasShiftDown())) return true;
            return super.mouseClicked(event, doubleClick);
        }

        for (EditBox field : configurationFields) {
            if (field.isFocused() && !field.isMouseOver(mouseX, mouseY) && isParsableNumber(field.getValue())) {
                sendSelectionValue(field, field.getValue());
                break;
            }
        }

        boolean result = super.mouseClicked(event, doubleClick);
        for (EditBox field : configurationFields) {
            if (!field.isFocused() && isParsableNumber(field.getValue())) sendSelectionValue(field, field.getValue());
        }
        return result;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        double mouseX = event.x(), mouseY = event.y();
        if (energyLimitDragging) { energyLimitDragValue = energyLimitSliderValue(mouseX); return true; }
        if (networkFuelDragging) { networkFuelDragValue = networkFuelSliderValue(mouseX); return true; }
        if (filterPanel.isOpen() && filterInventorySlotAt(mouseX, mouseY) == null) return true;
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        double mouseX = event.x(), mouseY = event.y();
        if (energyLimitDragging) {
            energyLimitDragging = false;
            energyLimitPendingValue = energyLimitDragValue;
            sendMenuButton(ExcavatorMenu.encodeEnergyLimitButton(energyLimitPendingValue));
            return true;
        }
        if (networkFuelDragging) {
            networkFuelDragging = false;
            networkFuelPendingValue = networkFuelDragValue;
            sendMenuButton(ExcavatorMenu.encodeNetworkFuelTargetButton(networkFuelPendingValue));
            return true;
        }
        if (filterPanel.isOpen() && filterInventorySlotAt(mouseX, mouseY) == null) return true;
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int keyCode = event.key();
        if (filterPanel.isOpen()) {
            if (keyCode == 256 || minecraft.options.keyInventory.matches(event)) onClose();
            return true;
        }

        if (networkFuelOpen && keyCode == 256) { networkFuelOpen = false; networkFuelDragging = false; return true; }
        boolean handled = super.keyPressed(event);
        if (keyCode == 257 || keyCode == 335 || keyCode == 258) {
            commitFocusedField();
            return true;
        }
        return handled;
    }

    @Override
    public void removed() {
        commitFocusedField();
        super.removed();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (!filterPanel.isOpen()) {
            super.extractRenderState(graphics, mouseX, mouseY, partialTick);
            renderLockedUpgradeIndicators(graphics);
            renderUnsavedSelectionIcons(graphics);
            renderNetworkFuelButton(graphics, mouseX, mouseY);

            if (!isOverLockedUpgradeLock(mouseX, mouseY) && !isOverNetworkFuelButton(mouseX, mouseY)) extractTooltip(graphics, mouseX, mouseY);
            if (!isOverNetworkFuelButton(mouseX, mouseY)) renderEmptySlotTooltip(graphics, mouseX, mouseY);
            renderEnergyTooltip(graphics, mouseX, mouseY);
            renderRunningLimitTooltip(graphics, mouseX, mouseY);
            renderExcavationLimitTooltip(graphics, mouseX, mouseY);
            renderSolarTooltip(graphics, mouseX, mouseY);
            renderMiningPatternTooltip(graphics, mouseX, mouseY);
            renderUnsavedSelectionTooltip(graphics, mouseX, mouseY);
            renderConfigurationLockTooltip(graphics, mouseX, mouseY);
        } else {
            super.extractRenderState(graphics, -10000, -10000, partialTick);
            graphics.nextStratum();
            extractBlurredBackground(graphics);
            graphics.fill(0, 0, width, height, 0x44000000);
            filterPanel.render(graphics, font, mouseX, mouseY, partialTick);
        }

        ItemStack carried = menu.getCarried();
        boolean fuelPanelVisible = !filterPanel.isOpen() && showNetworkFuelPanel();
        if (fuelPanelVisible) renderNetworkFuelPanel(graphics, mouseX, mouseY);
        if (!carried.isEmpty() && (filterPanel.isOpen() || fuelPanelVisible)) {
            graphics.nextStratum();
            graphics.item(carried, mouseX - 8, mouseY - 8);
            graphics.itemDecorations(font, carried, mouseX - 8, mouseY - 8);
        }
        if (!filterPanel.isOpen() && isOverNetworkFuelButton(mouseX, mouseY)) graphics.setComponentTooltipForNextFrame(font, List.of(
                Component.literal("Fuel priority").withStyle(ChatFormatting.GOLD),
                Component.literal("Click to set fuel priority and buffer size.").withStyle(ChatFormatting.GRAY)
        ), mouseX, mouseY);

        if (!filterPanel.isOpen()) {
            Component conflict = carried.isEmpty() ? null : menu.getUpgradeConflictMessage(carried);
            if (conflict != null && isOverUpgradeSlot(mouseX, mouseY)
                    && !isOverLockedUpgradeLock(mouseX, mouseY)) {
                graphics.setTooltipForNextFrame(font, conflict.copy().withStyle(ChatFormatting.RED), mouseX, mouseY);
            }
        }
    }
}
