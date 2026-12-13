package de.balto.laserexcavator.integration.storage;

import appeng.api.AECapabilities;
import appeng.api.networking.GridFlags;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridNodeListener;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.IManagedGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.StorageHelper;
import appeng.api.config.Actionable;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.blockentities.ModBlockEntities;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import org.jetbrains.annotations.Nullable;

public final class AeStorageLink implements StorageLink, IInWorldGridNodeHost, IActionHost {
    private final ExcavatorBlockEntity excavator;
    private final IManagedGridNode node;
    private final IActionSource source;

    public AeStorageLink(ExcavatorBlockEntity excavator) {
        this.excavator = excavator;
        node = GridHelper.createManagedNode(this, new IGridNodeListener<>() {
            @Override public void onSaveChanges(AeStorageLink owner, IGridNode gridNode) { owner.excavator.setChanged(); }
        }).setFlags(GridFlags.REQUIRE_CHANNEL).setInWorldNode(true).setVisualRepresentation(excavator.getBlockState().getBlock());
        source = IActionSource.ofMachine(this);
    }

    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(AECapabilities.IN_WORLD_GRID_NODE_HOST, ModBlockEntities.EXCAVATOR.get(),
                (excavator, context) -> excavator.hasStorageUpgrade() ? excavator.getAeStorageHost() : null);
    }

    public void start() { if (!node.isReady() && excavator.getLevel() != null) node.create(excavator.getLevel(), excavator.getBlockPos()); }
    public void destroy() { if (node.isReady()) node.destroy(); }
    public void save(ValueOutput tag) { node.serialize(tag); }
    public void load(ValueInput tag) { node.deserialize(tag); }

    @Override public @Nullable IGridNode getGridNode(Direction side) { return excavator.hasStorageUpgrade() ? node.getNode() : null; }
    @Override public @Nullable IGridNode getActionableNode() { return node.getNode(); }
    @Override public boolean connected() { return node.isActive() && node.getGrid() != null; }

    @Override public int insert(ItemStack stack, boolean simulate) {
        if (stack.isEmpty() || !connected()) return 0;
        AEItemKey key = AEItemKey.of(stack);
        if (key == null) return 0;
        var grid = node.getGrid();
        return (int) StorageHelper.poweredInsert(grid.getEnergyService(), grid.getStorageService().getInventory(),
                key, stack.getCount(), source, simulate ? Actionable.SIMULATE : Actionable.MODULATE);
    }

    @Override public int extract(ItemStack stack, int amount, boolean simulate) {
        if (stack.isEmpty() || amount <= 0 || !connected()) return 0;
        AEItemKey key = AEItemKey.of(stack);
        if (key == null) return 0;
        var grid = node.getGrid();
        return (int) StorageHelper.poweredExtraction(grid.getEnergyService(), grid.getStorageService().getInventory(),
                key, amount, source, simulate ? Actionable.SIMULATE : Actionable.MODULATE);
    }
}
