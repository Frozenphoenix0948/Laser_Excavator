package de.balto.laserexcavator.integration.storage;

import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import com.refinedmods.refinedstorage.common.api.support.network.NetworkNodeContainerProvider;
import com.refinedmods.refinedstorage.common.support.network.SimpleConnectionStrategy;
import com.refinedmods.refinedstorage.neoforge.api.RefinedStorageNeoForgeApi;
import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.node.NetworkNode;
import com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent;
import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.blockentities.ModBlockEntities;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import org.jetbrains.annotations.Nullable;

public final class RsStorageLink implements StorageLink {
    private final ExcavatorBlockEntity excavator;
    private final NetworkNode node = new NetworkNode() {
        private Network network;
        @Override public @Nullable Network getNetwork() { return network; }
        @Override public void setNetwork(@Nullable Network network) { this.network = network; }
    };
    private final NetworkNodeContainerProvider provider;
    private boolean started;

    public RsStorageLink(ExcavatorBlockEntity excavator) {
        this.excavator = excavator;
        var api = RefinedStorageApi.INSTANCE;
        provider = api.createNetworkNodeContainerProvider();
        provider.addContainer(api.createNetworkNodeContainer(excavator, node)
                .connectionStrategy(new SimpleConnectionStrategy(excavator.getBlockPos())).build());
    }

    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(RefinedStorageNeoForgeApi.INSTANCE.getNetworkNodeContainerProviderCapability(),
                ModBlockEntities.EXCAVATOR.get(),
                (excavator, side) -> {
                    var link = excavator.hasStorageUpgrade() ? excavator.getRsStorageHost() : null;
                    return link == null ? null : link.provider;
                });
    }

    public void start(ServerLevel level) {
        if (started) return;
        provider.initialize(level, null);
        started = true;
    }

    public void destroy() {
        if (!started) return;
        if (excavator.getLevel() instanceof ServerLevel level) {
            provider.remove(level);
        }
        started = false;
    }

    private @Nullable StorageNetworkComponent storage() {
        Network network = started ? node.getNetwork() : null;
        return network == null ? null : network.getComponent(StorageNetworkComponent.class);
    }

    @Override public boolean connected() { return storage() != null; }
    @Override public int insert(ItemStack stack, boolean simulate) {
        var storage = storage();
        if (storage == null || stack.isEmpty()) return 0;
        return (int) storage.insert(ItemResource.ofItemStack(stack), stack.getCount(),
                simulate ? Action.SIMULATE : Action.EXECUTE, Actor.EMPTY);
    }
    @Override public int extract(ItemStack stack, int amount, boolean simulate) {
        var storage = storage();
        if (storage == null || stack.isEmpty() || amount <= 0) return 0;
        return (int) storage.extract(ItemResource.ofItemStack(stack), amount,
                simulate ? Action.SIMULATE : Action.EXECUTE, Actor.EMPTY);
    }
}
