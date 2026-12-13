package de.balto.laserexcavator.network.excavator;

import de.balto.laserexcavator.config.LaserExcavatorClientConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import static de.balto.laserexcavator.LaserExcavator.MODID;

/** Independent laser visual packet. No item stacks or transport data are decoded here. */
public final class ExcavatorLaserBatchPayload implements CustomPacketPayload {
    public static final int MAX_EVENTS = 4096;
    public static final Type<ExcavatorLaserBatchPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "excavator_laser_batch"));

    private final long serverGameTime;
    private final BlockPos[] positions;
    private final int[] starts, counts, deltaX, deltaY, deltaZ, ages;
    private final int eventCount;

    public static final StreamCodec<RegistryFriendlyByteBuf, ExcavatorLaserBatchPayload> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ExcavatorLaserBatchPayload decode(RegistryFriendlyByteBuf buf) {
            long time = buf.readVarLong();
            int bodyEnd = ExcavatorVisualPacketCodecs.readSectionEnd(buf, "laser batch");
            // Only this packet type is skipped; transport packets remain independent.
            if (!LaserExcavatorClientConfig.LASERS_ENABLED.get()) {
                buf.readerIndex(bodyEnd);
                return empty(time);
            }
            int groupCount = ExcavatorVisualPacketCodecs.readBoundedCount(buf, "laser groups", MAX_EVENTS);
            BlockPos[] positions = new BlockPos[groupCount];
            int[] starts = new int[groupCount];
            int[] counts = new int[groupCount];
            int total = 0;
            for (int i = 0; i < groupCount; i++) {
                positions[i] = BlockPos.STREAM_CODEC.decode(buf).immutable();
                int count = ExcavatorVisualPacketCodecs.readBoundedCount(buf, "laser events", MAX_EVENTS - total);
                starts[i] = total;
                counts[i] = count;
                total += count;
            }
            int[] dx = new int[total], dy = new int[total], dz = new int[total], age = new int[total];
            for (int i = 0; i < total; i++) {
                dx[i] = ExcavatorVisualPacketCodecs.readSignedVarInt(buf);
                dy[i] = ExcavatorVisualPacketCodecs.readSignedVarInt(buf);
                dz[i] = ExcavatorVisualPacketCodecs.readSignedVarInt(buf);
                age[i] = ExcavatorVisualPacketCodecs.readNonNegativeVarInt(buf, "laser age");
            }
            ExcavatorVisualPacketCodecs.requireSectionEnd(buf, bodyEnd, "laser batch");
            return new ExcavatorLaserBatchPayload(time, positions, starts, counts, dx, dy, dz, age);
        }

        @Override
        public void encode(RegistryFriendlyByteBuf buf, ExcavatorLaserBatchPayload payload) {
            buf.writeVarLong(payload.serverGameTime);
            int bodyLengthPos = buf.writerIndex();
            buf.writeInt(0);
            buf.writeVarInt(payload.groupCount());
            for (int i = 0; i < payload.groupCount(); i++) {
                BlockPos.STREAM_CODEC.encode(buf, payload.positions[i]);
                buf.writeVarInt(payload.counts[i]);
            }
            for (int i = 0; i < payload.eventCount; i++) {
                ExcavatorVisualPacketCodecs.writeSignedVarInt(buf, payload.deltaX[i]);
                ExcavatorVisualPacketCodecs.writeSignedVarInt(buf, payload.deltaY[i]);
                ExcavatorVisualPacketCodecs.writeSignedVarInt(buf, payload.deltaZ[i]);
                buf.writeVarInt(payload.ages[i]);
            }
            buf.setInt(bodyLengthPos, buf.writerIndex() - bodyLengthPos - Integer.BYTES);
        }
    };

    public ExcavatorLaserBatchPayload(long serverGameTime, BlockPos[] positions, int[] starts, int[] counts,
                                      int[] deltaX, int[] deltaY, int[] deltaZ, int[] ages) {
        this.serverGameTime = serverGameTime;
        this.positions = positions;
        this.starts = starts;
        this.counts = counts;
        this.deltaX = deltaX;
        this.deltaY = deltaY;
        this.deltaZ = deltaZ;
        this.ages = ages;
        int groups = positions.length;
        ExcavatorVisualPacketCodecs.requireLength("laser starts", starts.length, groups);
        ExcavatorVisualPacketCodecs.requireLength("laser counts", counts.length, groups);
        int total = deltaX.length;
        ExcavatorVisualPacketCodecs.requireLength("laser deltaY", deltaY.length, total);
        ExcavatorVisualPacketCodecs.requireLength("laser deltaZ", deltaZ.length, total);
        ExcavatorVisualPacketCodecs.requireLength("laser age", ages.length, total);
        if (groups > MAX_EVENTS || total > MAX_EVENTS) throw new IllegalArgumentException("Laser batch too large");
        int next = 0;
        for (int i = 0; i < groups; i++) {
            if (starts[i] != next || counts[i] < 0 || counts[i] > total - next)
                throw new IllegalArgumentException("Invalid laser group slice " + i);
            next += counts[i];
        }
        if (next != total) throw new IllegalArgumentException("Laser group slices do not cover events");
        this.eventCount = total;
    }

    private static ExcavatorLaserBatchPayload empty(long time) {
        return new ExcavatorLaserBatchPayload(time, new BlockPos[0], new int[0], new int[0],
                new int[0], new int[0], new int[0], new int[0]);
    }

    public long serverGameTime() { return serverGameTime; }
    public int groupCount() { return positions.length; }
    public int eventCount() { return eventCount; }
    public BlockPos excavatorPos(int index) { return positions[index]; }
    public int groupLaserStart(int index) { return starts[index]; }
    public int groupLaserCount(int index) { return counts[index]; }
    public int laserDeltaX(int index) { return deltaX[index]; }
    public int laserDeltaY(int index) { return deltaY[index]; }
    public int laserDeltaZ(int index) { return deltaZ[index]; }
    public int laserAgeTicks(int index) { return ages[index]; }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
