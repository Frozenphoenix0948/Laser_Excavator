package de.balto.laserexcavator.client.renderer;

import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.IngestionStats;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.LaserVisual;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;

final class ExcavatorLaserStore {
    private static final int MAX_RECYCLED = 32_768;
    private static ArrayDeque<LaserVisual> POOL = new ArrayDeque<>();

    static void clearPool() {
        POOL = new ArrayDeque<>();
    }

    private final ExcavatorVisualRingBuffer<LaserVisual> storage;
    private final List<LaserVisual> view;

    ExcavatorLaserStore(boolean mutable) {
        storage = mutable ? new ExcavatorVisualRingBuffer<>(ExcavatorLaserStore::recycle) : null;
        view = mutable ? Collections.unmodifiableList(storage) : List.of();
    }

    List<LaserVisual> visuals() {
        return view;
    }

    LaserVisual matching(float x, float y, float z) {
        for (int i = 0, size = storage.size(); i < size; i++) {
            LaserVisual visual = storage.get(i);
            if (visual.localX() == x && visual.localBottomY() == y && visual.localZ() == z) return visual;
        }
        return null;
    }

    boolean add(float x, float y, float z, long start, long end, float invDuration,
                int maxSize, IngestionStats stats) {
        return storage.addCapped(acquire(x, y, z, start, end, invDuration, stats), maxSize);
    }

    long prune(long gameTime) {
        return storage.removeExpiredAndFindNext(gameTime, LaserVisual::endGameTime);
    }

    void clear() {
        if (storage != null) storage.clearAndRecycle();
    }

    private static LaserVisual acquire(float x, float y, float z, long start, long end, float invDuration,
                                       IngestionStats stats) {
        LaserVisual visual = POOL.pollFirst();
        if (visual == null) {
            visual = new LaserVisual();
            if (stats != null) stats.laserAllocations++;
        } else if (stats != null) {
            stats.laserPoolReuses++;
        }
        return visual.init(x, y, z, start, end, invDuration);
    }

    private static void recycle(LaserVisual visual) {
        if (visual != null && POOL.size() < MAX_RECYCLED) POOL.addFirst(visual);
    }
}
