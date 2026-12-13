package de.balto.laserexcavator.client.renderer;

import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorScanState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

public final class ExcavatorForceFieldManager {
    private static final Set<ExcavatorBlockEntity> LOADED_CLIENT_EXCAVATORS = Collections.newSetFromMap(new WeakHashMap<>());

    private ExcavatorForceFieldManager() {
    }

    public static void onClientLoaded(ExcavatorBlockEntity blockEntity) {
        LOADED_CLIENT_EXCAVATORS.add(blockEntity);
        refreshFromBlockEntity(blockEntity);
    }

    public static void onClientRemoved(ExcavatorBlockEntity blockEntity) {
        LOADED_CLIENT_EXCAVATORS.remove(blockEntity);
    }

    public static ExcavatorForceFieldStore createInitializedStore(ExcavatorBlockEntity blockEntity) {
        ExcavatorForceFieldStore store = new ExcavatorForceFieldStore();
        updateStore(store, blockEntity);
        refreshEnergy(store, blockEntity);
        return store;
    }

    public static void refreshFromBlockEntity(ExcavatorBlockEntity blockEntity) {
        ExcavatorForceFieldStore store = blockEntity.getClientForceFieldStore();
        updateStore(store, blockEntity);
        ExcavatorScanState state = store.scanState();
        if ((state == ExcavatorScanState.IDLE || state == ExcavatorScanState.SCANNING) && blockEntity.getLevel() instanceof ClientLevel clientLevel) {
            ExcavatorClientVisuals.clear(clientLevel, blockEntity.getBlockPos());
        }
        refreshEnergy(store, blockEntity);
    }

    public static void refreshLoadedForConfigChange() {
        for (ExcavatorBlockEntity blockEntity : LOADED_CLIENT_EXCAVATORS) {
            if (blockEntity.getLevel() != null && blockEntity.getLevel().isClientSide() && !blockEntity.isRemoved()) {
                refreshFromBlockEntity(blockEntity);
            }
        }
    }

    private static void updateStore(ExcavatorForceFieldStore store, ExcavatorBlockEntity blockEntity) {
        store.update(blockEntity.getExcavatorArea(), blockEntity.getScanState(), blockEntity.getBlockPos(), blockEntity.getForceFieldY());
    }

    public static void onVisualActivityChanged(ClientLevel level, BlockPos excavatorPos, boolean hasVisuals) {
        if (!level.hasChunkAt(excavatorPos)) return;
        if (!(level.getBlockEntity(excavatorPos) instanceof ExcavatorBlockEntity blockEntity) || blockEntity.isRemoved() || !LOADED_CLIENT_EXCAVATORS.contains(blockEntity)) return;
        refreshEnergy(blockEntity.getClientForceFieldStore(), blockEntity, hasVisuals);
    }

    private static void refreshEnergy(ExcavatorForceFieldStore store, ExcavatorBlockEntity blockEntity) {
        boolean hasVisuals = blockEntity.getLevel() instanceof ClientLevel level && ExcavatorClientVisuals.get(level, blockEntity.getBlockPos()).hasAny();
        refreshEnergy(store, blockEntity, hasVisuals);
    }

    private static void refreshEnergy(ExcavatorForceFieldStore store, ExcavatorBlockEntity blockEntity, boolean hasVisuals) {
        ExcavatorScanState state = store.scanState();
        store.setEnergized(state == ExcavatorScanState.READY || state == ExcavatorScanState.EXCAVATING || state == ExcavatorScanState.STORAGE_FULL || blockEntity.hasPendingDeliveries() || hasVisuals);
    }
}
