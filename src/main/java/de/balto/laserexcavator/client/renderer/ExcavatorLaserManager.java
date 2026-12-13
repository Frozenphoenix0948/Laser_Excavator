package de.balto.laserexcavator.client.renderer;

import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.IngestionStats;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.LaserVisual;

final class ExcavatorLaserManager {
    private final ExcavatorLaserStore store;
    private long nextExpiry = Long.MAX_VALUE;
    private long revision;

    long revision() { return revision; }

    ExcavatorLaserManager(ExcavatorLaserStore store) {
        this.store = store;
    }

    boolean addOrRefresh(float x, float y, float z, long start, long end, float invDuration,
                         int maxSize, IngestionStats stats) {
        revision++;
        LaserVisual existing = store.matching(x, y, z);
        if (existing != null) {
            existing.init(x, y, z, start, end, invDuration);
            nextExpiry = Math.min(nextExpiry, end);
            return false;
        }
        boolean evicted = store.add(x, y, z, start, end, invDuration, maxSize, stats);
        nextExpiry = Math.min(nextExpiry, end);
        return evicted;
    }

    void prune(long gameTime) {
        if (gameTime >= nextExpiry) {
            nextExpiry = store.prune(gameTime);
            revision++;
        }
    }

    void clear() {
        revision++;
        store.clear();
        nextExpiry = Long.MAX_VALUE;
    }
}
