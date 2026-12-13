package de.balto.laserexcavator.dev.stress.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;

/** Deterministic, count-exact 3-D placement. No chunks are loaded during planning. */
final class StressGridLayout {
    static final int MAX_MACHINES = 5_000;
    static final int MAX_FOOTPRINT = 4_096;

    record Settings(int count, int columns, int layers, int gapX, int gapZ, int gapY,
                    int width, int height, int length, boolean ae2, boolean ores,
                    boolean natural, boolean layerByLayer, int upgradeTier) {}

    record Machine(BlockPos pos, Direction facing, int width, int height, int length) {}

    record Row(int layer, int row, List<Machine> machines) {}

    final Settings settings;
    final int columns;
    final int rows;
    final int layers;
    final int pitchX;
    final int pitchZ;
    final int pitchY;
    final int footprintX;
    final int footprintZ;
    final List<Row> machineRows;
    final List<Machine> machines;

    private StressGridLayout(Settings settings, int columns, int rows, int pitchX, int pitchZ,
                             List<Row> machineRows, List<Machine> machines) {
        this.settings = settings;
        this.columns = columns;
        this.rows = rows;
        this.layers = settings.layers();
        this.pitchX = pitchX;
        this.pitchZ = pitchZ;
        this.pitchY = 1 + settings.gapY();
        this.footprintX = (columns - 1) * pitchX + settings.width();
        this.footprintZ = (rows - 1) * pitchZ + settings.length() + 1;
        this.machineRows = List.copyOf(machineRows);
        this.machines = List.copyOf(machines);
    }

    static StressGridLayout plan(Settings settings, BlockPos center, int baseY, int minY, int maxY) {
        if (settings.count() < 1 || settings.count() > MAX_MACHINES) {
            throw new IllegalArgumentException("Count must be between 1 and " + MAX_MACHINES);
        }
        if (settings.layers() < 1 || settings.layers() > settings.count() || settings.gapY() < 0) {
            throw new IllegalArgumentException("Invalid layers/gapY (layers must be 1..count, gapY >= 0)");
        }
        if (settings.width() < 1 || settings.length() < 1 || settings.height() < 1) {
            throw new IllegalArgumentException("Area dimensions must be positive");
        }
        if (settings.natural() && (settings.ae2() || settings.layers() != 1)) {
            throw new IllegalArgumentException("Natural terrain currently supports standalone single-layer grids only");
        }
        long pitchX = (long) settings.width() + settings.gapX();
        long pitchZ = (long) settings.length() + settings.gapZ();
        if (pitchX < 1 || pitchZ < 1 || pitchX > Integer.MAX_VALUE || pitchZ > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Machine pitch must be positive (gap can be negative for overlap)");
        }
        int stacks = (settings.count() + settings.layers() - 1) / settings.layers();
        int columns = settings.columns() > 0 ? settings.columns() : (int) Math.ceil(Math.sqrt(stacks));
        if (columns < 1 || columns > stacks) {
            throw new IllegalArgumentException("Columns must be between 1 and " + stacks);
        }
        int rows = (stacks + columns - 1) / columns;
        long footprintX = (long) (columns - 1) * pitchX + settings.width();
        long footprintZ = (long) (rows - 1) * pitchZ + settings.length() + 1;
        if (footprintX > MAX_FOOTPRINT || footprintZ > MAX_FOOTPRINT) {
            throw new IllegalArgumentException("Footprint " + footprintX + "x" + footprintZ
                    + " exceeds " + MAX_FOOTPRINT + "; use more layers, fewer columns or smaller spacing");
        }
        if (settings.gapY() > 384) {
            throw new IllegalArgumentException("gapY must be between 0 and 384 blocks");
        }
        if (!settings.natural() && (long) baseY + (long) (settings.layers() - 1)
                * (settings.gapY() + 1L) + (settings.ae2() ? 1L : 0L) >= maxY) {
            throw new IllegalArgumentException("Not enough world height for this stack");
        }
        if (!settings.natural() && baseY <= minY) {
            throw new IllegalArgumentException("Foundation would be below the world's minimum Y");
        }
        int startX = center.getX() - (int) footprintX / 2 + settings.width() / 2;
        int startZ = center.getZ() - (int) footprintZ / 2
                + (settings.natural() ? -1 : settings.length());
        ArrayList<Row> machineRows = new ArrayList<>();
        ArrayList<Machine> machines = new ArrayList<>(settings.count());
        for (int layer = 0; layer < settings.layers(); layer++) {
            for (int row = 0; row < rows; row++) {
                ArrayList<Machine> rowMachines = new ArrayList<>();
                for (int column = 0; column < columns; column++) {
                    // Fill complete stacks first, including a partially filled last stack.
                    int index = (row * columns + column) * settings.layers() + layer;
                    if (index >= settings.count()) continue;
                    int x = startX + column * (int) pitchX;
                    int z = startZ + row * (int) pitchZ;
                    int y = settings.natural() ? 0 : baseY + layer * (1 + settings.gapY());
                    Machine machine = new Machine(new BlockPos(x, y, z),
                            settings.natural() ? Direction.SOUTH : Direction.NORTH,
                            settings.width(), settings.height(), settings.length());
                    rowMachines.add(machine);
                    machines.add(machine);
                }
                if (!rowMachines.isEmpty()) machineRows.add(new Row(layer, row, List.copyOf(rowMachines)));
            }
        }
        if (machines.size() != settings.count()) throw new IllegalStateException("Grid count mismatch");
        return new StressGridLayout(settings, columns, rows, (int) pitchX, (int) pitchZ, machineRows, machines);
    }

    String dimensions() {
        return columns + "x" + rows + (layers == 1 ? "" : "x" + layers);
    }
}
