package de.balto.laserexcavator.block.blockentities;

import de.balto.laserexcavator.block.excavator.ExcavationScanner;
import de.balto.laserexcavator.block.excavator.ExcavatorArea;
import de.balto.laserexcavator.block.excavator.ExcavatorRunningLimits;
import de.balto.laserexcavator.block.excavator.ExcavatorTransferItemHandler;
import de.balto.laserexcavator.block.excavator.ExcavatorAutoSmelter;
import de.balto.laserexcavator.block.excavator.ExcavatorLootCache;
import de.balto.laserexcavator.block.excavator.ExcavatorFastBlockRemoval;
import de.balto.laserexcavator.block.excavator.ExcavatorFluidProtection;
import de.balto.laserexcavator.block.excavator.ExcavatorDeliveryManager;
import de.balto.laserexcavator.block.excavator.ExcavatorEnergyStorage;
import de.balto.laserexcavator.block.excavator.ExcavatorFuelManager;
import de.balto.laserexcavator.block.excavator.ExcavatorColumnState;
import de.balto.laserexcavator.block.excavator.ExcavatorExcavationPattern;
import de.balto.laserexcavator.block.excavator.ExcavatorLayerTargetQueue;
import de.balto.laserexcavator.block.excavator.ExcavatorUpgradeManager;
import de.balto.laserexcavator.block.excavator.ExcavatorBlock;
import de.balto.laserexcavator.block.excavator.ExcavatorBlockSyncBatcher;
import de.balto.laserexcavator.block.excavator.ExcavatorScanState;
import de.balto.laserexcavator.client.renderer.ExcavatorForceFieldManager;
import de.balto.laserexcavator.client.renderer.ExcavatorForceFieldStore;
import de.balto.laserexcavator.block.excavator.ExcavatorSolarManager;
import de.balto.laserexcavator.block.excavator.ExcavatorSharedColumnHeights;
import de.balto.laserexcavator.block.excavator.ExcavatorWorkPhase;
import de.balto.laserexcavator.screen.ExcavatorMenu;
import de.balto.laserexcavator.integration.storage.NetworkStorage;
import de.balto.laserexcavator.integration.storage.AeStorageLink;
import de.balto.laserexcavator.integration.storage.RsStorageLink;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import de.balto.laserexcavator.item.upgrade.ExcavatorUpgradeType;
import de.balto.laserexcavator.network.excavator.ExcavatorNetworking;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import de.balto.laserexcavator.config.LaserExcavatorConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import static de.balto.laserexcavator.block.excavator.ExcavatorUpgradeManager.isFluidBlock;

public class ExcavatorBlockEntity extends BlockEntity implements MenuProvider {
    private static final int PERSISTENCE_VERSION = 3;

    private static final String TAG_DATA_VERSION = "DataVersion";
    private static final String TAG_SAVED_GAME_TIME = "SavedGameTime";
    private static final String TAG_SELECTION_WIDTH = "SelectionWidth";
    private static final String TAG_SELECTION_HEIGHT = "SelectionHeight";
    private static final String TAG_SELECTION_LENGTH = "SelectionLength";
    private static final String TAG_SCAN_STATE = "ScanState";
    private static final String TAG_EXCAVATION_PATTERN = "ExcavationPattern";
    private static final String TAG_SCAN_INDEX = "ScanIndex";
    private static final String TAG_HIGHEST_SURFACE_Y = "HighestSurfaceY";
    private static final String TAG_BLOCKS_EXCAVATED = "BlocksExcavated";
    private static final String TAG_ACTIVE_COLUMN_COUNT = "ActiveColumnCount";
    private static final String TAG_PENDING_ITEM_COUNT = "PendingItemCount";
    private static final String TAG_WORK_PHASE = "WorkPhase";
    private static final String TAG_PHASE_START_GAME_TIME = "PhaseStartGameTime";
    private static final String TAG_LASER_POWERED_TICKS = "LaserPoweredTicks";
    private static final String TAG_LASER_ENERGY_SPENT = "LaserEnergySpent";
    private static final String TAG_NEXT_LASER_READY_TICK = "NextLaserReadyTick";
    private static final String TAG_FILTER_SKIP_COOLDOWN_END_TICK = "FilterSkipCooldownEndTick";
    private static final String TAG_ACTIVE_TARGET = "ActiveTarget";
    private static final String TAG_ACTIVE_TARGET_BLOCK = "ActiveTargetBlock";
    private static final String TAG_SURFACE_HEIGHTS = "SurfaceHeights";
    private static final String TAG_CURRENT_HEIGHTS = "CurrentHeights";
    private static final String TAG_ACTIVE_COLUMNS = "ActiveColumns";
    private static final String TAG_EXCAVATION_INITIALIZED = "ExcavationInitialized";
    private static final String TAG_OUTPUT_INVENTORY = "OutputInventory";
    private static final String TAG_UPGRADE_INVENTORY = "UpgradeInventory";
    private static final String TAG_ENERGY = "Energy";
    private static final String TAG_CLIENT_SYNC_ONLY = "ClientSyncOnly";
    private static final String TAG_INVENTORY_SIZE = "Size";
    public static final int UPGRADE_SLOTS = ExcavatorUpgradeManager.MAX_UPGRADE_SLOTS;

    public static final int MAX_FILTER_SLOTS = ExcavatorUpgradeManager.MAX_FILTER_SLOTS;

    public static final int OUTPUT_COLUMNS = 9;
    public static final int OUTPUT_ROWS = 3;
    public static final int OUTPUT_SLOTS = OUTPUT_COLUMNS * OUTPUT_ROWS;

    private ExcavatorDeliveryManager deliveries;
    private int syncedPendingDeliveryCount;
    private final Item[] networkFuels = {Items.AIR, Items.AIR, Items.AIR};
    private int networkFuelTarget = 1;
    private final NetworkStorage networkStorage = new NetworkStorage(this);

    private long lastStorageWaitCheckedRevision = -1L;

    /**
     * Transient target and drops saved on storage backpressure. Retry the same shot when space returns;
     * after reload, reselect the target.
     */
    private @Nullable BlockPos storageBlockedTarget;
    private int storageBlockedColumnIndex = -1;
    private @Nullable BlockState storageBlockedState;
    private List<ItemStack> storageBlockedDrops = List.of();

    private int selectionWidth = LaserExcavatorConfig.clampSelectionSize(LaserExcavatorConfig.DEFAULT_WIDTH.get(), LaserExcavatorConfig.areaSize(0));
    private int selectionHeight = LaserExcavatorConfig.clampSelectionSize(LaserExcavatorConfig.DEFAULT_HEIGHT.get(), LaserExcavatorConfig.MAX_VERTICAL_SIZE.get());
    private int selectionLength = LaserExcavatorConfig.clampSelectionSize(LaserExcavatorConfig.DEFAULT_LENGTH.get(), LaserExcavatorConfig.areaSize(0));

    private ExcavatorScanState scanState = ExcavatorScanState.IDLE;
    private final ExcavatorColumnState columns = new ExcavatorColumnState();
    private final ExcavatorLayerTargetQueue layerTargetQueue = new ExcavatorLayerTargetQueue();
    private ExcavatorExcavationPattern excavationPattern = ExcavatorExcavationPattern.RANDOM;
    private int blocksExcavated = 0;

    private int activeColumnIndex = -1;
    private BlockPos activeTarget;

    private @Nullable Block activeTargetBlock;

    private ExcavatorWorkPhase workPhase = ExcavatorWorkPhase.NONE;
    private long phaseStartGameTime = 0L;
    /** Powered ticks accumulated by the current laser shot. Energy starvation does not advance this. */
    private int laserPoweredTicks = 0;
    /** FE already paid toward the current block. Persisted so unload/reload cannot discount a shot. */
    private int laserEnergySpent = 0;
    private long nextLaserReadyTick = Long.MIN_VALUE;
    private long loadedSavedGameTime = Long.MIN_VALUE;
    private boolean laserVisualNeedsRestart = false;
    private long filterSkipCooldownEndTick = Long.MIN_VALUE;

    // Reused mutable positions avoid short-lived BlockPos allocations.
    private final BlockPos.MutableBlockPos chunkCheckCursor = new BlockPos.MutableBlockPos();

    private @Nullable ExcavatorForceFieldStore clientForceFieldStore;

    // Cached until dimensions or facing change.
    private @Nullable ExcavatorArea cachedExcavatorArea;
    private @Nullable Direction cachedAreaFacing;
    private int cachedAreaWidth = -1;
    private int cachedAreaHeight = -1;
    private int cachedAreaLength = -1;

    private final ExcavatorUpgradeManager upgrades;
    private final ExcavatorTargetScanner targetScanner;
    private final ExcavatorFuelManager fuel;
    private final ExcavatorSolarManager solar;
    private @Nullable ExcavatorLootCache.Table lootTableCache;

    private final ItemStackHandler outputInventory = new ItemStackHandler(OUTPUT_SLOTS) {
        @Override
        protected void onContentsChanged(int slot) {
            boolean internalDeliveryChange = deliveries != null
                    && deliveries.isInternalDeliveryInsertionInProgress();
            if (deliveries != null) {
                if (internalDeliveryChange) deliveries.onInternalDeliverySlotChanged(slot);
                else deliveries.onOutputSlotChanged(slot);
            }

            // Persist due deliveries after processing the bucket; external mutations require an immediate dirty
            // mark.
            if (!internalDeliveryChange) setChanged();
        }
    };

    private final ExcavatorTransferItemHandler externalTransferOutput;
    private final ExcavatorTransferItemHandler externalTransferAutomation;

    /** External FE input only; extraction is disabled. */
    private final ExcavatorEnergyStorage energyStorage;

    private final ContainerData menuData = new ContainerData() {
        @Override
        public int get(int index) {
            return switch (index) {
                case ExcavatorMenu.DATA_WIDTH -> selectionWidth;
                case ExcavatorMenu.DATA_HEIGHT -> selectionHeight;
                case ExcavatorMenu.DATA_LENGTH -> selectionLength;
                case ExcavatorMenu.DATA_STATE -> scanState.id();
                case ExcavatorMenu.DATA_SCAN_INDEX -> columns.scanIndex();
                case ExcavatorMenu.DATA_TOTAL_COLUMNS -> getTotalColumns();
                case ExcavatorMenu.DATA_FORCE_FIELD_Y -> getForceFieldY();
                case ExcavatorMenu.DATA_BLOCKS_EXCAVATED -> blocksExcavated;
                case ExcavatorMenu.DATA_PENDING_ITEMS -> getPendingItemCount();
                case ExcavatorMenu.DATA_MAX_AREA_SIZE -> getMaxHorizontalSize();
                case ExcavatorMenu.DATA_FILTER_CAPACITY -> getFilterCapacity();
                case ExcavatorMenu.DATA_ENERGY_STORED -> getEnergyStored();
                case ExcavatorMenu.DATA_ENERGY_CAPACITY -> getEnergyCapacity();
                case ExcavatorMenu.DATA_ENERGY_LIMIT_PERCENT -> energyStorage.getChargeLimitPercent();
                case ExcavatorMenu.DATA_ENERGY_USAGE -> getCurrentEnergyUsagePerTick();
                case ExcavatorMenu.DATA_ENERGY_PER_BLOCK -> getEnergyPerBlock();
                case ExcavatorMenu.DATA_FUEL_BURN_REMAINING -> fuel.burnTicksRemaining();
                case ExcavatorMenu.DATA_FUEL_BURN_TOTAL -> fuel.burnTicksTotal();
                case ExcavatorMenu.DATA_OVERHEATING -> isOverheating() ? 1 : 0;
                case ExcavatorMenu.DATA_FILTER_WHITELIST -> isFilterWhitelist() ? 1 : 0;
                case ExcavatorMenu.DATA_SOLAR_STATUS -> solar.status();
                case ExcavatorMenu.DATA_FILTER_SKIPPING -> filterSkipCooldownEndTick != Long.MIN_VALUE && level != null && level.getGameTime() < filterSkipCooldownEndTick ? 1 : 0;
                case ExcavatorMenu.DATA_EXCAVATION_PATTERN -> excavationPattern.id();
                case ExcavatorMenu.DATA_NETWORK_ACTIVE -> hasStorageUpgrade() ? 1 : 0;
                case ExcavatorMenu.DATA_NETWORK_FUEL_TARGET -> networkFuelTarget;
                default -> {
                    int filterSlot = index - ExcavatorMenu.DATA_FILTER_START;
                    yield filterSlot >= 0 && filterSlot < MAX_FILTER_SLOTS ? getFilterBlockRegistryId(filterSlot)
                            : index >= ExcavatorMenu.DATA_NETWORK_FUEL_START && index < ExcavatorMenu.DATA_NETWORK_FUEL_START + 3
                            ? BuiltInRegistries.ITEM.getId(networkFuels[index - ExcavatorMenu.DATA_NETWORK_FUEL_START]) : 0;
                }
            };
        }

        @Override
        public void set(int index, int value) {
            switch (index) {
                case ExcavatorMenu.DATA_WIDTH -> setSelectionWidth(value);
                case ExcavatorMenu.DATA_HEIGHT -> setSelectionHeight(value);
                case ExcavatorMenu.DATA_LENGTH -> setSelectionLength(value);
            }
        }

        @Override
        public int getCount() {
            return ExcavatorMenu.DATA_COUNT;
        }
    };

    public ExcavatorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.EXCAVATOR.get(), pos, state);
        deliveries = new ExcavatorDeliveryManager(outputInventory);
        energyStorage = new ExcavatorEnergyStorage(
                () -> level == null ? Long.MIN_VALUE : level.getGameTime(),
                this::setChanged
        );
        fuel = new ExcavatorFuelManager(energyStorage, this::setChanged, () -> level.fuelValues());
        solar = new ExcavatorSolarManager(energyStorage);
        externalTransferOutput = new ExcavatorTransferItemHandler(outputInventory, fuel.inventory(), false, () -> !hasStorageUpgrade());
        externalTransferAutomation = new ExcavatorTransferItemHandler(outputInventory, fuel.inventory(), true, () -> !hasStorageUpgrade());
        upgrades = new ExcavatorUpgradeManager(
                () -> level != null,
                this::isBusy,
                columns::isExcavationInitialized,
                this::onConfigurationChanged,
                this::clampSelectionToAreaUpgrade,
                solar::setTier,
                this::onUpgradeInventoryChanged,
                this::setChangedAndSync
        );
        targetScanner = new ExcavatorTargetScanner(upgrades);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, ExcavatorBlockEntity blockEntity) {
        if (!(level instanceof ServerLevel serverLevel)) return;

        long blockEntityProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.BLOCK_ENTITY_TICK);
        try {
            blockEntity.syncFluidProtection(serverLevel);
            blockEntity.networkStorage.tick(serverLevel);
            if (serverLevel.getGameTime() % 20L == 0) blockEntity.refillNetworkFuel(serverLevel);
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.EXCAVATOR_SERVER_TICKS);
            int solarGeneration = 0;
            if (blockEntity.solar.isInstalled()) {
                long solarProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.SOLAR_PROCESSING);
                solarGeneration = blockEntity.solar.tick(serverLevel, pos);
                ExcavatorProfiler.end(ExcavatorProfiler.Section.SOLAR_PROCESSING, solarProfile);
            }

            long fuelProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.FUEL_PROCESSING);
            blockEntity.fuel.tick(solarGeneration);
            ExcavatorProfiler.end(ExcavatorProfiler.Section.FUEL_PROCESSING, fuelProfile);

            long deliveryProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.DELIVERY_PROCESSING);
            blockEntity.processDueDeliveries(serverLevel);
            ExcavatorProfiler.end(ExcavatorProfiler.Section.DELIVERY_PROCESSING, deliveryProfile);

            if (blockEntity.isOverheating()) return;

            switch (blockEntity.scanState) {
                case SCANNING -> blockEntity.scanColumnsBatch(serverLevel);
                case EXCAVATING -> {
                    long excavationProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.EXCAVATION_TICK);
                    blockEntity.tickExcavation(serverLevel);
                    ExcavatorProfiler.end(ExcavatorProfiler.Section.EXCAVATION_TICK, excavationProfile);
                }
                case STORAGE_FULL -> {
                    long excavationProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.EXCAVATION_TICK);
                    blockEntity.retryStorageBlockedTarget(serverLevel);
                    ExcavatorProfiler.end(ExcavatorProfiler.Section.EXCAVATION_TICK, excavationProfile);
                }
            }
        } finally {
            blockEntity.energyStorage.flushInternalChanges();
            ExcavatorProfiler.end(ExcavatorProfiler.Section.BLOCK_ENTITY_TICK, blockEntityProfile);
        }
    }

    public ContainerData getMenuData() {
        return menuData;
    }

    public ItemStackHandler getOutputInventory() {
        return outputInventory;
    }

    public boolean hasStorageUpgrade() { return upgrades.hasStorageNetwork(); }
    public AeStorageLink getAeStorageHost() { return networkStorage.aeHost(); }
    public RsStorageLink getRsStorageHost() { return networkStorage.rsHost(); }
    public boolean setNetworkFuel(int index, Item item) {
        if (!hasStorageUpgrade() || index < 0 || index >= 3 || item == null) return false;
        if (item != Items.AIR) {
            if (level == null || !ExcavatorFuelManager.isFuel(item.getDefaultInstance(), level.fuelValues())) return false;
            for (int i = 0; i < networkFuels.length; i++) if (i != index && networkFuels[i] == item) return false;
        }
        networkFuels[index] = item;
        setChangedAndSync();
        return true;
    }
    public boolean setNetworkFuelTarget(int target) {
        if (!hasStorageUpgrade() || target < 0 || target > 64) return false;
        if (networkFuelTarget == target) return true;
        networkFuelTarget = target;
        setChangedAndSync();
        return true;
    }
    private void refillNetworkFuel(ServerLevel level) {
        if (!hasStorageUpgrade() || !fuel.isEnabled() || networkFuelTarget == 0 && fuel.burnTicksRemaining() > 0) return;
        ItemStack current = fuel.inventory().getStackInSlot(0);
        int target = Math.max(1, networkFuelTarget);
        if (current.getCount() >= target) return;
        for (Item item : networkFuels) {
            if (item == Items.AIR || !current.isEmpty() && current.getItem() != item) continue;
            ItemStack wanted = item.getDefaultInstance();
            int amount = Math.min(target - current.getCount(), wanted.getMaxStackSize());
            int accepted = amount - fuel.inventory().insertItem(0, wanted.copyWithCount(amount), true).getCount();
            if (accepted <= 0) continue;
            int extracted = networkStorage.extract(wanted, accepted);
            if (extracted <= 0) continue;
            ItemStack remainder = fuel.inventory().insertItem(0, wanted.copyWithCount(extracted), false);
            if (!remainder.isEmpty()) networkStorage.insert(remainder);
            break;
        }
    }
    private boolean hasOutputBacklog() {
        for (int i = 0; i < outputInventory.getSlots(); i++) if (!outputInventory.getStackInSlot(i).isEmpty()) return true;
        return false;
    }
    private void transferOldOutput() {
        if (!hasStorageUpgrade()) return;
        for (int i = 0; i < outputInventory.getSlots(); i++) {
            ItemStack stack = outputInventory.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            int inserted = networkStorage.insert(stack);
            if (inserted > 0) outputInventory.extractItem(i, inserted, false);
        }
    }
    public ItemStackHandler getUpgradeInventory() {
        return upgrades.inventory();
    }

    public int getUpgradeSlotCount() {
        return upgrades.activeSlotCount();
    }

    public ItemStackHandler getFuelInventory() {
        return fuel.inventory();
    }

    public boolean isFuelSlotEnabled() {
        return fuel.isEnabled();
    }

    public boolean isOverheating() {
        return level != null
                && Level.NETHER.equals(level.dimension())
                && !upgrades.hasNetherCooling();
    }

    public static boolean isFuel(ItemStack stack, net.minecraft.world.level.block.entity.FuelValues fuelValues) {
        return ExcavatorFuelManager.isFuel(stack, fuelValues);
    }

    public static boolean isExcavatorUpgrade(ItemStack stack) {
        return ExcavatorUpgradeManager.isExcavatorUpgrade(stack);
    }

    public static @Nullable ExcavatorUpgradeType getUpgradeType(ItemStack stack) {
        return ExcavatorUpgradeManager.upgradeType(stack);
    }

    public boolean canInstallUpgrade(int slot, ItemStack stack) {
        return upgrades.canInstall(slot, stack);
    }

    public static boolean upgradesConflict(@Nullable ExcavatorUpgradeType first, @Nullable ExcavatorUpgradeType second) {
        return ExcavatorUpgradeManager.upgradesConflict(first, second);
    }

    public static boolean isUpgradeHotSwappable(@Nullable ExcavatorUpgradeType type) {
        return ExcavatorUpgradeManager.isHotSwappable(type);
    }

    public int getSpeedUpgradeTier() {
        return upgrades.speedTier();
    }

    public int getLaserWorkDurationTicks() {
        return LaserExcavatorConfig.speedInterval(upgrades.speedTier());
    }

    public boolean hasAutoSmeltingUpgrade() {
        return upgrades.hasAutoSmelting();
    }

    public int getLuckUpgradeTier() {
        return upgrades.luckTier();
    }

    public int getLuckLevel() {
        return upgrades.luckLevel();
    }

    public boolean hasSilkTouchUpgrade() {
        return upgrades.hasSilkTouch();
    }

    public boolean hasFluidIgnoreUpgrade() {
        return upgrades.hasFluidIgnore();
    }

    public int getFilterCapacity() {
        return upgrades.filterCapacity();
    }

    public int getMaxHorizontalSize() {
        return upgrades.maxHorizontalSize();
    }

    public @Nullable Block getFilterBlock(int slot) {
        return upgrades.filterBlock(slot);
    }

    public int getFilterBlockRegistryId(int slot) {
        return upgrades.filterBlockRegistryId(slot);
    }

    public boolean setFilterBlock(int slot, @Nullable Block block) { return upgrades.setFilterBlock(slot, block); }
    public boolean isFilterWhitelist() { return upgrades.isFilterWhitelist(); }
    public boolean setFilterWhitelist(boolean whitelist) { return upgrades.setFilterWhitelist(whitelist); }

    private boolean canShareColumnHeights() {
        return upgrades.usesSharedColumnHeights();
    }

    private void ensureSharedColumnsRegistered(ServerLevel level) {
        if (columns.areSharedColumnsRegistered() || !canShareColumnHeights() || !columns.isExcavationInitialized()) return;
        if (columns.currentHeightCount() != getTotalColumns()) return;

        ExcavatorSharedColumnHeights.registerOwner(level, worldPosition.asLong(), getExcavatorArea(), columns);
        columns.setSharedColumnsRegistered(true);
    }

    private void unregisterSharedColumns() {
        if (level instanceof ServerLevel serverLevel) {
            ExcavatorSharedColumnHeights.unregisterOwner(serverLevel, worldPosition.asLong());
        }
        columns.setSharedColumnsRegistered(false);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel serverLevel) {
            restoreSavedTimers(serverLevel.getGameTime());
            syncFluidProtection(serverLevel);
        } else if (level != null && level.isClientSide()) {
            ExcavatorForceFieldManager.onClientLoaded(this);
        }
    }

    private void restoreSavedTimers(long now) {
        long shift = 0L;
        if (loadedSavedGameTime != Long.MIN_VALUE && now < loadedSavedGameTime) {
            shift = now - loadedSavedGameTime;
        } else if (loadedSavedGameTime == Long.MIN_VALUE && nextLaserReadyTick != Long.MIN_VALUE) {
            long latestReady = now + Math.max(1, getLaserWorkDurationTicks());
            if (nextLaserReadyTick > latestReady) shift = latestReady - nextLaserReadyTick;
        }
        boolean changed = false;
        if (shift != 0L) {
            if (nextLaserReadyTick != Long.MIN_VALUE) nextLaserReadyTick = Math.max(now, nextLaserReadyTick + shift);
            if (filterSkipCooldownEndTick != Long.MIN_VALUE) filterSkipCooldownEndTick = Math.max(now, filterSkipCooldownEndTick + shift);
            changed = true;
        }
        if (nextLaserReadyTick != Long.MIN_VALUE && nextLaserReadyTick > now + Math.max(1, getLaserWorkDurationTicks())) {
            nextLaserReadyTick = now + Math.max(1, getLaserWorkDurationTicks());
            changed = true;
        }
        int filterCooldown = LaserExcavatorConfig.filterSkipCooldownTicks(upgrades.tier(ExcavatorUpgradeType.FILTER), getLaserWorkDurationTicks());
        if (filterSkipCooldownEndTick != Long.MIN_VALUE && filterSkipCooldownEndTick > now + filterCooldown) {
            filterSkipCooldownEndTick = now + filterCooldown;
            changed = true;
        }
        if (deliveries.hasPending()) {
            ExcavatorArea area = getExcavatorArea();
            int x = Math.abs(area.min().getX() - worldPosition.getX()) > Math.abs(area.max().getX() - worldPosition.getX()) ? area.min().getX() : area.max().getX();
            int z = Math.abs(area.min().getZ() - worldPosition.getZ()) > Math.abs(area.max().getZ() - worldPosition.getZ()) ? area.min().getZ() : area.max().getZ();
            int maxDelay = getTransportDurationTicks(new BlockPos(x, area.min().getY(), z));
            changed |= deliveries.restoreTiming(shift, now, Math.max(1, maxDelay));
        }
        loadedSavedGameTime = Long.MIN_VALUE;
        if (changed) setChanged();
    }

    private void syncFluidProtection(ServerLevel serverLevel) {
        boolean active = (scanState == ExcavatorScanState.EXCAVATING
                || scanState == ExcavatorScanState.STORAGE_FULL) && !isOverheating();
        ExcavatorFluidProtection.update(serverLevel, worldPosition, active ? getExcavatorArea() : null);
    }

    @Override
    public void onChunkUnloaded() {
        networkStorage.close();
        if (level instanceof ServerLevel serverLevel) {
            ExcavatorFluidProtection.update(serverLevel, worldPosition, null);
        } else if (level != null && level.isClientSide()) {
            releaseClientForceFieldStore();
        }
        super.onChunkUnloaded();
    }

    @Override
    public void setRemoved() {
        networkStorage.close();
        if (level instanceof ServerLevel serverLevel) {
            ExcavatorFluidProtection.update(serverLevel, worldPosition, null);
        } else if (level != null && level.isClientSide()) {
            releaseClientForceFieldStore();
        }
        unregisterSharedColumns();
        super.setRemoved();
    }

    public ExcavatorForceFieldStore getClientForceFieldStore() {
        if (level == null || !level.isClientSide()) throw new IllegalStateException("Force-field stores are client-only");
        if (clientForceFieldStore == null) clientForceFieldStore = ExcavatorForceFieldManager.createInitializedStore(this);
        return clientForceFieldStore;
    }

    private void releaseClientForceFieldStore() {
        ExcavatorForceFieldManager.onClientRemoved(this);
        clientForceFieldStore = null;
    }

    private int sharedHeightForColumn(
            ServerLevel level,
            int columnIndex,
            int worldX,
            int worldZ
    ) {
        int localY = columns.currentHeight(columnIndex);
        int sharedY = ExcavatorSharedColumnHeights.getCurrentY(level, worldX, worldZ, localY);
        if (sharedY != localY) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.SHARED_HEIGHT_STALE_LOCAL_AVOIDED);
            updateColumnHeight(columnIndex, sharedY);
        }
        return sharedY;
    }

    private ItemStack getExcavationTool(ServerLevel level) {
        return upgrades.excavationTool(level);
    }

    private void clampSelectionToAreaUpgrade() {
        int maxHorizontalSize = getMaxHorizontalSize();
        int width = Math.min(selectionWidth, maxHorizontalSize);
        int length = Math.min(selectionLength, maxHorizontalSize);
        if (width == selectionWidth && length == selectionLength) return;

        selectionWidth = width;
        selectionLength = length;
        onConfigurationChanged();
    }

    public ResourceHandler<ItemResource> getTransferItemHandler(@Nullable Direction side) {
        return side == Direction.DOWN ? externalTransferOutput : externalTransferAutomation;
    }

    public EnergyHandler getTransferEnergyHandler() { return energyStorage; }

    public IEnergyStorage getEnergyStorage() {
        return energyStorage;
    }

    public int getEnergyStored() {
        return energyStorage.getEnergyStored();
    }

    public int getEnergyCapacity() {
        return energyStorage.getMaxEnergyStored();
    }

    public boolean setEnergyLimitPercent(int percent) {
        if (percent < 0 || percent > 100) return false;
        if (energyStorage.getChargeLimitPercent() != percent) {
            energyStorage.setChargeLimitPercent(percent);
            setChangedAndSync();
        }
        return true;
    }

    /** Fill internal FE without the external receive limit for stress tests. Returns FE added; not persisted. */
    public int debugFillEnergyToCapacity() {
        int limit = energyStorage.getChargeLimitEnergy();
        int before = getEnergyStored();
        if (before >= limit) return 0;
        energyStorage.loadStoredEnergy(limit);
        return limit - before;
    }

    public int getEnergyPerBlock() {
        int tier = Math.max(0, Math.min(5, upgrades.tier(ExcavatorUpgradeType.ENERGY_EFFICIENCY)));
        return LaserExcavatorConfig.energyPerBlock(tier);
    }

    public int getCurrentEnergyUsagePerTick() {
        if (scanState != ExcavatorScanState.EXCAVATING || isOverheating()) return 0;
        if (filterSkipCooldownEndTick != Long.MIN_VALUE) return 0;
        if (level != null && level.getGameTime() < nextLaserReadyTick) return 0;
        return getEnergyPerBlock();
    }

    private boolean hasEnergyForLaserShot() {
        return getEnergyStored() >= getEnergyPerBlock();
    }

    private void startLaserVisual(ServerLevel level, BlockPos target) {
        // A resumed beam is refreshed per client; duplicate target beams are coalesced.
        ExcavatorNetworking.sendLaserStart(level, worldPosition, target);
    }

    public int getSelectionWidth() {
        return selectionWidth;
    }

    public int getSelectionHeight() {
        return selectionHeight;
    }

    public int getSelectionLength() {
        return selectionLength;
    }

    public ExcavatorScanState getScanState() {
        return scanState;
    }

    public ExcavatorExcavationPattern getExcavationPattern() {
        return excavationPattern;
    }

    /** Saved and synchronized per machine; the menu may change it when not actively mining. */
    public boolean setExcavationPattern(ExcavatorExcavationPattern pattern) {
        if (pattern == null) return false;
        if (scanState == ExcavatorScanState.SCANNING || scanState == ExcavatorScanState.EXCAVATING
                || scanState == ExcavatorScanState.STORAGE_FULL || deliveries.hasPending()) return false;
        if (excavationPattern == pattern) return true;
        excavationPattern = pattern;
        layerTargetQueue.clear();
        setChangedAndSync();
        return true;
    }

    private void updateColumnHeight(int columnIndex, int y) {
        if (excavationPattern != ExcavatorExcavationPattern.LAYERS || !layerTargetQueue.isInitialized()) {
            columns.setCurrentHeight(columnIndex, y);
            return;
        }
        // Rebuild ordering after shared-column registration or demotion changes column heights.
        if (!layerTargetQueue.isSynchronized(columns)) {
            columns.setCurrentHeight(columnIndex, y);
            layerTargetQueue.rebuild(columns);
            return;
        }
        columns.setCurrentHeight(columnIndex, y);
        layerTargetQueue.updateHeight(columnIndex, y);
        layerTargetQueue.markSynchronized(columns);
    }

    private void removeActiveColumnAt(int slot) {
        if (excavationPattern == ExcavatorExcavationPattern.LAYERS && layerTargetQueue.isInitialized()) {
            layerTargetQueue.ensureSynchronized(columns);
            layerTargetQueue.beforeRemove(columns, slot);
            columns.removeActiveColumnAt(slot);
            layerTargetQueue.markSynchronized(columns);
        } else {
            columns.removeActiveColumnAt(slot);
        }
    }

    private void removeActiveColumnByColumnIndex(int columnIndex) {
        if (excavationPattern == ExcavatorExcavationPattern.LAYERS && layerTargetQueue.isInitialized()) {
            layerTargetQueue.ensureSynchronized(columns);
            int slot = layerTargetQueue.activeSlot(columnIndex);
            if (slot >= 0) {
                removeActiveColumnAt(slot);
                return;
            }
        }
        columns.removeActiveColumnByColumnIndex(columnIndex);
    }

    public int getTotalColumns() {
        return selectionWidth * selectionLength;
    }

    public int getHighestSurfaceY() {
        return columns.highestSurfaceY();
    }

    public int getForceFieldY() {
        return worldPosition.getY() + LaserExcavatorConfig.FORCE_FIELD_HEIGHT.get();
    }

    public int getBlocksExcavated() {
        return blocksExcavated;
    }

    public int getPendingItemCount() {
        return level != null && level.isClientSide() ? syncedPendingDeliveryCount : deliveries.pendingCount();
    }

    public boolean hasPendingDeliveries() {
        return level != null && level.isClientSide() ? syncedPendingDeliveryCount > 0 : deliveries.hasPending();
    }

    public ExcavatorArea getExcavatorArea() {
        BlockState state = getBlockState();
        Direction facing = state.hasProperty(ExcavatorBlock.FACING)
                ? state.getValue(ExcavatorBlock.FACING)
                : Direction.NORTH;

        if (cachedExcavatorArea != null
                && cachedAreaFacing == facing
                && cachedAreaWidth == selectionWidth
                && cachedAreaHeight == selectionHeight
                && cachedAreaLength == selectionLength) {
            return cachedExcavatorArea;
        }

        cachedAreaFacing = facing;
        cachedAreaWidth = selectionWidth;
        cachedAreaHeight = selectionHeight;
        cachedAreaLength = selectionLength;
        cachedExcavatorArea = ExcavatorArea.create(
                worldPosition,
                facing,
                selectionWidth,
                selectionHeight,
                selectionLength
        );
        return cachedExcavatorArea;
    }

    public void setSelectionWidth(int selectionWidth) {
        int clamped = LaserExcavatorConfig.clampSelectionSize(selectionWidth, getMaxHorizontalSize());
        if (this.selectionWidth == clamped) return;
        if (isBusy()) return;

        this.selectionWidth = clamped;
        onConfigurationChanged();
    }

    public void setSelectionHeight(int selectionHeight) {
        int clamped = LaserExcavatorConfig.clampSelectionSize(selectionHeight, LaserExcavatorConfig.MAX_VERTICAL_SIZE.get());
        if (this.selectionHeight == clamped) return;
        if (isBusy()) return;

        this.selectionHeight = clamped;
        onConfigurationChanged();
    }

    public void setSelectionLength(int selectionLength) {
        int clamped = LaserExcavatorConfig.clampSelectionSize(selectionLength, getMaxHorizontalSize());
        if (this.selectionLength == clamped) return;
        if (isBusy()) return;

        this.selectionLength = clamped;
        onConfigurationChanged();
    }

    private boolean isBusy() {
        return scanState == ExcavatorScanState.SCANNING
                || scanState == ExcavatorScanState.EXCAVATING
                || scanState == ExcavatorScanState.STORAGE_FULL
                || hasPendingDeliveries();
    }

    private void onConfigurationChanged() {
        resetAllWorkData();
        setChangedAndSync();
    }

    public void beginScan() {
        if (!(level instanceof ServerLevel)) return;
        if (isOverheating() || isBusy()) return;

        unregisterSharedColumns();
        clampSelectionToAreaUpgrade();
        columns.beginScan(getTotalColumns());
        layerTargetQueue.clear();
        blocksExcavated = 0;
        clearActiveAnimation();
        enterScanningState();
    }

    private void scanColumnsBatch(ServerLevel level) {
        long scannerProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.SCANNER);
        int totalColumns = getTotalColumns();
        columns.ensureScanStorage(totalColumns);

        ExcavatorArea area = getExcavatorArea();
        int scannedThisTick = 0;
        int maxColumnsThisTick = LaserExcavatorConfig.SCAN_COLUMNS_PER_TICK.get();

        while (columns.scanIndex() < totalColumns && scannedThisTick < maxColumnsThisTick) {
            int columnIndex = columns.scanIndex();
            int worldX = area.worldXForColumn(columnIndex);
            int worldZ = area.worldZForColumn(columnIndex);

            chunkCheckCursor.set(worldX, worldPosition.getY(), worldZ);
            if (!level.hasChunkAt(chunkCheckCursor)) {
                break;
            }

            int surfaceY = ExcavationScanner.findSurfaceY(
                    level,
                    worldX,
                    worldZ,
                    area.min().getY(),
                    area.max().getY()
            );

            columns.recordScannedSurface(surfaceY);
            scannedThisTick++;
        }

        if (columns.scanIndex() >= totalColumns) {
            enterReadyAfterScan();
        } else if (scannedThisTick > 0) {
            setChanged();
        }

        ExcavatorProfiler.add(ExcavatorProfiler.Counter.SCAN_COLUMNS, scannedThisTick);
        ExcavatorProfiler.end(ExcavatorProfiler.Section.SCANNER, scannerProfile);
    }

    public boolean beginExcavation(Player player) {
        if (!(level instanceof ServerLevel serverLevel) || scanState != ExcavatorScanState.READY || isOverheating()) return false;
        ExcavatorRunningLimits limits = ExcavatorRunningLimits.get(serverLevel);
        if (!limits.claim(serverLevel, worldPosition, player.getUUID(), getSpeedUpgradeTier())) {
            return false;
        }
        beginExcavation();
        if (scanState != ExcavatorScanState.EXCAVATING && scanState != ExcavatorScanState.STORAGE_FULL) limits.release(serverLevel, worldPosition);
        return true;
    }

    public void releaseRunningLimit() {
        if (level instanceof ServerLevel serverLevel) ExcavatorRunningLimits.get(serverLevel).release(serverLevel, worldPosition);
    }

    public void beginExcavation() {
        if (!(level instanceof ServerLevel serverLevel)) return;
        if (isOverheating()) return;
        if (scanState != ExcavatorScanState.READY && scanState != ExcavatorScanState.STORAGE_FULL) return;

        if (!columns.isExcavationInitialized()) {
            initializeExcavation(serverLevel);
        }
        ensureSharedColumnsRegistered(serverLevel);

        if (columns.activeCount() <= 0 && filterSkipCooldownEndTick == Long.MIN_VALUE) {
            finishExcavation();
            return;
        }

        enterExcavatingState();
    }

    public void pauseExcavation() {
        if (scanState != ExcavatorScanState.EXCAVATING && scanState != ExcavatorScanState.STORAGE_FULL) return;
        releaseRunningLimit();
        enterReadyAfterPause();
    }

    private void enterScanningState() {
        scanState = ExcavatorScanState.SCANNING;
        setChangedAndSync();
    }

    private void enterReadyAfterScan() {
        scanState = ExcavatorScanState.READY;
        setChangedAndSync();
    }

    private void enterExcavatingState() {
        scanState = ExcavatorScanState.EXCAVATING;
        clearActiveAnimation();
        setChangedAndSync();
    }

    private void enterReadyAfterPause() {
        scanState = ExcavatorScanState.READY;
        clearStorageWaitState();
        clearActiveAnimation();
        setChangedAndSync();
    }

    private void resumeExcavationAfterStorageWait() {
        clearStorageWaitState();
        scanState = ExcavatorScanState.EXCAVATING;
        setChangedAndSync();
    }

    private void initializeExcavation(ServerLevel level) {
        int total = getTotalColumns();
        // Transfer the scanned height array into active excavation; avoid retaining two copies.
        columns.beginExcavationState(total);

        ExcavatorArea area = getExcavatorArea();
        boolean unrestricted = canShareColumnHeights();
        for (int i = 0; i < total; i++) {
            int y = columns.currentHeight(i);
            if (y == ExcavationScanner.NO_SURFACE) continue;

            int worldX = area.worldXForColumn(i);
            int worldZ = area.worldZForColumn(i);

            // Do not load chunks during setup. Keep the scanned height active until its chunk loads.
            LevelChunk loadedChunk = level.getChunkSource().getChunkNow(worldX >> 4, worldZ >> 4);
            if (loadedChunk == null) {
                columns.addActiveColumn(i);
                continue;
            }

            ExcavatorTargetScanner.Result resolved = targetScanner.initializeColumn(level, worldX, worldZ, y, area.min().getY(), unrestricted, loadedChunk);
            updateColumnHeight(i, resolved.y());
            if (resolved.y() != ExcavationScanner.NO_SURFACE) {
                columns.addActiveColumn(i);
            }
        }

        columns.trimActiveColumns();
        columns.markExcavationInitialized();
        if (excavationPattern == ExcavatorExcavationPattern.LAYERS) {
            layerTargetQueue.rebuild(columns);
        }
        ensureSharedColumnsRegistered(level);
        blocksExcavated = 0;
    }

    private void tickExcavation(ServerLevel level) {
        if (!columns.isExcavationInitialized()) {
            initializeExcavation(level);
        }
        ensureSharedColumnsRegistered(level);
        if (excavationPattern == ExcavatorExcavationPattern.LAYERS) {
            layerTargetQueue.ensureSynchronized(columns);
        }

        if (columns.activeCount() <= 0 && filterSkipCooldownEndTick == Long.MIN_VALUE) {
            finishExcavation();
            return;
        }

        if (filterSkipCooldownEndTick != Long.MIN_VALUE) {
            if (level.getGameTime() < filterSkipCooldownEndTick) return;
            filterSkipCooldownEndTick = Long.MIN_VALUE;
            if (columns.activeCount() <= 0) {
                finishExcavation();
                return;
            }
        }

        // The shot completes immediately; the previous shot only delays the next one.
        if (level.getGameTime() < nextLaserReadyTick) return;

        // Starting with no power remains valid: wait without firing a cosmetic beam.
        if (!hasEnergyForLaserShot()) return;
        selectTarget(level);
    }

    private void selectTarget(ServerLevel level) {
        long targetProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.TARGET_SELECTION);
        try {
            long setupProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.TARGET_SELECTION_SETUP);
            RandomSource random = level.getRandom();
            ExcavatorArea area = getExcavatorArea();
            boolean unrestricted = canShareColumnHeights();
            if (unrestricted) ensureSharedColumnsRegistered(level);
            else ExcavatorProfiler.increment(ExcavatorProfiler.Counter.SHARED_HEIGHT_PRIVATE_PATH_SELECTIONS);
            if (excavationPattern == ExcavatorExcavationPattern.LAYERS) {
                layerTargetQueue.ensureSynchronized(columns);
                // Restore pending columns from newly loaded chunks at their correct height and row priority.
                layerTargetQueue.restoreLoadedChunks(level, area, columns);
            }

            int aboveLocalRangeSkips = 0;
            int maxAboveLocalRangeSkips = Math.max(1, Math.min(columns.activeCount(), 16));
            ExcavatorProfiler.end(ExcavatorProfiler.Section.TARGET_SELECTION_SETUP, setupProfile);

            while (columns.activeCount() > 0) {
                long columnProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.TARGET_COLUMN_CHOICE);
                LoadedColumnSelection loadedColumn;
                if (excavationPattern == ExcavatorExcavationPattern.LAYERS) {
                    // Mine highest layer first, then +X within +Z rows; suspend unloaded chunks.
                    int columnIndex = layerTargetQueue.peekColumn();
                    int activeSlot = layerTargetQueue.activeSlot(columnIndex);
                    if (activeSlot < 0) {
                        ExcavatorProfiler.end(ExcavatorProfiler.Section.TARGET_COLUMN_CHOICE, columnProfile);
                        return;
                    }
                    int worldX = area.worldXForColumn(columnIndex);
                    int worldZ = area.worldZForColumn(columnIndex);
                    LevelChunk chunk = level.getChunkSource().getChunkNow(worldX >> 4, worldZ >> 4);
                    if (chunk == null) {
                        // Suspend the whole unavailable chunk without changing its column heights or active
                        // state.
                        layerTargetQueue.suspendChunk(worldX >> 4, worldZ >> 4, area);
                        ExcavatorProfiler.end(ExcavatorProfiler.Section.TARGET_COLUMN_CHOICE, columnProfile);
                        continue;
                    }
                    loadedColumn = new LoadedColumnSelection(activeSlot, chunk);
                } else {
                    loadedColumn = findLoadedActiveColumn(level, area, random.nextInt(columns.activeCount()));
                }
                ExcavatorProfiler.end(ExcavatorProfiler.Section.TARGET_COLUMN_CHOICE, columnProfile);
                if (loadedColumn == null) return;

                int activeSlot = loadedColumn.slot();
                int columnIndex = columns.activeColumnAt(activeSlot);
                int worldX = area.worldXForColumn(columnIndex);
                int worldZ = area.worldZForColumn(columnIndex);
                long resolutionProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.TARGET_RESOLUTION);
                boolean sharedColumn = unrestricted && columns.isSharedColumn(columnIndex);
                int currentY = sharedColumn ? sharedHeightForColumn(level, columnIndex, worldX, worldZ) : columns.currentHeight(columnIndex);
                ExcavatorTargetScanner.Result target = targetScanner.resolveTarget(level, worldX, worldZ, currentY, area.min().getY(), area.max().getY(), unrestricted, sharedColumn, loadedColumn.chunk());
                updateColumnHeight(columnIndex, target.y());
                ExcavatorProfiler.end(ExcavatorProfiler.Section.TARGET_RESOLUTION, resolutionProfile);
                int y = target.y();

                if (y == ExcavationScanner.NO_SURFACE || y < area.min().getY()) {
                    removeActiveColumnAt(activeSlot);
                    continue;
                }

                if (sharedColumn && y > area.max().getY()) {
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.SHARED_HEIGHT_OUT_OF_RANGE_SKIPS);
                    if (++aboveLocalRangeSkips >= maxAboveLocalRangeSkips) return;
                    continue;
                }

                if (target.handling() == ExcavatorUpgradeManager.TargetHandling.IGNORED) {
                    // In layer mode, defer an unchanged top candidate to avoid retrying it forever this tick.
                    if (excavationPattern == ExcavatorExcavationPattern.LAYERS && y == currentY) return;
                    continue;
                }

                // Shared-height or filter changes may change the candidate layer; reorder by highest Y, then row.
                if (excavationPattern == ExcavatorExcavationPattern.LAYERS
                        && layerTargetQueue.peekColumn() != columnIndex) {
                    continue;
                }

                if (target.handling() == ExcavatorUpgradeManager.TargetHandling.FILTERED) {
                    if (skipFilteredTarget(level, area, activeSlot, columnIndex, y)) {
                        return;
                    }
                    continue;
                }

                BlockState targetState = target.state();
                if (targetState == null) continue;
                BlockPos targetPos = new BlockPos(worldX, y, worldZ);

                ExcavatorProfiler.end(ExcavatorProfiler.Section.TARGET_SELECTION, targetProfile);
                targetProfile = 0L;
                beginLaserShot(level, columnIndex, targetPos, targetState, false, loadedColumn.chunk());
                return;
            }

            finishExcavation();
        } finally {
            ExcavatorProfiler.end(ExcavatorProfiler.Section.TARGET_SELECTION, targetProfile);
        }
    }

    /**
     * Skip a filtered block without removing it. Lower tiers may require a mining cooldown; returns true if
     * selection must pause.
     */
    private boolean skipFilteredTarget(
            ServerLevel level,
            ExcavatorArea area,
            int activeSlot,
            int columnIndex,
            int filteredY
    ) {
        int nextY = filteredY - 1;
        if (nextY < area.min().getY()) {
            nextY = ExcavationScanner.NO_SURFACE;
            removeActiveColumnAt(activeSlot);
        }
        if (ExcavatorProfiler.isEnabled()) {
            int previousY = columns.currentHeight(columnIndex);
            if (previousY != ExcavationScanner.NO_SURFACE
                    && nextY != ExcavationScanner.NO_SURFACE
                    && nextY > previousY) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.PRIVATE_CURSOR_UPWARD_REGRESSIONS);
            }
        }
        updateColumnHeight(columnIndex, nextY);

        int cooldownTicks = LaserExcavatorConfig.filterSkipCooldownTicks(
                upgrades.tier(ExcavatorUpgradeType.FILTER),
                getLaserWorkDurationTicks()
        );
        if (cooldownTicks <= 0) return false;

        filterSkipCooldownEndTick = level.getGameTime() + cooldownTicks;
        setChanged();
        return true;
    }

    private @Nullable LoadedColumnSelection findLoadedActiveColumn(ServerLevel level, ExcavatorArea area, int preferredSlot) {
        int preferredColumn = columns.activeColumnAt(preferredSlot);
        int preferredX = area.worldXForColumn(preferredColumn);
        int preferredZ = area.worldZForColumn(preferredColumn);
        LevelChunk preferredChunk = level.getChunkSource().getChunkNow(preferredX >> 4, preferredZ >> 4);
        if (preferredChunk != null) return new LoadedColumnSelection(preferredSlot, preferredChunk);

        for (int slot = 0; slot < columns.activeCount(); slot++) {
            int columnIndex = columns.activeColumnAt(slot);
            int worldX = area.worldXForColumn(columnIndex);
            int worldZ = area.worldZForColumn(columnIndex);
            LevelChunk loadedChunk = level.getChunkSource().getChunkNow(worldX >> 4, worldZ >> 4);
            if (loadedChunk != null) return new LoadedColumnSelection(slot, loadedChunk);
        }
        return null;
    }

    private record LoadedColumnSelection(int slot, LevelChunk chunk) {}

    private void beginLaserShot(ServerLevel level, int columnIndex, BlockPos target, BlockState targetState, boolean storageRetry, @Nullable LevelChunk loadedChunk) {
        long shotProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.LASER_SHOT_COMPLETION);
        try {
            activeColumnIndex = columnIndex;
            activeTarget = target;
            activeTargetBlock = targetState.getBlock();

            LevelChunk chunk = loadedChunk != null ? loadedChunk
                    : level.getChunkSource().getChunkNow(target.getX() >> 4, target.getZ() >> 4);
            BlockState state = storageRetry ? resolveActiveTargetForCompletion(level, chunk) : targetState;
            if (state == null || chunk == null || !completeActiveTarget(level, state, chunk)) return;

            energyStorage.consumeInternal(getEnergyPerBlock());
            nextLaserReadyTick = level.getGameTime() + Math.max(1, getLaserWorkDurationTicks());
            startLaserVisual(level, target);
        } finally {
            ExcavatorProfiler.end(ExcavatorProfiler.Section.LASER_SHOT_COMPLETION, shotProfile);
        }
    }

    private boolean completeActiveTarget(ServerLevel level, BlockState state, LevelChunk chunk) {
        if (activeTarget == null || activeColumnIndex < 0) {
            clearActiveAnimation();
            return false;
        }

        ExcavatorArea area = getExcavatorArea();

        BlockPos target = activeTarget;
        if (isFluidBlock(state)) {
            return completeFluidTarget(level, target, state, area.min().getY(), chunk);
        }

        List<ItemStack> drops;
        ExcavatorLootCache.CachedDrops cachedLoot = null;
        ExcavatorLootCache.CachedDrops expectedCommitCandidate = null;
        if (isStorageBlockedTarget(target, activeColumnIndex, state)) {
            drops = storageBlockedDrops;
            if (LaserExcavatorConfig.ENABLE_DETERMINISTIC_LOOT_CACHE.get()) {
                cachedLoot = lootTableCache(level).getCached(level, state);
                expectedCommitCandidate = cachedLoot;
                if (cachedLoot != null) {
                    drops = cachedLoot.reservationView();
                    if (hasAutoSmeltingUpgrade() && !drops.isEmpty()) {
                        ExcavatorAutoSmelter.Result smelted = ExcavatorAutoSmelter.smelt(level, drops);
                        drops = smelted.stacks();
                        if (smelted.changed()) cachedLoot = null;
                    }
                }
            }
        } else {
            clearStorageWaitState();
            long lootProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.LOOT_GENERATION);
            if (LaserExcavatorConfig.ENABLE_DETERMINISTIC_LOOT_CACHE.get()) {
                cachedLoot = lootTableCache(level).getCached(level, state);
                expectedCommitCandidate = cachedLoot;
            }

            if (cachedLoot != null) {
                drops = cachedLoot.reservationView();
            } else {
                BlockEntity targetBlockEntity = state.hasBlockEntity() ? level.getBlockEntity(target) : null;
                drops = Block.getDrops(
                        state,
                        level,
                        target,
                        targetBlockEntity,
                        null,
                        getExcavationTool(level)
                );
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.NORMAL_LOOT_TABLE_CALLS);
            }

            if (hasAutoSmeltingUpgrade() && !drops.isEmpty()) {
                ExcavatorAutoSmelter.Result smelted = ExcavatorAutoSmelter.smelt(level, drops);
                drops = smelted.stacks();
                if (smelted.changed()) cachedLoot = null;
            }
            ExcavatorProfiler.end(ExcavatorProfiler.Section.LOOT_GENERATION, lootProfile);
        }

        if (hasStorageUpgrade() ? hasOutputBacklog() || !networkStorage.canFit(drops) : !deliveries.canFitAll(drops)) {
            waitForStorageCapacity(target, activeColumnIndex, state, drops);
            return false;
        }

        ItemStack representative = cachedLoot != null
                ? cachedLoot.representativePrototype()
                : firstRepresentativeDrop(drops);

        if (!removeTargetAndAdvance(level, target, state, area.min().getY(), chunk)) {
            return false;
        }

        if (expectedCommitCandidate != null) {
            expectedCommitCandidate.commitExpectedAfterRemoval();
        }

        int transportDurationTicks = drops.isEmpty() ? 0 : getTransportDurationTicks(target);
        if (!drops.isEmpty()) {
            if (cachedLoot != null) enqueuePendingCachedDelivery(level, transportDurationTicks, cachedLoot);
            else enqueuePendingDelivery(level, transportDurationTicks, drops);
        }

        if (!representative.isEmpty()) {
            ExcavatorNetworking.sendTransportStart(
                    level,
                    worldPosition,
                    target,
                    representative,
                    transportDurationTicks,
                    getForceFieldY()
            );
        }

        clearStorageWaitState();
        clearActiveAnimation();
        setChanged();
        return true;
    }

    private @Nullable BlockState resolveActiveTargetForCompletion(ServerLevel level, @Nullable LevelChunk chunk) {
        BlockPos target = activeTarget;
        Block expectedBlock = activeTargetBlock;
        if (target == null || expectedBlock == null) {
            stopCurrentTarget(true);
            return null;
        }

        if (chunk == null) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.LASER_COMPLETIONS_SKIPPED_UNLOADED);
            stopCurrentTarget(true);
            return null;
        }

        if (canShareColumnHeights()) {
            ensureSharedColumnsRegistered(level);
            if (columns.isSharedColumn(activeColumnIndex)) {
                int sharedY = ExcavatorSharedColumnHeights.getCurrentY(
                        level, target.getX(), target.getZ(), columns.currentHeight(activeColumnIndex));
                if (sharedY != target.getY()) {
                    ExcavatorProfiler.increment(ExcavatorProfiler.Counter.SHARED_HEIGHT_INFLIGHT_REDIRECTS);
                    updateColumnHeight(activeColumnIndex, sharedY);
                    stopCurrentTarget(true);
                    return null;
                }
            }
        }

        BlockState state = chunk.getBlockState(target);
        if (state.getBlock() == expectedBlock) {
            return state;
        }

        stopCurrentTarget(true);
        return null;
    }

    private void stopCurrentTarget(boolean clearStorageWait) {
        if (clearStorageWait) clearStorageWaitState();
        clearActiveAnimation();
        setChanged();
    }

    private boolean removeTargetAndAdvance(
            ServerLevel level,
            BlockPos target,
            BlockState state,
            int minimumY,
            LevelChunk chunk
    ) {
        if (!removeExcavatedBlock(level, target, state, chunk)) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.BLOCK_REMOVALS_FAILED_COLUMN_RETAINED);
            clearActiveAnimation();
            setChanged();
            return false;
        }

        // Preserve filtering context across section-based network batching.
        ExcavatorBlockSyncBatcher.queueRemoval(level, target, excavationPattern == ExcavatorExcavationPattern.LAYERS);

        blocksExcavated++;
        ExcavatorProfiler.increment(ExcavatorProfiler.Counter.BLOCKS_EXCAVATED);
        advanceColumnAfterRemoval(level, activeColumnIndex, target.getY(), minimumY, chunk);
        return true;
    }

    private boolean completeFluidTarget(
            ServerLevel level,
            BlockPos target,
            BlockState state,
            int minimumY,
            LevelChunk chunk
    ) {
        if (!removeTargetAndAdvance(level, target, state, minimumY, chunk)) return false;
        clearActiveAnimation();
        setChanged();
        return true;
    }

    private void waitForStorageCapacity(
            BlockPos target,
            int columnIndex,
            BlockState state,
            List<ItemStack> drops
    ) {
        storageBlockedTarget = target.immutable();
        storageBlockedColumnIndex = columnIndex;
        storageBlockedState = state;

        List<ItemStack> copiedDrops = new ArrayList<>(drops.size());
        for (ItemStack stack : drops) {
            if (!stack.isEmpty()) copiedDrops.add(stack.copy());
        }
        storageBlockedDrops = List.copyOf(copiedDrops);

        lastStorageWaitCheckedRevision = deliveries.storageRevision();
        enterStorageWaitState();
    }

    private void enterStorageWaitState() {
        scanState = ExcavatorScanState.STORAGE_FULL;
        clearActiveAnimation();
        setChangedAndSync();
    }

    private void retryStorageBlockedTarget(ServerLevel level) {
        if (storageBlockedTarget == null
                || storageBlockedColumnIndex < 0
                || storageBlockedDrops.isEmpty()) {
            resumeExcavationAfterStorageWait();
            return;
        }

        if (!hasStorageUpgrade() && lastStorageWaitCheckedRevision == deliveries.storageRevision()) return;
        if (hasStorageUpgrade() && level.getGameTime() % 20L != 0) return;
        if (hasStorageUpgrade() ? hasOutputBacklog() || !networkStorage.canFit(storageBlockedDrops) : !deliveries.canFitAll(storageBlockedDrops)) {
            lastStorageWaitCheckedRevision = deliveries.storageRevision();
            return;
        }
        // Capacity is available now, but power may not be. Retry next tick.
        if (!hasEnergyForLaserShot()) return;

        if (!level.hasChunkAt(storageBlockedTarget)) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.STORAGE_RETRIES_SKIPPED_UNLOADED);
            resumeExcavationAfterStorageWait();
            return;
        }

        BlockState currentState = level.getBlockState(storageBlockedTarget);
        if (!currentState.equals(storageBlockedState)) {
            resumeExcavationAfterStorageWait();
            return;
        }

        resumeBlockedTargetLaser(level);
    }

    private void resumeBlockedTargetLaser(ServerLevel level) {
        scanState = ExcavatorScanState.EXCAVATING;
        beginLaserShot(level, storageBlockedColumnIndex, storageBlockedTarget, storageBlockedState, true, null);
        setChangedAndSync();
    }

    private boolean isStorageBlockedTarget(BlockPos target, int columnIndex, BlockState state) {
        return storageBlockedTarget != null
                && storageBlockedTarget.equals(target)
                && storageBlockedColumnIndex == columnIndex
                && storageBlockedState != null
                && storageBlockedState.equals(state)
                && !storageBlockedDrops.isEmpty();
    }

    private void clearStorageWaitState() {
        storageBlockedTarget = null;
        storageBlockedColumnIndex = -1;
        storageBlockedState = null;
        storageBlockedDrops = List.of();
        lastStorageWaitCheckedRevision = -1L;
    }

    private void advanceColumnAfterRemoval(ServerLevel level, int columnIndex, int removedY, int minY, LevelChunk chunk) {
        ExcavatorArea area = getExcavatorArea();
        int x = area.worldXForColumn(columnIndex);
        int z = area.worldZForColumn(columnIndex);

        if (canShareColumnHeights()) {
            int nextY = columns.isSharedColumn(columnIndex)
                    ? targetScanner.advanceSharedAfterRemoval(level, chunk, x, z, removedY, minY)
                    : targetScanner.advanceLocalAfterRemoval(level, chunk, x, z, removedY, minY);
            updateColumnHeight(columnIndex, nextY);
            if (nextY == ExcavationScanner.NO_SURFACE || nextY < minY) {
                removeActiveColumnByColumnIndex(columnIndex);
            }
            return;
        }

        int nextY = removedY - 1;
        if (nextY < minY) nextY = ExcavationScanner.NO_SURFACE;
        if (ExcavatorProfiler.isEnabled()) {
            int previousY = columns.currentHeight(columnIndex);
            if (previousY != ExcavationScanner.NO_SURFACE
                    && nextY != ExcavationScanner.NO_SURFACE
                    && nextY > previousY) {
                ExcavatorProfiler.increment(ExcavatorProfiler.Counter.PRIVATE_CURSOR_UPWARD_REGRESSIONS);
            }
        }
        updateColumnHeight(columnIndex, nextY);
        if (nextY == ExcavationScanner.NO_SURFACE) {
            removeActiveColumnByColumnIndex(columnIndex);
        }
    }

    private ExcavatorLootCache.Table lootTableCache(ServerLevel level) {
        if (lootTableCache == null) {
            lootTableCache = ExcavatorLootCache.table(level, hasSilkTouchUpgrade(), getLuckUpgradeTier());
        }
        return lootTableCache;
    }

    private void onUpgradeInventoryChanged() {
        if (level instanceof ServerLevel serverLevel && (scanState == ExcavatorScanState.EXCAVATING || scanState == ExcavatorScanState.STORAGE_FULL)
                && !ExcavatorRunningLimits.get(serverLevel).changeTier(serverLevel, worldPosition, getSpeedUpgradeTier())) pauseExcavation();
        lootTableCache = null;
        if (level != null) level.invalidateCapabilities(worldPosition);
        setChanged();
    }

    private void enqueuePendingCachedDelivery(
            ServerLevel level, int transportDurationTicks, ExcavatorLootCache.CachedDrops drops
    ) {
        deliveries.enqueueCachedDrops(level.getGameTime() + transportDurationTicks, drops);
    }

    private void enqueuePendingDelivery(ServerLevel level, int transportDurationTicks, List<ItemStack> drops) {
        deliveries.enqueue(level.getGameTime() + transportDurationTicks, drops);
    }

    private int getTransportDurationTicks(BlockPos sourcePos) {
        int ticksPerBlock = LaserExcavatorConfig.TRANSPORT_TICKS_PER_BLOCK.get();

        int forceFieldHeight = LaserExcavatorConfig.FORCE_FIELD_HEIGHT.get();
        int verticalDifference = worldPosition.getY() - sourcePos.getY();
        int liftBaseTicks = (int) Math.ceil((forceFieldHeight - 0.5D) * ticksPerBlock);
        int descentTicks = Math.max(1, (int) Math.ceil((forceFieldHeight - 0.7D) * ticksPerBlock));
        int liftTicks = Math.max(1, verticalDifference * ticksPerBlock + liftBaseTicks);

        int dx = sourcePos.getX() - worldPosition.getX();
        int dz = sourcePos.getZ() - worldPosition.getZ();
        int fieldTicks = Math.max(
                1,
                (int) Math.ceil(Math.sqrt((double) dx * dx + (double) dz * dz) * ticksPerBlock)
        );

        return liftTicks + fieldTicks + descentTicks;
    }

    private boolean removeExcavatedBlock(ServerLevel level, BlockPos target, BlockState state, LevelChunk chunk) {
        long totalProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.BLOCK_REMOVAL);
        boolean removed;

        boolean directFastPath = LaserExcavatorConfig.ENABLE_DIRECT_TERRAIN_REMOVAL.get()
                && LaserExcavatorConfig.SUPPRESS_NEIGHBOR_UPDATES.get()
                && ExcavatorFastBlockRemoval.isEligible(state);

        removed = false;
        if (directFastPath) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.DIRECT_CHUNK_REMOVAL_ATTEMPTS);
            long directProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.BLOCK_REMOVAL_DIRECT_CHUNK);
            removed = ExcavatorFastBlockRemoval.removeDirect(chunk, target);
            ExcavatorProfiler.end(ExcavatorProfiler.Section.BLOCK_REMOVAL_DIRECT_CHUNK, directProfile);
            if (removed) ExcavatorProfiler.increment(ExcavatorProfiler.Counter.DIRECT_CHUNK_REMOVAL_SUCCESSES);
        }
        if (!removed) {
            ExcavatorProfiler.increment(ExcavatorProfiler.Counter.NORMAL_LEVEL_SETBLOCK_FALLBACKS);
            long normalProfile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.BLOCK_REMOVAL_LEVEL_SETBLOCK);
            removed = level.setBlock(
                    target,
                    Blocks.AIR.defaultBlockState(),
                    excavationRemovalFlags(),
                    excavationRemovalDepth()
            );
            ExcavatorProfiler.end(ExcavatorProfiler.Section.BLOCK_REMOVAL_LEVEL_SETBLOCK, normalProfile);
        }

        ExcavatorProfiler.end(ExcavatorProfiler.Section.BLOCK_REMOVAL, totalProfile);
        return removed;
    }

    private int excavationRemovalFlags() {
        // BlockSyncBatcher sends compact, distance-batched removals; drops are separate and must not spawn item
        // entities.
        int commonFlags = Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_INVISIBLE;
        return LaserExcavatorConfig.SUPPRESS_NEIGHBOR_UPDATES.get()
                ? commonFlags | Block.UPDATE_KNOWN_SHAPE
                : commonFlags | Block.UPDATE_NEIGHBORS;
    }

    private int excavationRemovalDepth() {
        // Recursive neighbor-shape propagation is optional and follows the server config.
        return LaserExcavatorConfig.SUPPRESS_NEIGHBOR_UPDATES.get()
                ? 0
                : Block.UPDATE_LIMIT;
    }

    private void processDueDeliveries(ServerLevel level) {
        if (hasStorageUpgrade()) transferOldOutput();
        deliveries.setExternalInserter(hasStorageUpgrade() ? networkStorage::insert : null);
        ExcavatorDeliveryManager.ProcessResult result = deliveries.processDue(level.getGameTime());
        if (!result.changed()) return;
        setChanged();
        if (result.becameEmpty()) syncToClient();
    }

    private ItemStack firstRepresentativeDrop(List<ItemStack> drops) {
        for (ItemStack stack : drops) {
            if (!stack.isEmpty()) {
                ItemStack result = stack.copy();
                result.setCount(1);
                return result;
            }
        }
        return ItemStack.EMPTY;
    }

    private void finishExcavation() {
        releaseRunningLimit();
        unregisterSharedColumns();
        targetScanner.clearCaches();
        columns.finishExcavation();
        layerTargetQueue.clear();
        filterSkipCooldownEndTick = Long.MIN_VALUE;
        nextLaserReadyTick = Long.MIN_VALUE;
        scanState = ExcavatorScanState.COMPLETE;
        clearActiveAnimation();
        setChangedAndSync();
    }

    private void clearActiveAnimation() {
        activeColumnIndex = -1;
        activeTarget = null;
        activeTargetBlock = null;
        workPhase = ExcavatorWorkPhase.NONE;
        phaseStartGameTime = level == null ? 0L : level.getGameTime();
        laserPoweredTicks = 0;
        laserEnergySpent = 0;
        laserVisualNeedsRestart = false;
    }

    private void resetAllWorkData() {
        releaseRunningLimit();
        unregisterSharedColumns();
        targetScanner.clearCaches();
        scanState = ExcavatorScanState.IDLE;
        columns.resetAll();
        layerTargetQueue.clear();
        blocksExcavated = 0;
        filterSkipCooldownEndTick = Long.MIN_VALUE;
        nextLaserReadyTick = Long.MIN_VALUE;
        clearStorageWaitState();
        clearActiveAnimation();
    }

    private void setChangedAndSync() {
        if (level instanceof ServerLevel serverLevel) syncFluidProtection(serverLevel);
        setChanged();
        syncToClient();
    }

    private void syncToClient() {
        if (level == null || level.isClientSide()) return;
        BlockState state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, 3);
    }

    @Override
    protected void saveAdditional(ValueOutput tag) {
        super.saveAdditional(tag);

        tag.putInt(TAG_DATA_VERSION, PERSISTENCE_VERSION);
        if (level != null) tag.putLong(TAG_SAVED_GAME_TIME, level.getGameTime());
        writeCommonData(tag, false);
        saveExcavationState(tag);
        saveInventories(tag);
        fuel.save(tag);
        for (int i = 0; i < networkFuels.length; i++) if (networkFuels[i] != Items.AIR) tag.putString("NetworkFuel" + i, BuiltInRegistries.ITEM.getKey(networkFuels[i]).toString());
        tag.putInt("NetworkFuelTarget", networkFuelTarget);
        tag.putInt("EnergyLimitPercent", energyStorage.getChargeLimitPercent());
        networkStorage.save(tag);
        upgrades.saveFilter(tag);
        deliveries.save(tag);
    }

    private void saveExcavationState(ValueOutput tag) {
        tag.putIntArray(TAG_SURFACE_HEIGHTS, columns.surfaceHeightsForSave());
        tag.putIntArray(TAG_CURRENT_HEIGHTS, columns.currentHeightsForSave());
        tag.putIntArray(TAG_ACTIVE_COLUMNS, columns.activeColumnsForSave());
        tag.putBoolean(TAG_EXCAVATION_INITIALIZED, columns.isExcavationInitialized());
        tag.putInt(TAG_ENERGY, getEnergyStored());
        if (filterSkipCooldownEndTick != Long.MIN_VALUE) {
            tag.putLong(TAG_FILTER_SKIP_COOLDOWN_END_TICK, filterSkipCooldownEndTick);
        }
    }

    private void saveInventories(ValueOutput tag) {
        outputInventory.serialize(tag.child(TAG_OUTPUT_INVENTORY));
        upgrades.inventory().serialize(tag.child(TAG_UPGRADE_INVENTORY));
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        // Drop inventories before the block entity is removed; clear slots to prevent duplicate drops.
        if (level instanceof ServerLevel) {
            releaseRunningLimit();
            dropAndClearInventory(getOutputInventory(), pos);
            dropAndClearInventory(getUpgradeInventory(), pos);
            dropAndClearInventory(getFuelInventory(), pos);
        }
        super.preRemoveSideEffects(pos, state);
    }

    private void dropAndClearInventory(ItemStackHandler inventory, BlockPos pos) {
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.isEmpty()) continue;
            net.minecraft.world.Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(), stack.copy());
            inventory.setStackInSlot(slot, ItemStack.EMPTY);
        }
    }

    @Override
    protected void loadAdditional(ValueInput tag) {
        super.loadAdditional(tag);

        loadCommonState(tag);
        if (tag.getBooleanOr(TAG_CLIENT_SYNC_ONLY, false)) {
            loadClientSyncState();
            if (level != null && level.isClientSide() && clientForceFieldStore != null)
                ExcavatorForceFieldManager.refreshFromBlockEntity(this);
            return;
        }

        int persistenceVersion = readPersistenceVersion(tag);
        loadedSavedGameTime = tag.getLong(TAG_SAVED_GAME_TIME).orElse(Long.MIN_VALUE);
        loadExcavationState(tag);
        loadInventories(tag);
        fuel.load(tag);
        for (int i = 0; i < networkFuels.length; i++) {
            String key = tag.getString("NetworkFuel" + i).orElse("");
            networkFuels[i] = key.isEmpty() ? Items.AIR : BuiltInRegistries.ITEM.getValue(Identifier.parse(key));
        }
        networkFuelTarget = Math.max(0, Math.min(64, tag.getIntOr("NetworkFuelTarget", 1)));
        energyStorage.setChargeLimitPercent(tag.getIntOr("EnergyLimitPercent", 100));
        networkStorage.load(tag);
        upgrades.loadFilter(tag);
        clampSelectionToAreaUpgrade();
        deliveries.load(tag);
        rebuildRuntimeStateAfterLoad();
        validateLoadedWorkState(persistenceVersion);
    }

    private int readPersistenceVersion(ValueInput tag) {
        return Math.max(0, tag.getIntOr(TAG_DATA_VERSION, 0));
    }

    private void loadCommonState(ValueInput tag) {
        selectionWidth = LaserExcavatorConfig.clampSelectionSize(
                tag.getInt(TAG_SELECTION_WIDTH).isPresent()
                        ? tag.getIntOr(TAG_SELECTION_WIDTH, 0)
                        : LaserExcavatorConfig.DEFAULT_WIDTH.get(),
                LaserExcavatorConfig.maxConfiguredHorizontalSize()
        );
        selectionHeight = LaserExcavatorConfig.clampSelectionSize(
                tag.getInt(TAG_SELECTION_HEIGHT).isPresent()
                        ? tag.getIntOr(TAG_SELECTION_HEIGHT, 0)
                        : LaserExcavatorConfig.DEFAULT_HEIGHT.get(),
                LaserExcavatorConfig.MAX_VERTICAL_SIZE.get()
        );
        selectionLength = LaserExcavatorConfig.clampSelectionSize(
                tag.getInt(TAG_SELECTION_LENGTH).isPresent()
                        ? tag.getIntOr(TAG_SELECTION_LENGTH, 0)
                        : LaserExcavatorConfig.DEFAULT_LENGTH.get(),
                LaserExcavatorConfig.maxConfiguredHorizontalSize()
        );

        scanState = ExcavatorScanState.byId(tag.getIntOr(TAG_SCAN_STATE, 0));
        excavationPattern = ExcavatorExcavationPattern.byId(tag.getIntOr(TAG_EXCAVATION_PATTERN, 0));
        layerTargetQueue.clear();
        int loadedHighestSurfaceY = tag.getInt(TAG_HIGHEST_SURFACE_Y).isPresent()
                ? tag.getIntOr(TAG_HIGHEST_SURFACE_Y, 0)
                : ExcavationScanner.NO_SURFACE;
        columns.loadSummary(
                tag.getIntOr(TAG_SCAN_INDEX, 0),
                loadedHighestSurfaceY,
                tag.getIntOr(TAG_ACTIVE_COLUMN_COUNT, 0)
        );
        blocksExcavated = Math.max(0, tag.getIntOr(TAG_BLOCKS_EXCAVATED, 0));
        syncedPendingDeliveryCount = Math.max(0, tag.getIntOr(TAG_PENDING_ITEM_COUNT, 0));
        workPhase = ExcavatorWorkPhase.byId(tag.getIntOr(TAG_WORK_PHASE, 0));
        phaseStartGameTime = tag.getLongOr(TAG_PHASE_START_GAME_TIME, 0L);
        laserPoweredTicks = Math.max(0, tag.getIntOr(TAG_LASER_POWERED_TICKS, 0));
        laserEnergySpent = Math.max(0, tag.getIntOr(TAG_LASER_ENERGY_SPENT, 0));

        columns.setSharedColumnsRegistered(false);
        laserVisualNeedsRestart = false;
        // Legacy charged-over-time shots are discarded during migration to immediate shots.
        if (workPhase == ExcavatorWorkPhase.LASER) {
            workPhase = ExcavatorWorkPhase.NONE;
            activeColumnIndex = -1;
            laserPoweredTicks = 0;
            laserEnergySpent = 0;
        }

        if (tag.getInt(TAG_ENERGY).isPresent()) {
            energyStorage.loadStoredEnergy(tag.getIntOr(TAG_ENERGY, 0));
        }
        activeTarget = tag.getLong(TAG_ACTIVE_TARGET).isPresent() ? BlockPos.of(tag.getLongOr(TAG_ACTIVE_TARGET, 0L)) : null;
        activeTargetBlock = tag.getString(TAG_ACTIVE_TARGET_BLOCK)
                .map(Identifier::tryParse)
                .flatMap(BuiltInRegistries.BLOCK::getOptional)
                .orElse(null);
    }

    private void loadClientSyncState() {
        columns.loadClientSyncState(
                scanState == ExcavatorScanState.EXCAVATING
                        || scanState == ExcavatorScanState.STORAGE_FULL
                        || scanState == ExcavatorScanState.COMPLETE
        );
    }

    private void loadExcavationState(ValueInput tag) {
        filterSkipCooldownEndTick = tag.getLong(TAG_FILTER_SKIP_COOLDOWN_END_TICK).orElse(Long.MIN_VALUE);
        nextLaserReadyTick = tag.getLong(TAG_NEXT_LASER_READY_TICK).orElse(Long.MIN_VALUE);
        columns.loadExcavationState(
                tag.getIntArray(TAG_SURFACE_HEIGHTS).orElseGet(() -> new int[0]),
                tag.getIntArray(TAG_CURRENT_HEIGHTS).orElseGet(() -> new int[0]),
                tag.getIntArray(TAG_ACTIVE_COLUMNS).orElseGet(() -> new int[0]),
                tag.getBooleanOr(TAG_EXCAVATION_INITIALIZED, false)
        );
    }

    private void loadInventories(ValueInput tag) {
        tag.child(TAG_OUTPUT_INVENTORY).ifPresent(inventoryTag -> {
            if (inventoryTag.getIntOr(TAG_INVENTORY_SIZE, 0) == OUTPUT_SLOTS)
                outputInventory.deserialize(inventoryTag);
        });
        tag.child(TAG_UPGRADE_INVENTORY).ifPresent(inventoryTag -> {
            if (inventoryTag.getIntOr(TAG_INVENTORY_SIZE, 0) == ExcavatorUpgradeManager.STORED_UPGRADE_SLOTS)
                upgrades.deserializeInventory(inventoryTag);
        });
    }

    private void rebuildRuntimeStateAfterLoad() {
        syncedPendingDeliveryCount = deliveries.pendingCount();
        columns.clampScanIndex(getTotalColumns());
    }

    private void validateLoadedWorkState(int persistenceVersion) {
        // Do not destructively recover data whose schema version exceeds the version supported by this build.
        if (persistenceVersion > PERSISTENCE_VERSION) return;

        int totalColumns = getTotalColumns();
        if (!columns.isExcavationInitialized()
                && scanState != ExcavatorScanState.IDLE
                && scanState != ExcavatorScanState.COMPLETE
                && !columns.hasExpectedSurfaceCount(totalColumns)) {
            resetAllWorkData();
            return;
        }

        if (columns.isExcavationInitialized() && !columns.hasExpectedCurrentCount(totalColumns)) {
            resetAllWorkData();
        }
    }

    private void writeCommonData(ValueOutput tag, boolean clientSyncOnly) {
        tag.putInt(TAG_SELECTION_WIDTH, selectionWidth);
        tag.putInt(TAG_SELECTION_HEIGHT, selectionHeight);
        tag.putInt(TAG_SELECTION_LENGTH, selectionLength);
        tag.putInt(TAG_SCAN_STATE, scanState.id());
        tag.putInt(TAG_EXCAVATION_PATTERN, excavationPattern.id());
        tag.putInt(TAG_SCAN_INDEX, columns.scanIndex());
        tag.putInt(TAG_HIGHEST_SURFACE_Y, columns.highestSurfaceY());
        tag.putInt(TAG_BLOCKS_EXCAVATED, blocksExcavated);
        tag.putInt(TAG_ACTIVE_COLUMN_COUNT, columns.activeCount());
        tag.putInt(TAG_PENDING_ITEM_COUNT, deliveries.pendingCount());

        if (!clientSyncOnly) {
            tag.putLong(TAG_NEXT_LASER_READY_TICK, nextLaserReadyTick);
            tag.putInt(TAG_WORK_PHASE, workPhase.id());
            tag.putLong(TAG_PHASE_START_GAME_TIME, phaseStartGameTime);
            tag.putInt(TAG_LASER_POWERED_TICKS, laserPoweredTicks);
            tag.putInt(TAG_LASER_ENERGY_SPENT, laserEnergySpent);
            if (activeTarget != null) {
                tag.putLong(TAG_ACTIVE_TARGET, activeTarget.asLong());
            }
            if (activeTargetBlock != null) {
                tag.putString(TAG_ACTIVE_TARGET_BLOCK, BuiltInRegistries.BLOCK.getKey(activeTargetBlock).toString());
            }
        } else {
            tag.putBoolean(TAG_CLIENT_SYNC_ONLY, true);
        }
    }

    private void writeCommonData(CompoundTag tag, boolean clientSyncOnly) {
        tag.putInt(TAG_SELECTION_WIDTH, selectionWidth);
        tag.putInt(TAG_SELECTION_HEIGHT, selectionHeight);
        tag.putInt(TAG_SELECTION_LENGTH, selectionLength);
        tag.putInt(TAG_SCAN_STATE, scanState.id());
        tag.putInt(TAG_EXCAVATION_PATTERN, excavationPattern.id());
        tag.putInt(TAG_SCAN_INDEX, columns.scanIndex());
        tag.putInt(TAG_HIGHEST_SURFACE_Y, columns.highestSurfaceY());
        tag.putInt(TAG_BLOCKS_EXCAVATED, blocksExcavated);
        tag.putInt(TAG_ACTIVE_COLUMN_COUNT, columns.activeCount());
        tag.putInt(TAG_PENDING_ITEM_COUNT, deliveries.pendingCount());

        if (!clientSyncOnly) {
            tag.putLong(TAG_NEXT_LASER_READY_TICK, nextLaserReadyTick);
            tag.putInt(TAG_WORK_PHASE, workPhase.id());
            tag.putLong(TAG_PHASE_START_GAME_TIME, phaseStartGameTime);
            tag.putInt(TAG_LASER_POWERED_TICKS, laserPoweredTicks);
            tag.putInt(TAG_LASER_ENERGY_SPENT, laserEnergySpent);
            if (activeTarget != null) {
                tag.putLong(TAG_ACTIVE_TARGET, activeTarget.asLong());
            }
            if (activeTargetBlock != null) {
                tag.putString(TAG_ACTIVE_TARGET_BLOCK, BuiltInRegistries.BLOCK.getKey(activeTargetBlock).toString());
            }
        } else {
            tag.putBoolean(TAG_CLIENT_SYNC_ONLY, true);
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        writeCommonData(tag, true);
        return tag;
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public Component getDisplayName() {
        return Component.literal("Excavator");
    }

    @Override
    public @Nullable AbstractContainerMenu createMenu(int containerId, Inventory inventory, Player player) {
        return new ExcavatorMenu(containerId, inventory, this);
    }
}
