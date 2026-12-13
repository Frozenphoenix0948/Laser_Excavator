package de.balto.laserexcavator.client.renderer;

import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.IngestionStats;
import de.balto.laserexcavator.client.renderer.ExcavatorClientVisuals.TransportVisual;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

final class ExcavatorTransportStore {
    private static final int MAX_RECYCLED = 32_768;
    private static final int REMOVAL_HISTORY_SIZE = 256;
    private static ArrayDeque<TransportVisual> POOL = new ArrayDeque<>();

    static void clearPool() {
        POOL = new ArrayDeque<>();
    }

    private final ExcavatorVisualRingBuffer<TransportVisual> storage;
    private final List<TransportVisual> view;
    private long[] removedSequences;
    private long removalRevision;
    private long resetRevision;
    private final Consumer<TransportVisual> expiryRecorder = visual -> recordRemoval(visual.sequenceId());

    ExcavatorTransportStore(boolean mutable) {
        storage = mutable ? new ExcavatorVisualRingBuffer<>(ExcavatorTransportStore::recycle) : null;
        view = mutable ? Collections.unmodifiableList(storage) : List.of();
    }

    List<TransportVisual> visuals() {
        return view;
    }

    boolean hasCapacity(int maxSize) {
        return storage.size() < Math.max(1, maxSize);
    }

    boolean add(TransportVisual visual, int maxSize) {
        if (!storage.addIfSpace(visual, maxSize)) {
            recycle(visual);
            return false;
        }
        return true;
    }

    long prune(long gameTime) {
        return storage.removeExpiredAndFindNext(gameTime,
                transport -> transport.startGameTime() + transport.totalDurationTicks(),
                expiryRecorder);
    }

    long removalRevision() {
        return removalRevision;
    }

    long removalSequence(long revision) {
        if (removedSequences == null || revision < 1 || revision > removalRevision
                || removalRevision - revision >= REMOVAL_HISTORY_SIZE) return Long.MIN_VALUE;
        return removedSequences[(int) ((revision - 1) & (REMOVAL_HISTORY_SIZE - 1))];
    }

    long resetRevision() {
        return resetRevision;
    }

    private void recordRemoval(long sequenceId) {
        if (removedSequences == null) removedSequences = new long[REMOVAL_HISTORY_SIZE];
        removedSequences[(int) (removalRevision++ & (REMOVAL_HISTORY_SIZE - 1))] = sequenceId;
    }

    void clear() {
        if (storage != null) storage.clearAndRecycle();
        removedSequences = null;
        removalRevision = 0L;
        resetRevision++;
    }

    static TransportVisual acquire(IngestionStats stats) {
        TransportVisual visual = POOL.pollFirst();
        if (visual == null) {
            visual = new TransportVisual();
            if (stats != null) stats.transportAllocations++;
        } else if (stats != null) {
            stats.transportPoolReuses++;
        }
        return visual;
    }

    private static void recycle(TransportVisual visual) {
        if (visual == null || POOL.size() >= MAX_RECYCLED) return;
        visual.clearPooledReferences();
        POOL.addFirst(visual);
    }
}
