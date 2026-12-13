package de.balto.laserexcavator.client.renderer;

import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.TransportVisual;

final class ExcavatorTransportManager {
    private final ExcavatorTransportStore store;
    private long nextExpiry = Long.MAX_VALUE;

    ExcavatorTransportManager(ExcavatorTransportStore store) {
        this.store = store;
    }

    boolean hasCapacity(int maxSize) {
        return store.hasCapacity(maxSize);
    }

    boolean add(TransportVisual visual, int maxSize) {
        if (!store.add(visual, maxSize)) return false;
        nextExpiry = Math.min(nextExpiry, visual.startGameTime() + visual.totalDurationTicks());
        return true;
    }

    void prune(long gameTime) {
        if (gameTime >= nextExpiry) nextExpiry = store.prune(gameTime);
    }

    long removalRevision() {
        return store.removalRevision();
    }

    long removalSequence(long revision) {
        return store.removalSequence(revision);
    }

    long resetRevision() {
        return store.resetRevision();
    }

    void clear() {
        store.clear();
        nextExpiry = Long.MAX_VALUE;
    }
}
