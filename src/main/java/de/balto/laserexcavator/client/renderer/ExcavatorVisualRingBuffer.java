package de.balto.laserexcavator.client.renderer;

import java.util.AbstractList;
import java.util.RandomAccess;
import java.util.function.Consumer;
import java.util.function.ToLongFunction;

final class ExcavatorVisualRingBuffer<T> extends AbstractList<T> implements RandomAccess {
    private static Object[] pruneScratch = new Object[0];
    private final Consumer<T> recycler;
    private Object[] elements = new Object[16];
    private int head;
    private int size;

    ExcavatorVisualRingBuffer(Consumer<T> recycler) {
        this.recycler = recycler;
    }

    @Override
    public T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException(index);
        @SuppressWarnings("unchecked")
        T value = (T) elements[(head + index) & (elements.length - 1)];
        return value;
    }

    @Override
    public int size() {
        return size;
    }

    boolean addCapped(T value, int requestedMaxSize) {
        int maxSize = Math.max(1, requestedMaxSize);
        boolean evicted = false;

        if (size >= maxSize) {
            int removeCount = size - maxSize + 1;
            for (int i = 0; i < removeCount; i++) {
                @SuppressWarnings("unchecked")
                T removed = (T) elements[head];
                elements[head] = null;
                head = (head + 1) & (elements.length - 1);
                size--;
                recycler.accept(removed);
            }
            evicted = true;
        }

        ensureCapacity(Math.min(maxSize, size + 1));
        int tail = (head + size) & (elements.length - 1);
        elements[tail] = value;
        size++;
        modCount++;
        return evicted;
    }

    boolean addIfSpace(T value, int requestedMaxSize) {
        int maxSize = Math.max(1, requestedMaxSize);
        if (size >= maxSize) return false;

        ensureCapacity(Math.min(maxSize, size + 1));
        int tail = (head + size) & (elements.length - 1);
        elements[tail] = value;
        size++;
        modCount++;
        return true;
    }

    /** Compact expired entries (end <= gameTime) in one pass and return the earliest remaining end. */
    long removeExpiredAndFindNext(long gameTime, ToLongFunction<T> endTime) {
        return removeExpiredAndFindNext(gameTime, endTime, null);
    }

    long removeExpiredAndFindNext(long gameTime, ToLongFunction<T> endTime, Consumer<T> onExpired) {
        if (size == 0) return Long.MAX_VALUE;

        int oldSize = size;
        int write = 0;
        long nextExpiry = Long.MAX_VALUE;

        if (head == 0) {
            // The common non-wrapped case can compact directly in-place.
            for (int read = 0; read < oldSize; read++) {
                @SuppressWarnings("unchecked")
                T value = (T) elements[read];
                long end = endTime.applyAsLong(value);
                if (gameTime >= end) {
                    if (onExpired != null) onExpired.accept(value);
                    recycler.accept(value);
                    continue;
                }
                elements[write++] = value;
                if (end < nextExpiry) nextExpiry = end;
            }
            for (int i = write; i < oldSize; i++) elements[i] = null;
        } else {
            // Wrapped rings need scratch storage to avoid overwriting unread entries; reuse one client-thread
            // array.
            ensurePruneScratch(oldSize);
            for (int read = 0; read < oldSize; read++) {
                T value = get(read);
                long end = endTime.applyAsLong(value);
                if (gameTime >= end) {
                    if (onExpired != null) onExpired.accept(value);
                    recycler.accept(value);
                    continue;
                }
                pruneScratch[write++] = value;
                if (end < nextExpiry) nextExpiry = end;
            }
            for (int i = 0; i < oldSize; i++) {
                elements[(head + i) & (elements.length - 1)] = null;
            }
            System.arraycopy(pruneScratch, 0, elements, 0, write);
            for (int i = 0; i < write; i++) pruneScratch[i] = null;
            head = 0;
        }

        if (write != oldSize) modCount++;
        size = write;
        return nextExpiry;
    }

    void clearAndRecycle() {
        for (int i = 0; i < size; i++) {
            int index = (head + i) & (elements.length - 1);
            @SuppressWarnings("unchecked")
            T value = (T) elements[index];
            elements[index] = null;
            recycler.accept(value);
        }
        if (size > 0) modCount++;
        head = 0;
        size = 0;
    }

    private void ensureCapacity(int required) {
        if (required <= elements.length) return;

        int newCapacity = elements.length;
        while (newCapacity < required) {
            newCapacity = Math.max(newCapacity + 1, newCapacity << 1);
        }

        Object[] grown = new Object[newCapacity];
        for (int i = 0; i < size; i++) {
            grown[i] = get(i);
        }
        elements = grown;
        head = 0;
        modCount++;
    }

    private static void ensurePruneScratch(int required) {
        if (pruneScratch.length >= required) return;
        int capacity = Math.max(16, pruneScratch.length);
        while (capacity < required) capacity <<= 1;
        pruneScratch = new Object[capacity];
    }
}
