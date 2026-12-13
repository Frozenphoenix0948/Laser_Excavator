package de.balto.laserexcavator.integration.storage;

import net.minecraft.world.item.ItemStack;
import java.util.List;

public interface StorageLink {
    boolean connected();
    int insert(ItemStack stack, boolean simulate);
    int extract(ItemStack stack, int amount, boolean simulate);
    default boolean canFit(List<ItemStack> drops) {
        if (!connected()) return false;
        for (ItemStack stack : drops) if (!stack.isEmpty() && insert(stack, true) < stack.getCount()) return false;
        return true;
    }
}
