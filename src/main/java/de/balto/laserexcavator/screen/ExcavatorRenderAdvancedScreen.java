package de.balto.laserexcavator.screen;

import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import de.balto.laserexcavator.config.LaserExcavatorClientConfig.RenderPreset;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

import static de.balto.laserexcavator.screen.ExcavatorUiStyle.*;

public final class ExcavatorRenderAdvancedScreen extends Screen {
    private static final List<Group> GROUPS = List.of(
            group("General", 0,
                    ints("Render distance", "Distance in blocks where all rendering is stopped.", Impact.HIGH, LaserExcavatorClientConfig.RENDER_DISTANCE, 16, 2048),
                    ints("Ingestion budget", "Time the client is allowed to use per tick to process incoming transport packages. 0 disables it.", Impact.MEDIUM, LaserExcavatorClientConfig.VISUAL_INGESTION_BUDGET_MICROS, 0, 50000)),
            group("Lasers", 0,
                    checkbox("Lasers", "Enable laser visuals. When unchecked, laser payload bodies are skipped during decoding and active beams disappear.", Impact.MEDIUM, LaserExcavatorClientConfig.LASERS_ENABLED),
                    ints("Laser lifetime", "The time a laser is rendered. Does not change mining speed or FE use.", Impact.MEDIUM, LaserExcavatorClientConfig.LASER_VISUAL_DURATION_TICKS, 1, 200),
                    ints("Max lasers", "Maximum number of lasers rendered per excavator.", Impact.MEDIUM, LaserExcavatorClientConfig.MAX_LASERS_PER_EXCAVATOR, 1, 4096),
                    doubles("Mid LOD", "Distance where lasers switch from 3D geometry to a camera-facing three-line beam.", Impact.LOW, LaserExcavatorClientConfig.LASER_MID_LOD_DISTANCE, 16, 2048),
                    doubles("Far LOD", "Distance where lasers switch from a camera-facing three-line beam to one line.", Impact.MEDIUM, LaserExcavatorClientConfig.LASER_FAR_LOD_DISTANCE, 16, 4096)),
            group("Transport Visuals", 0,
                    checkbox("Transports", "Enable transport visuals. When unchecked, the client skips the entire transport packet body, including its item palette.", Impact.HIGH, LaserExcavatorClientConfig.TRANSPORTS_ENABLED),
                    choice("Transport style", "Enabled transports: Normal uses cubes, billboards and LOD markers; Dots uses only low-cost markers. Does not affect network decoding.", Impact.HIGH, LaserExcavatorClientConfig.TRANSPORT_MARKERS_ONLY, LaserExcavatorClientConfig.TRANSPORTS_ENABLED, "Normal", "Dots"),
                    ints("Min block light", "Minimum block-light level used for transport lighting. Changes how bright transport blocks are", Impact.NONE, LaserExcavatorClientConfig.MIN_TRANSPORT_BLOCK_LIGHT, 0, 15),
                    doubles("Block size", "Half-size of transported blocks. Larger values make cubes and block billboards bigger.", Impact.NONE, LaserExcavatorClientConfig.BLOCK_VISUAL_HALF_SIZE, .01, 2),
                    doubles("Item size", "Half-size of non-block item billboards. Larger values make transported items bigger.", Impact.NONE, LaserExcavatorClientConfig.ITEM_VISUAL_HALF_SIZE, .01, 2),
                    doubles("Marker size", "Half-size of the large untextured transport marker. Smaller markers derive their size from this value.", Impact.NONE, LaserExcavatorClientConfig.TRANSPORT_MARKER_HALF_SIZE, .01, 1),
                    doubles("Cube distance", "Distance where transported blocks switch from textured cubes to textured billboards.", Impact.HIGH, LaserExcavatorClientConfig.BILLBOARD_DISTANCE, 1, 512)),
            group("Transports", 1,
                    ints("Max transports", "Maximum number of transports rendered per excavator. New transport renderings are skipped while the limit is full.", Impact.HIGH, LaserExcavatorClientConfig.MAX_TRANSPORTS_PER_EXCAVATOR, 16, 65536),
                    doubles("Large marker dist.", "Distance where transported blocks switch from textured billboards to large untextured markers.", Impact.HIGH, LaserExcavatorClientConfig.TRANSPORT_LARGE_MARKER_DISTANCE, 16, 2048),
                    doubles("Small marker dist.", "Distance where large block markers and non-block item billboards switch to smaller markers.", Impact.MEDIUM, LaserExcavatorClientConfig.TRANSPORT_SMALL_MARKER_DISTANCE, 16, 2048),
                    doubles("Batch distance", "Distance where individual transports start being batched. Instead of rendering each transport multiple are represented by one.", Impact.HIGH, LaserExcavatorClientConfig.TRANSPORT_BATCH_DISTANCE, 16, 2048),
                    ints("Batch max", "Maximum representative transport markers per excavator at the start of the batching range.", Impact.HIGH, LaserExcavatorClientConfig.TRANSPORT_BATCH_MAX_MARKERS, 1, 2048),
                    ints("Batch min", "Minimum representative transport markers just before the maximum transport render distance.", Impact.HIGH, LaserExcavatorClientConfig.TRANSPORT_BATCH_MIN_MARKERS, 1, 1024),
                    doubles("Batch falloff", "Batching becomes more aggressive with range, this value decides how aggressive. Higher values reduce marker count more aggressively with distance.", Impact.MEDIUM, LaserExcavatorClientConfig.TRANSPORT_BATCH_FALLOFF_EXPONENT, .25, 8),
                    doubles("Transport range", "Maximum camera distance for transport rendering.", Impact.HIGH, LaserExcavatorClientConfig.TRANSPORT_MAX_RENDER_DISTANCE, 16, 4096)),
            group("Force Field", 1,
                    ints("Grid spacing", "Base spacing in blocks between force-field grid lines. Medium and far LODs increase it automatically.", Impact.LOW, LaserExcavatorClientConfig.FORCE_FIELD_GRID_SPACING, 1, 64),
                    doubles("Pillar outer", "Base offset of the four outer lines from the pillar center forming each force-field corner pillar.", Impact.NONE, LaserExcavatorClientConfig.PILLAR_OUTER_RADIUS, .005, 2),
                    doubles("Pillar core", "Base offset of the inner lines from the pillar center of full-detail force-field corner pillars.", Impact.NONE, LaserExcavatorClientConfig.PILLAR_CORE_RADIUS, .001, 1))
    );
    private static final List<Setting> SETTINGS = GROUPS.stream().flatMap(g -> g.settings.stream()).toList();

    private final Screen parent;
    private final EditBox[] fields = new EditBox[SETTINGS.size()];
    private final int[] rowX = new int[SETTINGS.size()], rowY = new int[SETTINGS.size()], groupY = new int[GROUPS.size()];
    private final double[] original = new double[SETTINGS.size()];
    private int scroll, maxScroll, contentTop, contentBottom, panelLeft, panelWidth, columnWidth;
    private boolean draggingScroll;
    private int dragOffset;
    private RenderPreset originalPreset;
    private boolean originalBreakEffects, snapshot;
    private ExcavatorStyledButton breakEffectsButton;

    public ExcavatorRenderAdvancedScreen(Screen parent) {
        super(Component.literal("Advanced Rendering"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        if (!snapshot) {
            for (int i = 0; i < SETTINGS.size(); i++) original[i] = SETTINGS.get(i).get.getAsDouble();
            originalPreset = LaserExcavatorClientConfig.renderPreset();
            originalBreakEffects = LaserExcavatorClientConfig.EMIT_VANILLA_BREAK_EFFECTS.get();
            snapshot = true;
        }
        int top = 8;
        panelWidth = Math.min(width - 20, 560);
        panelLeft = (width - panelWidth) / 2;
        columnWidth = (panelWidth - 26) / 2;
        contentTop = top + 28;
        contentBottom = height - 38;
        int[] y = {top + 31, top + 31};
        int settingIndex = 0;
        for (int g = 0; g < GROUPS.size(); g++) {
            Group group = GROUPS.get(g);
            int col = group.column, x = columnX(col);
            groupY[g] = y[col];
            y[col] += 11;
            for (Setting setting : group.settings) {
                int index = settingIndex++;
                rowX[index] = x;
                rowY[index] = y[col];
                if (setting.numeric()) {
                    EditBox box = new EditBox(font, x + columnWidth - 76, y[col], 62, 14, Component.literal(setting.name));
                    box.setValue(setting.type == SettingType.INTEGER
                            ? Integer.toString((int) Math.round(setting.get.getAsDouble())) : trim(setting.get.getAsDouble()));
                    box.setMaxLength(10);
                    box.setFilter(setting.type == SettingType.INTEGER ? s -> s.chars().allMatch(Character::isDigit) : s -> s.isEmpty() || s.matches("\\d*(\\.\\d*)?"));
                    box.setResponder(value -> update(index, box, value));
                    fields[index] = addRenderableWidget(box);
                }
                y[col] += 17;
            }
            y[col] += 5;
        }
        maxScroll = Math.max(0, Math.max(y[0], y[1]) - contentBottom + 1);
        scroll = Math.min(scroll, maxScroll);
        updateFieldPositions();
        int by = height - 30;
        breakEffectsButton = addRenderableWidget(ExcavatorStyledButton.text(
                panelLeft + 10, by, 112, 20, Component.empty(), b -> {
                    LaserExcavatorClientConfig.EMIT_VANILLA_BREAK_EFFECTS.set(!LaserExcavatorClientConfig.EMIT_VANILLA_BREAK_EFFECTS.get());
                    LaserExcavatorClientConfig.RENDER_PRESET.set(RenderPreset.CUSTOM);
                    updateToggleText();
                }
        ));
        addRenderableWidget(ExcavatorStyledButton.text(panelLeft + panelWidth - 146, by, 64, 20, Component.literal("Cancel"), b -> cancel()));
        addRenderableWidget(ExcavatorStyledButton.text(panelLeft + panelWidth - 78, by, 68, 20, Component.literal("Save"), b -> {
            LaserExcavatorClientConfig.RENDER_PRESET.set(RenderPreset.CUSTOM);
            LaserExcavatorClientConfig.saveRendering();
            minecraft.setScreen(parent);
        }));
        updateToggleText();
    }

    private int columnX(int column) { return panelLeft + 15 + column * (columnWidth + 6); }

    private void updateFieldPositions() {
        for (int i = 0; i < fields.length; i++) {
            EditBox box = fields[i];
            if (box == null) continue;
            int y = rowY[i] - scroll;
            box.setY(y);
            box.visible = y + box.getHeight() > contentTop && y < contentBottom;
        }
    }

    private void setScroll(int value) {
        scroll = Math.clamp(value, 0, maxScroll);
        updateFieldPositions();
    }

    private int thumbHeight() {
        int track = contentBottom - contentTop;
        return maxScroll == 0 ? track : Math.max(18, track * track / (track + maxScroll));
    }

    private int thumbY() {
        int range = contentBottom - contentTop - thumbHeight();
        return contentTop + Math.round(range * (scroll / (float) maxScroll));
    }

    private void update(int index, EditBox box, String value) {
        Setting setting = SETTINGS.get(index);
        try {
            double parsed = Double.parseDouble(value);
            if (parsed < setting.min || parsed > setting.max) throw new NumberFormatException();
            setting.set.accept(setting.type == SettingType.INTEGER ? Math.rint(parsed) : parsed);
            box.setTextColor(TEXT);
            LaserExcavatorClientConfig.RENDER_PRESET.set(RenderPreset.CUSTOM);
        } catch (NumberFormatException ignored) { box.setTextColor(ERROR); }
    }

    private void updateToggleText() {
        breakEffectsButton.setMessage(Component.literal("Break effects: " + (LaserExcavatorClientConfig.EMIT_VANILLA_BREAK_EFFECTS.get() ? "On" : "Off")));
    }

    private void cancel() {
        for (int i = 0; i < SETTINGS.size(); i++) SETTINGS.get(i).set.accept(original[i]);
        LaserExcavatorClientConfig.EMIT_VANILLA_BREAK_EFFECTS.set(originalBreakEffects);
        LaserExcavatorClientConfig.RENDER_PRESET.set(originalPreset);
        minecraft.setScreen(parent);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == 256 || minecraft.options.keyInventory.matches(event)) {
            LaserExcavatorClientConfig.saveRendering();
            if (parent instanceof ExcavatorRenderSettingsScreen settings) settings.closeExcavatorMenu();
            else minecraft.setScreen(null);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() { cancel(); }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {}

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int top = 8, bottom = height - 6;
        graphics.fill(0, 0, width, height, 0x33000000);
        drawPanel(graphics, panelLeft, top, panelLeft + panelWidth, bottom, 1, SCREEN_BG);
        graphics.fill(panelLeft + 1, top + 1, panelLeft + panelWidth - 1, top + 22, PANEL_HEADER);
        graphics.fill(panelLeft + 7, contentTop, panelLeft + 12 + columnWidth, contentBottom, PANEL_INNER);
        graphics.fill(panelLeft + 14 + columnWidth, contentTop, panelLeft + panelWidth - 7, contentBottom, PANEL_INNER);
        graphics.centeredText(font, title, width / 2, top + 7, TEXT);
        graphics.text(font, "Changes apply live", panelLeft + 10, top + 7, ACCENT, false);

        graphics.enableScissor(panelLeft + 7, contentTop, panelLeft + panelWidth - 7, contentBottom);
        for (int g = 0; g < GROUPS.size(); g++) {
            Group group = GROUPS.get(g);
            int x = columnX(group.column), y = groupY[g] - scroll;
            drawScaledString(graphics, font, group.name, x, y, ACCENT, .85F);
            int lineEnd = x + columnWidth - 14;
            graphics.fill(x + (int) (font.width(group.name) * .85F) + 5, y + 3, lineEnd, y + 4, ACCENT_DIM);
        }
        for (int i = 0; i < SETTINGS.size(); i++) {
            Setting setting = SETTINGS.get(i);
            int x = rowX[i], y = rowY[i] - scroll;
            boolean hovered = rowHovered(mouseX, mouseY, i);
            graphics.fill(x, y + 4, x + 6, y + 10, DIVIDER);
            graphics.fill(x + 1, y + 5, x + 5, y + 9, setting.impact.color);
            int color = !setting.enabled() ? BUTTON_DISABLED_TEXT
                    : setting.type == SettingType.INTEGER || setting.type == SettingType.DOUBLE ? MUTED
                    : hovered ? TEXT : MUTED;
            graphics.text(font, setting.name, x + 9, y + 3, color, false);
            switch (setting.type) {
                case INTEGER, DOUBLE -> {
                    EditBox box = fields[i];
                    if (box.visible) box.extractRenderState(graphics, mouseX, mouseY, partialTick);
                }
                case CHECKBOX -> drawCheckbox(graphics, x, y, setting.checked(), hovered);
                case CHOICE -> drawChoice(graphics, x, y, setting, hovered);
            }
        }
        graphics.disableScissor();

        boolean[] visible = new boolean[fields.length];
        for (int i = 0; i < fields.length; i++) {
            if (fields[i] == null) continue;
            visible[i] = fields[i].visible;
            fields[i].visible = false;
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        for (int i = 0; i < fields.length; i++) if (fields[i] != null) fields[i].visible = visible[i];

        if (maxScroll > 0) {
            int x = panelLeft + panelWidth - 11, ty = thumbY(), th = thumbHeight();
            graphics.fill(x, contentTop + 2, x + 4, contentBottom - 2, 0x662A3542);
            graphics.fill(x, ty + 2, x + 4, ty + th - 2, draggingScroll ? 0xFF9CE6FF : ACCENT);
        }

        Impact hoveredImpact = hoveredImpact(mouseX, mouseY);
        Setting hovered = hoveredSetting(mouseX, mouseY);
        if (hoveredImpact != null) graphics.setTooltipForNextFrame(font, Component.literal(hoveredImpact.tooltip), mouseX, mouseY);
        else if (hovered != null) graphics.setTooltipForNextFrame(font, font.split(settingTooltip(hovered), 260), mouseX, mouseY);
        else if (breakEffectsButton.isHovered()) graphics.setTooltipForNextFrame(font, font.split(Component.literal("Play vanilla block-break sounds and particles locally when excavator removals reach this client."), 260), mouseX, mouseY);
    }

    private Impact hoveredImpact(int mouseX, int mouseY) {
        if (mouseY < contentTop || mouseY >= contentBottom) return null;
        for (int i = 0; i < SETTINGS.size(); i++) {
            int y = rowY[i] - scroll;
            if (inside(mouseX, mouseY, rowX[i], y + 4, 6, 6))
                return SETTINGS.get(i).impact;
        }
        return null;
    }

    private Setting hoveredSetting(int mouseX, int mouseY) {
        if (mouseY < contentTop || mouseY >= contentBottom) return null;
        for (int i = 0; i < SETTINGS.size(); i++) {
            Setting setting = SETTINGS.get(i);
            if (setting.numeric()) {
                int y = rowY[i] - scroll;
                if (mouseY < y - 1 || mouseY >= y + 15) continue;
                int labelX = rowX[i] + 9, labelEnd = labelX + font.width(setting.name) + 4;
                EditBox box = fields[i];
                if (mouseX >= labelX && mouseX < labelEnd || mouseX >= box.getX() - 2 && mouseX < box.getX() + box.getWidth() + 2)
                    return setting;
            } else if (rowHovered(mouseX, mouseY, i)) return setting;
        }
        return null;
    }

    private boolean rowHovered(double mouseX, double mouseY, int index) {
        int y = rowY[index] - scroll;
        return mouseY >= contentTop && mouseY < contentBottom
                && inside(mouseX, mouseY, rowX[index], y, columnWidth - 12, 15);
    }

    private void drawCheckbox(GuiGraphicsExtractor graphics, int x, int y, boolean checked, boolean hovered) {
        int bx = x + columnWidth - 26, by = y + 2;
        graphics.fill(bx, by, bx + 12, by + 12, hovered ? ACCENT : DIVIDER);
        graphics.fill(bx + 1, by + 1, bx + 11, by + 11, PANEL_INNER);
        if (checked) {
            for (int i = 0; i < 6; i++) {
                graphics.fill(bx + 3 + i, by + 3 + i, bx + 4 + i, by + 4 + i, ACCENT);
                graphics.fill(bx + 8 - i, by + 3 + i, bx + 9 - i, by + 4 + i, ACCENT);
            }
        }
    }

    private void drawChoice(GuiGraphicsExtractor graphics, int x, int y, Setting setting, boolean hovered) {
        boolean enabled = setting.enabled();
        int bx = x + columnWidth - 76;
        graphics.fill(bx, y, bx + 62, y + 14, enabled && hovered ? ACCENT : DIVIDER);
        graphics.fill(bx + 1, y + 1, bx + 61, y + 13, enabled ? PANEL_INNER : BUTTON_DISABLED);
        graphics.text(font, setting.options[setting.checked() ? 1 : 0], bx + 5, y + 3, enabled ? TEXT : BUTTON_DISABLED_TEXT, false);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (inside(mouseX, mouseY, panelLeft + 7, contentTop, panelWidth - 14, contentBottom - contentTop)) {
            setScroll(scroll - (int) Math.round(deltaY * 24));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x(), mouseY = event.y();
        int button = event.button();
        if (button == 0) {
            for (int i = 0; i < SETTINGS.size(); i++) {
                Setting setting = SETTINGS.get(i);
                if (!setting.numeric() && setting.enabled() && rowHovered(mouseX, mouseY, i)) {
                    setting.set.accept(setting.checked() ? 0 : 1);
                    LaserExcavatorClientConfig.RENDER_PRESET.set(RenderPreset.CUSTOM);
                    return true;
                }
            }
        }
        int x = panelLeft + panelWidth - 13;
        if (button == 0 && maxScroll > 0 && mouseX >= x && mouseX < x + 8 && mouseY >= contentTop && mouseY < contentBottom) {
            int ty = thumbY(), th = thumbHeight();
            if (mouseY >= ty && mouseY < ty + th) dragOffset = (int) mouseY - ty;
            else {
                dragOffset = th / 2;
                scrollFromThumb((int) mouseY - dragOffset);
            }
            draggingScroll = true;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        double mouseY = event.y();
        if (draggingScroll && event.button() == 0) {
            scrollFromThumb((int) mouseY - dragOffset);
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0 && draggingScroll) {
            draggingScroll = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    private void scrollFromThumb(int y) {
        int range = contentBottom - contentTop - thumbHeight();
        if (range <= 0) setScroll(0);
        else setScroll(Math.round(maxScroll * ((Math.clamp(y, contentTop, contentTop + range) - contentTop) / (float) range)));
    }

    private static Component settingTooltip(Setting setting) {
        if (!setting.numeric()) return Component.literal(setting.tooltip);
        return Component.literal(setting.tooltip + "\nMin: " + trim(setting.min) + "   Max: " + trim(setting.max));
    }

    private static String trim(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }

    private static Group group(String name, int column, Setting... settings) { return new Group(name, column, List.of(settings)); }
    private static Setting ints(String name, String tooltip, Impact impact, ModConfigSpec.IntValue value, double min, double max) {
        return new Setting(name, tooltip, impact, SettingType.INTEGER, min, max, value::get, v -> value.set((int) Math.round(v)), null, null);
    }
    private static Setting doubles(String name, String tooltip, Impact impact, ModConfigSpec.DoubleValue value, double min, double max) {
        return new Setting(name, tooltip, impact, SettingType.DOUBLE, min, max, value::get, value::set, null, null);
    }
    private static Setting checkbox(String name, String tooltip, Impact impact, ModConfigSpec.BooleanValue value) {
        return new Setting(name, tooltip, impact, SettingType.CHECKBOX, 0, 1, () -> value.get() ? 1 : 0, v -> value.set(v != 0), null, null);
    }
    private static Setting choice(String name, String tooltip, Impact impact, ModConfigSpec.BooleanValue value,
                                  ModConfigSpec.BooleanValue enabled, String offLabel, String onLabel) {
        return new Setting(name, tooltip, impact, SettingType.CHOICE, 0, 1, () -> value.get() ? 1 : 0,
                v -> value.set(v != 0), enabled::get, new String[]{offLabel, onLabel});
    }
    private enum SettingType { INTEGER, DOUBLE, CHECKBOX, CHOICE }
    private enum Impact {
        NONE("No Impact", 0xFF050607), LOW("Low Impact", GOOD), MEDIUM("Medium Impact", WARNING), HIGH("High Impact", ERROR);

        private final String tooltip;
        private final int color;

        Impact(String tooltip, int color) {
            this.tooltip = tooltip;
            this.color = color;
        }
    }
    private record Group(String name, int column, List<Setting> settings) {}
    private record Setting(String name, String tooltip, Impact impact, SettingType type, double min, double max,
                           DoubleSupplier get, DoubleConsumer set, BooleanSupplier active, String[] options) {
        boolean numeric() { return type == SettingType.INTEGER || type == SettingType.DOUBLE; }
        boolean checked() { return get.getAsDouble() != 0; }
        boolean enabled() { return active == null || active.getAsBoolean(); }
    }
}
