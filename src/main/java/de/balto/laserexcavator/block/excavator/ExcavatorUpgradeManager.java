package de.balto.laserexcavator.block.excavator;

import de.balto.laserexcavator.compat.DynamicTreesCompat;
import de.balto.laserexcavator.integration.storage.NetworkStorage;
import de.balto.laserexcavator.config.LaserExcavatorConfig;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import de.balto.laserexcavator.item.upgrade.ExcavatorUpgradeItem;
import de.balto.laserexcavator.item.upgrade.ExcavatorUpgradeType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/**
 * Owns the upgrade inventory, cached upgrade tiers, block filter and cached loot
 * tool used by the excavator. Changes are reported back to the block entity so
 * selection/excavation state can be invalidated only when necessary.
 */
public final class ExcavatorUpgradeManager {
    private static final String TAG_BLOCK_FILTER = "BlockFilter";
    private static final String TAG_FILTER_SLOT_PREFIX = "Slot";
    private static final String TAG_FILTER_WHITELIST = "Whitelist";

    /** An eighth compatibility storage slot preserves an item stored in that slot when loading save data. */
    public static final int STORED_UPGRADE_SLOTS = 8;
    public static final int MAX_UPGRADE_SLOTS = 7;
    public static final int MAX_FILTER_SLOTS = 16;

    public enum TargetHandling {
        NORMAL,
        FILTERED,
        IGNORED
    }

    private final BooleanSupplier levelAvailableSupplier;
    private final BooleanSupplier busySupplier;
    private final BooleanSupplier excavationInitializedSupplier;
    private final Runnable configurationChanged;
    private final Runnable clampSelectionToAreaUpgrade;
    private final IntConsumer solarTierChanged;
    private final Runnable changeListener;
    private final Runnable syncChangeListener;

    private final int[] cachedUpgradeTiers = new int[ExcavatorUpgradeType.values().length];
    private final Block[] filteredBlocks = new Block[MAX_FILTER_SLOTS];
    private boolean filterWhitelist;

    /**
     * Hot-path block lookup for the filter. Blocks are registry singletons, so identity
     * semantics are exactly what we want and avoid hashing ResourceLocations or scanning
     * up to sixteen slots for every target/state lookup. The set is rebuilt only when
     * the filter contents or the installed filter tier changes.
     */
    private final Set<Block> filteredBlockLookup = Collections.newSetFromMap(new IdentityHashMap<>());
    private int cachedFilterCapacity;
    private int cachedActiveSlotCount = -1;
    private ItemStack cachedLootTool = ItemStack.EMPTY;
    private ItemStack cachedFilterSilkTouchTool = ItemStack.EMPTY;
    private int cachedLootToolLuckLevel = -1;
    private boolean cachedLootToolSilkTouch;

    private static final boolean DYNAMIC_TREES_LOADED = ModList.get().isLoaded("dynamictrees");

    /** Upgrade inventory; not exposed to pipes. */
    private final ItemStackHandler inventory = new ItemStackHandler(STORED_UPGRADE_SLOTS) {
        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return canInstall(slot, stack);
        }

        @Override
        public int getSlotLimit(int slot) {
            return 1;
        }

        @Override
        protected void onContentsChanged(int slot) {
            int previousMaxArea = maxHorizontalSize();
            int previousFilterTier = tier(ExcavatorUpgradeType.FILTER);
            boolean previousFluidIgnore = hasFluidIgnore();
            refreshCache();

            if (levelAvailableSupplier.getAsBoolean() && !busySupplier.getAsBoolean()) {
                boolean filterChanged = previousFilterTier != tier(ExcavatorUpgradeType.FILTER);
                boolean fluidIgnoreChanged = previousFluidIgnore != hasFluidIgnore();
                if ((filterChanged || fluidIgnoreChanged) && excavationInitializedSupplier.getAsBoolean()) {
                    configurationChanged.run();
                    return;
                }
                if (maxHorizontalSize() < previousMaxArea) {
                    clampSelectionToAreaUpgrade.run();
                }
            }
            changeListener.run();
        }
    };

    public ExcavatorUpgradeManager(
            BooleanSupplier levelAvailableSupplier,
            BooleanSupplier busySupplier,
            BooleanSupplier excavationInitializedSupplier,
            Runnable configurationChanged,
            Runnable clampSelectionToAreaUpgrade,
            IntConsumer solarTierChanged,
            Runnable changeListener,
            Runnable syncChangeListener
    ) {
        this.levelAvailableSupplier = levelAvailableSupplier;
        this.busySupplier = busySupplier;
        this.excavationInitializedSupplier = excavationInitializedSupplier;
        this.configurationChanged = configurationChanged;
        this.clampSelectionToAreaUpgrade = clampSelectionToAreaUpgrade;
        this.solarTierChanged = solarTierChanged;
        this.changeListener = changeListener;
        this.syncChangeListener = syncChangeListener;
    }

    public ItemStackHandler inventory() {
        return inventory;
    }

    public int activeSlotCount() {
        return Math.min(MAX_UPGRADE_SLOTS, LaserExcavatorConfig.upgradeSlotCount());
    }

    public static boolean isExcavatorUpgrade(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof ExcavatorUpgradeItem;
    }

    public static @Nullable ExcavatorUpgradeType upgradeType(ItemStack stack) {
        return stack.getItem() instanceof ExcavatorUpgradeItem upgrade
                ? upgrade.getUpgradeType()
                : null;
    }

    /** Upgrades that can change immediately without invalidating the scanned excavation area. */
    public static boolean isHotSwappable(@Nullable ExcavatorUpgradeType type) {
        if (type == null) return false;
        return switch (type) {
            case SPEED, AUTO_SMELTING, LUCK, SILK_TOUCH, ENERGY_EFFICIENCY, NETHER_COOLING, SOLAR -> true;
            case AREA, FILTER, FLUID_IGNORE, STORAGE_NETWORK -> false;
        };
    }

    public boolean canInstall(int slot, ItemStack stack) {
        ExcavatorUpgradeType type = upgradeType(stack);
        int activeSlots = activeSlotCount();
        if (type == null || slot < 0 || slot >= activeSlots || type == ExcavatorUpgradeType.STORAGE_NETWORK && !NetworkStorage.available()) return false;

        for (int other = 0; other < activeSlots; other++) {
            if (other == slot) continue;
            ExcavatorUpgradeType installed = upgradeType(inventory.getStackInSlot(other));
            if (installed == type || upgradesConflict(type, installed)) return false;
        }
        return true;
    }

    public static boolean upgradesConflict(@Nullable ExcavatorUpgradeType first, @Nullable ExcavatorUpgradeType second) {
        if (first == null || second == null) return false;
        return (first == ExcavatorUpgradeType.SILK_TOUCH
                && (second == ExcavatorUpgradeType.LUCK || second == ExcavatorUpgradeType.AUTO_SMELTING))
                || (second == ExcavatorUpgradeType.SILK_TOUCH
                && (first == ExcavatorUpgradeType.LUCK || first == ExcavatorUpgradeType.AUTO_SMELTING));
    }

    public int tier(ExcavatorUpgradeType type) {
        ensureActiveSlotCountCurrent();
        return cachedUpgradeTiers[type.ordinal()];
    }

    public int speedTier() {
        return tier(ExcavatorUpgradeType.SPEED);
    }

    public boolean hasAutoSmelting() {
        return tier(ExcavatorUpgradeType.AUTO_SMELTING) > 0
                && LaserExcavatorConfig.AUTO_SMELTING_ENABLED.get();
    }

    public int luckTier() {
        return tier(ExcavatorUpgradeType.LUCK);
    }

    public int luckLevel() {
        return LaserExcavatorConfig.luckLevel(tier(ExcavatorUpgradeType.LUCK));
    }

    public boolean hasSilkTouch() {
        return tier(ExcavatorUpgradeType.SILK_TOUCH) > 0
                && LaserExcavatorConfig.SILK_TOUCH_ENABLED.get();
    }

    public boolean hasFluidIgnore() {
        return tier(ExcavatorUpgradeType.FLUID_IGNORE) > 0;
    }

    public boolean hasNetherCooling() {
        return tier(ExcavatorUpgradeType.NETHER_COOLING) > 0;
    }

    public int solarTier() {
        return tier(ExcavatorUpgradeType.SOLAR);
    }

    public boolean hasStorageNetwork() { return tier(ExcavatorUpgradeType.STORAGE_NETWORK) > 0 && NetworkStorage.available(); }

    public boolean hasConfiguredFilter() {
        ensureActiveSlotCountCurrent();
        return cachedFilterCapacity > 0 && !filteredBlockLookup.isEmpty();
    }

    public int filterCapacity() {
        ensureActiveSlotCountCurrent();
        return cachedFilterCapacity;
    }

    public int maxHorizontalSize() {
        return LaserExcavatorConfig.areaSize(tier(ExcavatorUpgradeType.AREA));
    }

    public void refreshCache() {
        int previousSolarTier = cachedUpgradeTiers[ExcavatorUpgradeType.SOLAR.ordinal()];
        Arrays.fill(cachedUpgradeTiers, 0);

        int activeSlots = activeSlotCount();
        cachedActiveSlotCount = activeSlots;
        for (int slot = 0; slot < activeSlots; slot++) {
            if (!(inventory.getStackInSlot(slot).getItem() instanceof ExcavatorUpgradeItem upgrade)) continue;
            int index = upgrade.getUpgradeType().ordinal();
            cachedUpgradeTiers[index] = Math.max(cachedUpgradeTiers[index], upgrade.getTier());
        }

        int solarTier = cachedUpgradeTiers[ExcavatorUpgradeType.SOLAR.ordinal()];
        if (solarTier != previousSolarTier) solarTierChanged.accept(solarTier);
        cachedFilterCapacity = LaserExcavatorConfig.filterCapacity(tier(ExcavatorUpgradeType.FILTER));
        rebuildFilterLookup();
        cachedLootTool = ItemStack.EMPTY;
    }

    private void ensureActiveSlotCountCurrent() {
        if (cachedActiveSlotCount != activeSlotCount()) {
            refreshCache();
        }
    }

    public @Nullable Block filterBlock(int slot) {
        return slot >= 0 && slot < MAX_FILTER_SLOTS ? filteredBlocks[slot] : null;
    }

    public int filterBlockRegistryId(int slot) {
        Block block = filterBlock(slot);
        return block == null ? -1 : BuiltInRegistries.BLOCK.getId(block);
    }

    public boolean setFilterBlock(int slot, @Nullable Block block) {
        int capacity = filterCapacity();
        if (slot < 0 || slot >= capacity || busySupplier.getAsBoolean()) return false;
        if (filteredBlocks[slot] == block) return true;
        if (block != null) {
            for (int i = 0; i < capacity; i++) {
                if (i != slot && filteredBlocks[i] == block) return false;
            }
        }
        filteredBlocks[slot] = block;
        rebuildFilterLookup();
        filterChanged();
        return true;
    }

    public boolean isFilterWhitelist() { return filterWhitelist; }

    public boolean setFilterWhitelist(boolean whitelist) {
        if (busySupplier.getAsBoolean()) return false;
        if (filterWhitelist == whitelist) return true;
        filterWhitelist = whitelist;
        filterChanged();
        return true;
    }

    private void filterChanged() {
        if (excavationInitializedSupplier.getAsBoolean()) configurationChanged.run();
        else syncChangeListener.run();
    }

    private void rebuildFilterLookup() {
        filteredBlockLookup.clear();
        int capacity = Math.min(cachedFilterCapacity, MAX_FILTER_SLOTS);
        for (int i = 0; i < capacity; i++) {
            Block filtered = filteredBlocks[i];
            if (filtered != null) filteredBlockLookup.add(filtered);
        }
    }

    private boolean isFilteredBlock(ServerLevel level, BlockPos pos, BlockState state) {
        if (filteredBlockLookup.isEmpty()) return filterWhitelist;
        long profile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.FILTER_MATCHING);
        try {
            Block block = state.getBlock();
            boolean match = filteredBlockLookup.contains(block);
            if (!match && DYNAMIC_TREES_LOADED) {
                Block primitiveLog = DynamicTreesCompat.getPrimitiveLog(block);
                match = primitiveLog != null && filteredBlockLookup.contains(primitiveLog);
            }
            if (!match) {
                Block equivalent = ExcavatorLootCache.getSilkTouchFilterEquivalent(level, pos, state, silkTouchTool(level));
                match = equivalent != null && filteredBlockLookup.contains(equivalent);
            }
            return filterWhitelist != match;
        } finally {
            ExcavatorProfiler.end(ExcavatorProfiler.Section.FILTER_MATCHING, profile);
        }
    }

    public boolean isDefinitelyFilteredPaletteState(BlockState state) {
        if (filteredBlockLookup.isEmpty()) return filterWhitelist;
        if (filterWhitelist) return false;
        Block block = state.getBlock();
        if (filteredBlockLookup.contains(block)) return true;
        if (!DYNAMIC_TREES_LOADED) return false;
        Block primitiveLog = DynamicTreesCompat.getPrimitiveLog(block);
        return primitiveLog != null && filteredBlockLookup.contains(primitiveLog);
    }

    public boolean isFilteredBlockForTargetScan(ServerLevel level, BlockPos pos, BlockState state) {
        return isFilteredBlock(level, pos, state);
    }

    private ItemStack silkTouchTool(ServerLevel level) {
        if (!cachedFilterSilkTouchTool.isEmpty()) {
            return cachedFilterSilkTouchTool;
        }

        ItemStack tool = new ItemStack(Items.NETHERITE_PICKAXE);
        tool.enchant(level.registryAccess().holderOrThrow(Enchantments.SILK_TOUCH), 1);
        cachedFilterSilkTouchTool = tool;
        return tool;
    }

    public static boolean isFluidBlock(BlockState state) {
        // Include normal LiquidBlock implementations and custom/modded blocks
        // whose default state is intrinsically a fluid. Waterlogged solid blocks
        // are intentionally not treated as fluid blocks.
        return state.getBlock() instanceof LiquidBlock || !state.getBlock().defaultBlockState().getFluidState().isEmpty();
    }

    public boolean fluidIgnoreForTargetScan() {
        ensureActiveSlotCountCurrent();
        return cachedUpgradeTiers[ExcavatorUpgradeType.FLUID_IGNORE.ordinal()] > 0;
    }

    /**
     * Only upgrades that change target eligibility need their own private cursor map.
     * Fortune, silk touch, smelting, speed and energy upgrades only change processing
     * or drops and can safely share the same world-column cursor.
     */
    public boolean usesSharedColumnHeights() {
        return tier(ExcavatorUpgradeType.FILTER) <= 0
                && tier(ExcavatorUpgradeType.FLUID_IGNORE) <= 0;
    }

    public ItemStack excavationTool(ServerLevel level) {
        int luckLevel = luckLevel();
        boolean silkTouch = hasSilkTouch();
        if (!cachedLootTool.isEmpty()
                && cachedLootToolLuckLevel == luckLevel
                && cachedLootToolSilkTouch == silkTouch) {
            return cachedLootTool;
        }

        ItemStack tool = new ItemStack(Items.NETHERITE_PICKAXE);
        if (silkTouch) {
            tool.enchant(level.registryAccess().holderOrThrow(Enchantments.SILK_TOUCH), 1);
        } else if (luckLevel > 0) {
            tool.enchant(level.registryAccess().holderOrThrow(Enchantments.FORTUNE), luckLevel);
        }
        cachedLootTool = tool;
        cachedLootToolLuckLevel = luckLevel;
        cachedLootToolSilkTouch = silkTouch;
        return cachedLootTool;
    }

    public void saveFilter(CompoundTag tag) {
        CompoundTag filterTag = new CompoundTag();
        for (int i = 0; i < MAX_FILTER_SLOTS; i++) {
            Block block = filteredBlocks[i];
            if (block != null) {
                filterTag.putString(TAG_FILTER_SLOT_PREFIX + i, BuiltInRegistries.BLOCK.getKey(block).toString());
            }
        }
        filterTag.putBoolean(TAG_FILTER_WHITELIST, filterWhitelist);
        tag.put(TAG_BLOCK_FILTER, filterTag);
    }

    public void loadFilter(CompoundTag tag) {
        Arrays.fill(filteredBlocks, null);
        filterWhitelist = false;
        if (tag.contains(TAG_BLOCK_FILTER, Tag.TAG_COMPOUND)) {
            CompoundTag filterTag = tag.getCompound(TAG_BLOCK_FILTER);
            filterWhitelist = filterTag.getBoolean(TAG_FILTER_WHITELIST);
            for (int i = 0; i < MAX_FILTER_SLOTS; i++) {
                String raw = filterTag.getString(TAG_FILTER_SLOT_PREFIX + i);
                if (raw.isBlank()) continue;
                ResourceLocation id = ResourceLocation.tryParse(raw);
                if (id != null) {
                    int filterSlot = i;
                    BuiltInRegistries.BLOCK.getOptional(id)
                            .ifPresent(block -> filteredBlocks[filterSlot] = block);
                }
            }
        }
        rebuildFilterLookup();
    }

    public void deserializeInventory(CompoundTag inventoryTag, HolderLookup.Provider registries) {
        inventory.deserializeNBT(registries, inventoryTag);
        refreshCache();
    }
}