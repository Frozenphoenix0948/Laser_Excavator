package de.balto.laserexcavator.network.excavator;

import net.minecraft.network.RegistryFriendlyByteBuf;

/** Common bounded wire primitives shared by the independent visual payloads. */
final class ExcavatorVisualPacketCodecs {
    private ExcavatorVisualPacketCodecs() {}

    static int readSectionEnd(RegistryFriendlyByteBuf buf, String label) {
        int length = buf.readInt();
        if (length < 0 || length > buf.readableBytes())
            throw new IllegalArgumentException("Invalid " + label + " section length: " + length);
        return buf.readerIndex() + length;
    }

    static void requireSectionEnd(RegistryFriendlyByteBuf buf, int end, String label) {
        if (buf.readerIndex() != end)
            throw new IllegalArgumentException("Invalid " + label + " section size");
    }

    static int readBoundedCount(RegistryFriendlyByteBuf buf, String label, int max) {
        int value = buf.readVarInt();
        if (value < 0 || value > max)
            throw new IllegalArgumentException("Invalid " + label + " count: " + value + " (max " + max + ")");
        return value;
    }

    static int readNonNegativeVarInt(RegistryFriendlyByteBuf buf, String label) {
        int value = buf.readVarInt();
        if (value < 0) throw new IllegalArgumentException("Invalid " + label + ": " + value);
        return value;
    }

    static int readPositiveVarInt(RegistryFriendlyByteBuf buf, String label) {
        int value = buf.readVarInt();
        if (value <= 0) throw new IllegalArgumentException("Invalid " + label + ": " + value);
        return value;
    }

    static void writeSignedVarInt(RegistryFriendlyByteBuf buf, int value) {
        buf.writeVarInt((value << 1) ^ (value >> 31));
    }

    static int readSignedVarInt(RegistryFriendlyByteBuf buf) {
        int encoded = buf.readVarInt();
        return (encoded >>> 1) ^ -(encoded & 1);
    }

    static void requireLength(String label, int actual, int expected) {
        if (actual != expected)
            throw new IllegalArgumentException("Mismatched " + label + " length: " + actual + " != " + expected);
    }
}
