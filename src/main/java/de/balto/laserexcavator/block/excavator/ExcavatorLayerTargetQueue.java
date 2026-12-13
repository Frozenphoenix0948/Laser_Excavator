package de.balto.laserexcavator.block.excavator;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Max-heap ordered by highest remaining Y, then row-major column index (z * width + x). Unloaded chunks are
 * suspended without losing cursors; reload or shared-height changes restore heap order.
 */
public final class ExcavatorLayerTargetQueue {
    private int[] heap = new int[0];
    private int[] heapPositions = new int[0];
    private int[] activeSlots = new int[0];
    private int[] heights = new int[0];
    // Chunk suspension is transient: never discard the saved column cursor.
    private boolean[] suspendedColumns = new boolean[0];
    private final Set<Long> suspendedChunks = new HashSet<>();
    private long nextChunkRetryTick = Long.MIN_VALUE;
    private int size;
    private boolean initialized;
    private long observedRevision = Long.MIN_VALUE;

    public boolean isInitialized() {
        return initialized;
    }

    public boolean isSynchronized(ExcavatorColumnState columns) {
        return initialized && observedRevision == columns.targetRevision();
    }

    public void markSynchronized(ExcavatorColumnState columns) {
        if (initialized) observedRevision = columns.targetRevision();
    }

    public void ensureSynchronized(ExcavatorColumnState columns) {
        if (!isSynchronized(columns)) rebuild(columns);
    }

    public void clear() {
        heap = new int[0];
        heapPositions = new int[0];
        activeSlots = new int[0];
        heights = new int[0];
        suspendedColumns = new boolean[0];
        suspendedChunks.clear();
        nextChunkRetryTick = Long.MIN_VALUE;
        size = 0;
        initialized = false;
        observedRevision = Long.MIN_VALUE;
    }

    public void rebuild(ExcavatorColumnState columns) {
        int capacity = columns.currentHeightCount();
        heap = new int[capacity];
        heapPositions = new int[capacity];
        activeSlots = new int[capacity];
        heights = new int[capacity];
        // A shared-column edit may require rebuilding while chunks remain unloaded.
        if (suspendedColumns.length != capacity) {
            suspendedColumns = new boolean[capacity];
            suspendedChunks.clear();
        }
        Arrays.fill(heapPositions, -1);
        Arrays.fill(activeSlots, -1);
        size = 0;
        for (int slot = 0; slot < columns.activeCount(); slot++) {
            int col = columns.activeColumnAt(slot);
            if (col < 0 || col >= capacity) continue;
            activeSlots[col] = slot;
            heights[col] = columns.currentHeight(col);
            if (suspendedColumns[col]) continue;
            heap[size] = col;
            heapPositions[col] = size++;
        }
        for (int i = size / 2 - 1; i >= 0; i--) siftDown(i);
        initialized = true;
        observedRevision = columns.targetRevision();
    }

    /** Highest remaining layer; at the same height, first X then Z. */
    public int peekColumn() {
        return size == 0 ? -1 : heap[0];
    }

    public int activeSlot(int col) {
        return col < 0 || col >= activeSlots.length ? -1 : activeSlots[col];
    }

    public void updateHeight(int col, int nextY) {
        if (!initialized || col < 0 || col >= heapPositions.length) return;
        int pos = heapPositions[col];
        if (heights[col] == nextY) return;
        heights[col] = nextY;
        // Pending columns continue receiving shared-height updates.
        if (pos < 0) return;
        if (pos > 0 && greater(heap[pos], heap[(pos - 1) >>> 1])) siftUp(pos);
        else siftDown(pos);
    }

    /** Call before removing an active column from the dense column array. */
    public void beforeRemove(ExcavatorColumnState columns, int activeSlot) {
        if (!initialized || activeSlot < 0 || activeSlot >= columns.activeCount()) return;
        int removed = columns.activeColumnAt(activeSlot);
        int moved = columns.activeColumnAt(columns.activeCount() - 1);
        if (removed >= 0 && removed < activeSlots.length) activeSlots[removed] = -1;
        if (moved != removed && moved >= 0 && moved < activeSlots.length) activeSlots[moved] = activeSlot;
        if (removed < 0 || removed >= heapPositions.length) return;
        removeFromHeap(removed);
    }

    /** Suspend unavailable chunks as a unit (at most 256 columns) without marking them complete. */
    public void suspendChunk(int chunkX, int chunkZ, ExcavatorArea area) {
        if (!initialized) return;
        if (!suspendedChunks.add(chunkKey(chunkX, chunkZ))) return;
        forEachColumnInChunk(area, chunkX, chunkZ, col -> {
            suspendedColumns[col] = true;
            removeFromHeap(col);
        });
        nextChunkRetryTick = Long.MIN_VALUE;
    }

    /** Retry unloaded chunks every ten ticks; restored targets rejoin the height/row-priority heap. */
    public void restoreLoadedChunks(ServerLevel level, ExcavatorArea area, ExcavatorColumnState columns) {
        if (suspendedChunks.isEmpty()) return;
        long now = level.getGameTime();
        if (now < nextChunkRetryTick) return;
        nextChunkRetryTick = now + 10L;
        Iterator<Long> it = suspendedChunks.iterator();
        while (it.hasNext()) {
            long key = it.next();
            int chunkX = (int) (key >> 32);
            int chunkZ = (int) key;
            LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
            if (chunk == null) continue;
            it.remove();
            forEachColumnInChunk(area, chunkX, chunkZ, col -> {
                suspendedColumns[col] = false;
                if (activeSlots[col] < 0 || heapPositions[col] >= 0) return;
                heights[col] = columns.currentHeight(col);
                int pos = size++;
                heap[pos] = col;
                heapPositions[col] = pos;
                siftUp(pos);
            });
        }
    }

    public int suspendedChunkCount() {
        return suspendedChunks.size();
    }

    private void removeFromHeap(int col) {
        if (col < 0 || col >= heapPositions.length) return;
        int pos = heapPositions[col];
        if (pos < 0) return;
        heapPositions[col] = -1;
        int last = heap[--size];
        if (pos < size) {
            heap[pos] = last;
            heapPositions[last] = pos;
            if (pos > 0 && greater(last, heap[(pos - 1) >>> 1])) siftUp(pos);
            else siftDown(pos);
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    private static void forEachColumnInChunk(
            ExcavatorArea area, int chunkX, int chunkZ, java.util.function.IntConsumer action
    ) {
        int minX = Math.max(area.min().getX(), chunkX << 4);
        int maxX = Math.min(area.max().getX(), (chunkX << 4) + 15);
        int minZ = Math.max(area.min().getZ(), chunkZ << 4);
        int maxZ = Math.min(area.max().getZ(), (chunkZ << 4) + 15);
        if (minX > maxX || minZ > maxZ) return;
        for (int z = minZ; z <= maxZ; z++) {
            int row = (z - area.min().getZ()) * area.sizeX();
            for (int x = minX; x <= maxX; x++) {
                action.accept(row + x - area.min().getX());
            }
        }
    }

    // Column index is (worldZ-minZ)*sizeX+(worldX-minX); smaller wins at equal Y.
    private boolean greater(int a, int b) {
        return heights[a] > heights[b]
                || (heights[a] == heights[b] && a < b);
    }

    private void siftUp(int index) {
        int col = heap[index];
        while (index > 0) {
            int parent = (index - 1) >>> 1;
            int other = heap[parent];
            if (!greater(col, other)) break;
            heap[index] = other;
            heapPositions[other] = index;
            index = parent;
        }
        heap[index] = col;
        heapPositions[col] = index;
    }

    private void siftDown(int index) {
        int col = heap[index];
        int half = size >>> 1;
        while (index < half) {
            int child = index * 2 + 1;
            int right = child + 1;
            if (right < size && greater(heap[right], heap[child])) child = right;
            int other = heap[child];
            if (!greater(other, col)) break;
            heap[index] = other;
            heapPositions[other] = index;
            index = child;
        }
        heap[index] = col;
        heapPositions[col] = index;
    }
}
