package de.balto.laserexcavator.integration.storage;

import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.nbt.CompoundTag;

import net.minecraftforge.fml.ModList;
import java.util.List;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.util.LazyOptional;

public final class NetworkStorage {
    private final ExcavatorBlockEntity excavator;
    private AeStorageLink ae;
    private RsStorageLink rs;
    private boolean started;

    public NetworkStorage(ExcavatorBlockEntity excavator) { this.excavator = excavator; }
    public static boolean available() {
        return ModList.get().isLoaded("ae2") || ModList.get().isLoaded("refinedstorage");
    }
    public void tick(ServerLevel level) {
        if (!excavator.hasStorageUpgrade()) {
            if (ae != null) {
                ae.destroy();
                ae = null;
                refreshConnections(level);
            }
            if (rs != null) {
                rs.destroy();
                rs = null;
                refreshConnections(level);
            }
            started = false;
            return;
        }
        if (ModList.get().isLoaded("ae2") && ae == null) ae = new AeStorageLink(excavator);
        if (ae != null && !started) {
            ae.start();
            started = true;
            refreshConnections(level);
        }
        if (ModList.get().isLoaded("refinedstorage") && rs == null) {
            rs = new RsStorageLink(excavator);
            rs.start(level);
            refreshConnections(level);
        }
    }
    public void close() {
        if (ae != null) ae.destroy();
        ae = null;
        if (rs != null) {
            rs.destroy();
            rs = null;
            if (excavator.getLevel() instanceof ServerLevel level) refreshConnections(level);
        }
        started = false;
    }
    private void refreshConnections(ServerLevel level) {
        level.updateNeighborsAt(excavator.getBlockPos(), excavator.getBlockState().getBlock());
    }
    public <T> LazyOptional<T> capability(Capability<T> cap) {
        if (ae != null && excavator.hasStorageUpgrade()) return ae.capability(cap);
        return LazyOptional.empty();
    }
    public AeStorageLink aeHost() { return ae; }
    public RsStorageLink rsHost() { return rs; }
    public void save(CompoundTag tag) { if (ae != null) { CompoundTag node = new CompoundTag(); ae.save(node); tag.put("AeNode", node); } }
    public void load(CompoundTag tag) {
        if (ModList.get().isLoaded("ae2") && tag.contains("AeNode")) {
            ae = new AeStorageLink(excavator);
            ae.load(tag.getCompound("AeNode"));
        }
    }
    public StorageLink active() {
        if (ae != null && ae.connected()) return ae;
        return rs != null && rs.connected() ? rs : null;
    }
    public boolean canFit(List<ItemStack> stacks) { StorageLink link = active(); return link != null && link.canFit(stacks); }
    public int insert(ItemStack stack) { StorageLink link = active(); return link == null ? 0 : link.insert(stack, false); }
    public int extract(ItemStack stack, int amount) { StorageLink link = active(); return link == null ? 0 : link.extract(stack, amount, false); }
}
