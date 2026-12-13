package de.balto.laserexcavator.integration.storage;

import com.refinedmods.refinedstorage.api.network.INetwork;
import com.refinedmods.refinedstorage.api.util.Action;
import com.refinedmods.refinedstorage.api.util.IComparer;
import com.refinedmods.refinedstorage.util.NetworkUtils;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

public final class RsStorageLink implements StorageLink {
    private final ExcavatorBlockEntity excavator;
    private boolean started;

    public RsStorageLink(ExcavatorBlockEntity excavator) { this.excavator = excavator; }
    public void start(ServerLevel level) { started = true; }
    public void destroy() { started = false; }

    private @Nullable INetwork storage() {
        if (!started || !(excavator.getLevel() instanceof ServerLevel level)) return null;
        for (Direction side : Direction.values()) {
            var pos = excavator.getBlockPos().relative(side);
            if (!level.hasChunkAt(pos)) continue;
            var node = NetworkUtils.getNodeFromBlockEntity(level.getBlockEntity(pos));
            if (node == null || !node.canConduct(side.getOpposite())) continue;
            var network = node.getNetwork();
            if (network != null && network.canRun()) return network;
        }
        return null;
    }

    @Override public boolean connected() { return storage() != null; }
    @Override public int insert(ItemStack stack, boolean simulate) {
        var storage = storage();
        if (storage == null || stack.isEmpty()) return 0;
        return stack.getCount() - storage.insertItem(stack, stack.getCount(), simulate ? Action.SIMULATE : Action.PERFORM).getCount();
    }
    @Override public int extract(ItemStack stack, int amount, boolean simulate) {
        var storage = storage();
        if (storage == null || stack.isEmpty() || amount <= 0) return 0;
        return storage.extractItem(stack, amount, IComparer.COMPARE_NBT, simulate ? Action.SIMULATE : Action.PERFORM).getCount();
    }
}
