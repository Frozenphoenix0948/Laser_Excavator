package de.balto.laserexcavator.network.excavator;

import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.objects.Object2IntOpenCustomHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

import static de.balto.laserexcavator.LaserExcavator.MODID;

/** Independent transport visual packet; skips the entire packet body if transports are disabled. */
public final class ExcavatorTransportBatchPayload implements CustomPacketPayload {
    public static final int MAX_EVENTS = 4096;
    public static final Type<ExcavatorTransportBatchPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "excavator_transport_batch"));

    private static final Hash.Strategy<ItemStack> STACK_STRATEGY = new Hash.Strategy<>() {
        @Override
        public int hashCode(ItemStack stack) {
            return stack == null ? 0 : ItemStack.hashItemAndComponents(stack);
        }

        @Override
        public boolean equals(ItemStack a, ItemStack b) {
            return a == b || a != null && b != null && ItemStack.isSameItemSameComponents(a, b);
        }
    };

    private final long serverGameTime;
    private final BlockPos[] positions;
    private final int[] starts, counts, deltaX, deltaY, deltaZ, durationTicks, forceFieldYOffset, ages;
    private final ItemStack[] stacks;
    private final int eventCount;

    public static final StreamCodec<RegistryFriendlyByteBuf, ExcavatorTransportBatchPayload> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ExcavatorTransportBatchPayload decode(RegistryFriendlyByteBuf buf) {
            long time = buf.readVarLong();
            int bodyEnd = ExcavatorVisualPacketCodecs.readSectionEnd(buf, "transport batch");
            if (!LaserExcavatorClientConfig.TRANSPORTS_ENABLED.get()) {
                // Skips palette, group headers and every transport event without parsing item stacks.
                buf.readerIndex(bodyEnd);
                return empty(time);
            }
            int paletteCount = ExcavatorVisualPacketCodecs.readBoundedCount(buf, "transport palette", MAX_EVENTS);
            ItemStack[] palette = new ItemStack[paletteCount];
            for (int i = 0; i < paletteCount; i++) palette[i] = ItemStack.STREAM_CODEC.decode(buf);

            int groupCount = ExcavatorVisualPacketCodecs.readBoundedCount(buf, "transport groups", MAX_EVENTS);
            BlockPos[] positions = new BlockPos[groupCount];
            int[] starts = new int[groupCount];
            int[] counts = new int[groupCount];
            int total = 0;
            for (int i = 0; i < groupCount; i++) {
                positions[i] = BlockPos.STREAM_CODEC.decode(buf).immutable();
                int count = ExcavatorVisualPacketCodecs.readBoundedCount(buf, "transport events", MAX_EVENTS - total);
                starts[i] = total;
                counts[i] = count;
                total += count;
            }

            int[] dx = new int[total], dy = new int[total], dz = new int[total];
            int[] durations = new int[total], fieldYs = new int[total], ages = new int[total];
            ItemStack[] stacks = new ItemStack[total];
            for (int i = 0; i < total; i++) {
                dx[i] = ExcavatorVisualPacketCodecs.readSignedVarInt(buf);
                dy[i] = ExcavatorVisualPacketCodecs.readSignedVarInt(buf);
                dz[i] = ExcavatorVisualPacketCodecs.readSignedVarInt(buf);
                int paletteIndex = ExcavatorVisualPacketCodecs.readBoundedCount(buf, "transport palette index", paletteCount);
                if (paletteIndex >= paletteCount) throw new IllegalArgumentException("Invalid transport palette index " + paletteIndex);
                stacks[i] = palette[paletteIndex];
                durations[i] = ExcavatorVisualPacketCodecs.readPositiveVarInt(buf, "transport duration");
                fieldYs[i] = ExcavatorVisualPacketCodecs.readSignedVarInt(buf);
                ages[i] = ExcavatorVisualPacketCodecs.readNonNegativeVarInt(buf, "transport age");
            }
            ExcavatorVisualPacketCodecs.requireSectionEnd(buf, bodyEnd, "transport batch");
            return new ExcavatorTransportBatchPayload(time, positions, starts, counts, dx, dy, dz,
                    stacks, durations, fieldYs, ages);
        }

        @Override
        public void encode(RegistryFriendlyByteBuf buf, ExcavatorTransportBatchPayload payload) {
            buf.writeVarLong(payload.serverGameTime);
            int bodyLengthPos = buf.writerIndex();
            buf.writeInt(0);

            int[] paletteIndices = new int[payload.eventCount];
            List<ItemStack> palette = buildStackPalette(payload.stacks, paletteIndices);
            buf.writeVarInt(palette.size());
            for (ItemStack stack : palette) ItemStack.STREAM_CODEC.encode(buf, stack);

            buf.writeVarInt(payload.groupCount());
            for (int i = 0; i < payload.groupCount(); i++) {
                BlockPos.STREAM_CODEC.encode(buf, payload.positions[i]);
                buf.writeVarInt(payload.counts[i]);
            }
            for (int i = 0; i < payload.eventCount; i++) {
                ExcavatorVisualPacketCodecs.writeSignedVarInt(buf, payload.deltaX[i]);
                ExcavatorVisualPacketCodecs.writeSignedVarInt(buf, payload.deltaY[i]);
                ExcavatorVisualPacketCodecs.writeSignedVarInt(buf, payload.deltaZ[i]);
                buf.writeVarInt(paletteIndices[i]);
                buf.writeVarInt(Math.max(1, payload.durationTicks[i]));
                ExcavatorVisualPacketCodecs.writeSignedVarInt(buf, payload.forceFieldYOffset[i]);
                buf.writeVarInt(Math.max(0, payload.ages[i]));
            }
            buf.setInt(bodyLengthPos, buf.writerIndex() - bodyLengthPos - Integer.BYTES);
        }
    };

    public ExcavatorTransportBatchPayload(long time, BlockPos[] positions, int[] starts, int[] counts,
                                          int[] dx, int[] dy, int[] dz, ItemStack[] stacks,
                                          int[] durations, int[] fieldYs, int[] ages) {
        this.serverGameTime = time;
        this.positions = positions;
        this.starts = starts;
        this.counts = counts;
        this.deltaX = dx;
        this.deltaY = dy;
        this.deltaZ = dz;
        this.stacks = stacks;
        this.durationTicks = durations;
        this.forceFieldYOffset = fieldYs;
        this.ages = ages;
        int groups = positions.length;
        ExcavatorVisualPacketCodecs.requireLength("transport starts", starts.length, groups);
        ExcavatorVisualPacketCodecs.requireLength("transport counts", counts.length, groups);
        int total = dx.length;
        ExcavatorVisualPacketCodecs.requireLength("transport deltaY", dy.length, total);
        ExcavatorVisualPacketCodecs.requireLength("transport deltaZ", dz.length, total);
        ExcavatorVisualPacketCodecs.requireLength("transport stacks", stacks.length, total);
        ExcavatorVisualPacketCodecs.requireLength("transport duration", durations.length, total);
        ExcavatorVisualPacketCodecs.requireLength("transport fieldY", fieldYs.length, total);
        ExcavatorVisualPacketCodecs.requireLength("transport ages", ages.length, total);
        if (groups > MAX_EVENTS || total > MAX_EVENTS) throw new IllegalArgumentException("Transport batch too large");
        int next = 0;
        for (int i = 0; i < groups; i++) {
            if (starts[i] != next || counts[i] < 0 || counts[i] > total - next)
                throw new IllegalArgumentException("Invalid transport group slice " + i);
            next += counts[i];
        }
        if (next != total) throw new IllegalArgumentException("Transport group slices do not cover events");
        this.eventCount = total;
    }

    private static ExcavatorTransportBatchPayload empty(long time) {
        return new ExcavatorTransportBatchPayload(time, new BlockPos[0], new int[0], new int[0],
                new int[0], new int[0], new int[0], new ItemStack[0], new int[0], new int[0], new int[0]);
    }

    private static List<ItemStack> buildStackPalette(ItemStack[] stacks, int[] indices) {
        if (stacks.length == 0) return List.of();
        Object2IntOpenCustomHashMap<ItemStack> paletteIndices = new Object2IntOpenCustomHashMap<>(STACK_STRATEGY);
        paletteIndices.defaultReturnValue(-1);
        List<ItemStack> palette = new ArrayList<>();
        for (int i = 0; i < stacks.length; i++) {
            ItemStack stack = stacks[i];
            int index = paletteIndices.getInt(stack);
            if (index < 0) {
                if (palette.size() >= MAX_EVENTS) throw new IllegalArgumentException("Too many unique visual stacks");
                index = palette.size();
                palette.add(stack);
                paletteIndices.put(stack, index);
            }
            indices[i] = index;
        }
        return palette;
    }

    public long serverGameTime() { return serverGameTime; }
    public int groupCount() { return positions.length; }
    public int eventCount() { return eventCount; }
    public BlockPos excavatorPos(int index) { return positions[index]; }
    public int groupTransportStart(int index) { return starts[index]; }
    public int groupTransportCount(int index) { return counts[index]; }
    public int transportDeltaX(int index) { return deltaX[index]; }
    public int transportDeltaY(int index) { return deltaY[index]; }
    public int transportDeltaZ(int index) { return deltaZ[index]; }
    public ItemStack transportStack(int index) { return stacks[index]; }
    public int transportDurationTicks(int index) { return durationTicks[index]; }
    public int transportForceFieldYOffset(int index) { return forceFieldYOffset[index]; }
    public int transportAgeTicks(int index) { return ages[index]; }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
