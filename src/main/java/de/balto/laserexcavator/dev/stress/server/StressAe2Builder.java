package de.balto.laserexcavator.dev.stress.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

final class StressAe2Builder {
    private static final String CABLE_BUS = "ae2:cable_bus";
    private static final String IMPORT_BUS = "ae2:import_bus";
    private static final String SPEED_CARD = "ae2:speed_card";
    private static final String CELL = "ae2:item_storage_cell_256k";
    private static final String CONTROLLER = "ae2:controller";
    private static final String DRIVE = "ae2:drive";
    private static final String ENERGY = "ae2:creative_energy_cell";
    private static final int IMPORTERS_PER_BRANCH = 32;
    private static final int MAX_PLACEMENTS = 300_000;
    private static final String[] COLORS = {
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
    };

    enum Kind { BLOCK, CABLE, IMPORT, DRIVE }
    record Placement(BlockPos pos, Kind kind, String id, Direction side, int cellCount) {}
    record Plan(List<Placement> placements, int networks, int importers, int cells) {
        static Plan empty() { return new Plan(List.of(), 0, 0, 0); }
    }
    private record Branch(List<StressGridLayout.Row> pieces, int index) {}
    private record Port(BlockPos pos, Direction towardController) {}
    private record Node(BlockPos pos, int score) {}

    private static final Map<String, Block> BLOCKS = new HashMap<>();
    private static final Map<String, Item> ITEMS = new HashMap<>();
    private record MethodKey(Class<?> type, String name, int parameterCount) {}
    private static final Map<MethodKey, Method> METHODS = new HashMap<>();

    private StressAe2Builder() {}

    static List<String> missingContent() {
        List<String> missing = new ArrayList<>();
        for (String block : List.of(CABLE_BUS, CONTROLLER, DRIVE, ENERGY)) {
            if (findBlock(block) == null) missing.add(block);
        }
        for (String item : List.of(IMPORT_BUS, SPEED_CARD, CELL,
                "ae2:white_smart_cable", "ae2:white_smart_dense_cable")) {
            if (findItem(item) == null) missing.add(item);
        }
        return missing;
    }

    static Plan plan(StressGridLayout grid, int minY, int maxY) {
        if (!grid.settings.ae2()) return Plan.empty();
        if (grid.pitchZ < 8) {
            throw new IllegalArgumentException("AE2 needs Z spacing of at least 8 blocks for isolated row wiring");
        }
        // Combine complete short rows across stack layers to reduce feeds (10x10x10: 40 instead of 100); never
        // combine segmented wide rows.
        List<Branch> branches = new ArrayList<>();
        Map<Integer, List<StressGridLayout.Row>> byRow = new java.util.TreeMap<>();
        for (StressGridLayout.Row row : grid.machineRows) {
            byRow.computeIfAbsent(row.row(), k -> new ArrayList<>()).add(row);
        }
        for (List<StressGridLayout.Row> rowLayers : byRow.values()) {
            List<StressGridLayout.Row> grouping = new ArrayList<>();
            int groupCount = 0;
            for (StressGridLayout.Row rowLayer : rowLayers) {
                if (rowLayer.machines().size() > IMPORTERS_PER_BRANCH) {
                    if (!grouping.isEmpty()) {
                        branches.add(new Branch(List.copyOf(grouping), branches.size()));
                        grouping.clear();
                        groupCount = 0;
                    }
                    for (int start = 0; start < rowLayer.machines().size(); start += IMPORTERS_PER_BRANCH) {
                        var segment = new StressGridLayout.Row(rowLayer.layer(), rowLayer.row(),
                                rowLayer.machines().subList(start, Math.min(start + IMPORTERS_PER_BRANCH,
                                        rowLayer.machines().size())));
                        branches.add(new Branch(List.of(segment), branches.size()));
                    }
                } else {
                    if (groupCount + rowLayer.machines().size() > IMPORTERS_PER_BRANCH) {
                        branches.add(new Branch(List.copyOf(grouping), branches.size()));
                        grouping.clear();
                        groupCount = 0;
                    }
                    grouping.add(rowLayer);
                    groupCount += rowLayer.machines().size();
                }
            }
            if (!grouping.isEmpty()) branches.add(new Branch(List.copyOf(grouping), branches.size()));
        }
        // A 7x7 controller ring offers 24 top and up to 28 exterior faces; limit each branch to 32 channels.
        int machineMinZ = grid.machines.stream().mapToInt(m -> m.pos().getZ()).min().orElseThrow();
        int machineMinX = grid.machines.stream().mapToInt(m -> m.pos().getX()).min().orElseThrow();
        int machineMaxX = grid.machines.stream().mapToInt(m -> m.pos().getX()).max().orElseThrow();
        int highestMachineY = grid.machines.stream().mapToInt(m -> m.pos().getY()).max().orElseThrow();
        int baseY = grid.machines.stream().mapToInt(m -> m.pos().getY()).min().orElseThrow();
        int cy = baseY + 1;
        int left = (machineMinX + machineMaxX) / 2 - 3;
        int north = machineMinZ - 48;
        int right = left + 6;
        int south = north + 6;
        if (cy - 2 <= minY) throw new IllegalArgumentException("Controller needs two blocks below its Y position");
        if ((long) highestMachineY + 8 + branches.size() >= maxY) {
            throw new IllegalArgumentException("Not enough world height to route " + branches.size()
                    + " isolated ME branches. Reduce rows/layers or move the grid down");
        }
        Planner planner = new Planner();
        Set<BlockPos> machinePositions = new HashSet<>();
        for (StressGridLayout.Machine machine : grid.machines) machinePositions.add(machine.pos());
        for (int x = left; x <= right; x++) {
            for (int z = north; z <= south; z++) {
                if (x == left || x == right || z == north || z == south) {
                    planner.add(new Placement(new BlockPos(x, cy, z), Kind.BLOCK, CONTROLLER, null, 0), -1);
                }
            }
        }
        // Put the cell under the corner, directly against a real controller face.
        BlockPos energyPos = new BlockPos(left, cy - 1, north);
        planner.add(new Placement(energyPos, Kind.BLOCK, ENERGY, null, 0), -1);

        // Storage drives share the controller. Face drives DOWN so their connectable UP side touches it.
        int cells = (grid.settings.count() + 7) / 8;
        int drives = (cells + 9) / 10;
        List<BlockPos> controllerCells = new ArrayList<>();
        for (int x = left; x <= right; x++) {
            for (int z = north; z <= south; z++) {
                if (x == left || x == right || z == north || z == south) {
                    BlockPos p = new BlockPos(x, cy - 1, z);
                    if (!p.equals(energyPos)) controllerCells.add(p);
                }
            }
        }
        if (drives > controllerCells.size()) {
            throw new IllegalArgumentException("One ME system supports at most "
                    + (controllerCells.size() * 10 * 8)
                    + " excavators with the current storage rack; reduce AE2 count");
        }
        for (int i = 0; i < drives; i++) {
            planner.add(new Placement(controllerCells.get(i), Kind.DRIVE, DRIVE,
                    Direction.DOWN, Math.min(10, cells - i * 10)), -1);
        }

        // Give every 32-channel cable a distinct controller contact; side ports sit outside and top ports above
        // the ring.
        List<Port> ports = new ArrayList<>();
        // Reserve exterior routes first; interior top-first routing can block later controller access.
        for (int x = left; x <= right; x++) {
            ports.add(new Port(new BlockPos(x, cy, north - 1), Direction.SOUTH));
            ports.add(new Port(new BlockPos(x, cy, south + 1), Direction.NORTH));
        }
        for (int z = north; z <= south; z++) {
            ports.add(new Port(new BlockPos(left - 1, cy, z), Direction.EAST));
            ports.add(new Port(new BlockPos(right + 1, cy, z), Direction.WEST));
        }
        for (int x = left; x <= right; x++) {
            ports.add(new Port(new BlockPos(x, cy + 1, north), Direction.DOWN));
            ports.add(new Port(new BlockPos(x, cy + 1, south), Direction.DOWN));
        }
        for (int z = north + 1; z < south; z++) {
            ports.add(new Port(new BlockPos(left, cy + 1, z), Direction.DOWN));
            ports.add(new Port(new BlockPos(right, cy + 1, z), Direction.DOWN));
        }
        if (branches.size() > ports.size()) {
            throw new IllegalArgumentException("One ME controller needs " + branches.size()
                    + " independent 32-channel feeds, but this layout supports at most "
                    + ports.size() + ". Use fewer AE2 rows/layers or wider rows");
        }

        // Reserve every row tap/riser first; later routes will avoid those shafts.
        ArrayList<BlockPos> starts = new ArrayList<>(branches.size());
        ArrayList<String> colors = new ArrayList<>(branches.size());
        ArrayList<Integer> lanes = new ArrayList<>(branches.size());
        for (Branch branch : branches) {
            String color = COLORS[branch.index() % COLORS.length];
            String dense = "ae2:" + color + "_smart_dense_cable";
            String smart = "ae2:" + color + "_smart_cable";
            var firstPiece = branch.pieces().get(0);
            int yMin = firstPiece.machines().get(0).pos().getY();
            int z = firstPiece.machines().get(0).pos().getZ();
            int x0 = firstPiece.machines().get(0).pos().getX();
            int tapX = x0 + firstPiece.layer() * 3;
            for (StressGridLayout.Row part : branch.pieces()) {
                var first = part.machines().get(0);
                var last = part.machines().get(part.machines().size() - 1);
                int y = first.pos().getY();
                for (StressGridLayout.Machine machine : part.machines()) {
                    planner.add(new Placement(machine.pos().south(), Kind.IMPORT, smart,
                            Direction.NORTH, 0), branch.index());
                }
                int fromX = first.pos().getX(), toX = last.pos().getX();
                for (int x = Math.min(fromX, tapX); x <= Math.max(toX, tapX); x++) {
                    planner.add(new Placement(new BlockPos(x, y, z + 2), Kind.CABLE, dense,
                            null, 0), branch.index());
                }
                planner.add(new Placement(new BlockPos(tapX, y, z + 3), Kind.CABLE, dense,
                        null, 0), branch.index());
            }
            int laneY = highestMachineY + 8 + branch.index();
            for (int h = yMin; h <= laneY; h++) {
                planner.add(new Placement(new BlockPos(tapX, h, z + 4), Kind.CABLE, dense,
                        null, 0), branch.index());
            }
            starts.add(new BlockPos(tapX, laneY, z + 4));
            lanes.add(laneY);
            colors.add(dense);
        }

        // Reserve every controller riser before routing horizontals to prevent branches blocking future ports.
        List<Port> assigned = new ArrayList<>(branches.size());
        Set<BlockPos> usedPorts = new HashSet<>();
        for (Branch branch : branches) {
            int i = branch.index();
            BlockPos start = starts.get(i);
            int laneY = lanes.get(i);
            String dense = colors.get(i);
            Port selected = null;
            for (Port port : ports) {
                if (usedPorts.contains(port.pos())) continue;
                BlockPos top = new BlockPos(port.pos().getX(), laneY, port.pos().getZ());
                if (planner.canLineY(port.pos(), top, dense, i, machinePositions)) {
                    selected = port;
                    break;
                }
            }
            if (selected == null) {
                throw new IllegalArgumentException("Cannot reserve an independent controller port for ME branch "
                        + (i + 1) + "/" + branches.size());
            }
            for (int h = selected.pos().getY(); h <= laneY; h++) {
                planner.add(new Placement(new BlockPos(selected.pos().getX(), h,
                        selected.pos().getZ()), Kind.CABLE, dense, null, 0), i);
            }
            usedPorts.add(selected.pos());
            assigned.add(selected);
        }
        // Use separate Y lanes so 32-channel branch feeds never merge; A* routes around shafts.
        for (Branch branch : branches) {
            int i = branch.index();
            BlockPos portPos = assigned.get(i).pos();
            BlockPos end = new BlockPos(portPos.getX(), lanes.get(i), portPos.getZ());
            List<BlockPos> route = findRoute(planner, starts.get(i), end, colors.get(i),
                    i, machinePositions);
            if (route == null) {
                throw new IllegalArgumentException("Cannot route ME branch " + (i + 1) + "/"
                        + branches.size() + " to its reserved controller face");
            }
            for (BlockPos pos : route) {
                planner.add(new Placement(pos, Kind.CABLE, colors.get(i), null, 0), i);
            }
        }
        for (BlockPos pos : planner.positions.keySet()) {
            if (machinePositions.contains(pos)) {
                throw new IllegalArgumentException("AE2 wiring overlaps an excavator at " + pos);
            }
        }
        if (planner.positions.size() > MAX_PLACEMENTS) {
            throw new IllegalArgumentException("AE2 requires " + planner.positions.size()
                    + " block placements, limit " + MAX_PLACEMENTS);
        }
        return new Plan(List.copyOf(planner.positions.values()), 1, grid.settings.count(), cells);
    }

    private static List<BlockPos> findRoute(Planner planner, BlockPos from, BlockPos to,
                                            String cable, int owner, Set<BlockPos> machines) {
        if (from.equals(to)) return List.of(from);
        // Try straight cable paths before bounded A*.
        for (boolean xFirst : new boolean[] { true, false }) {
            ArrayList<BlockPos> route = new ArrayList<>();
            int x = from.getX(), y = from.getY(), z = from.getZ();
            route.add(from);
            while (x != to.getX() || z != to.getZ()) {
                if (xFirst && x != to.getX() || !xFirst && z == to.getZ() && x != to.getX()) {
                    x += Integer.compare(to.getX(), x);
                } else {
                    z += Integer.compare(to.getZ(), z);
                }
                route.add(new BlockPos(x, y, z));
            }
            if (route.stream().allMatch(p -> planner.canCable(p, cable, owner, machines))) return route;
        }
        // Bound A* to one Y plane and at most 52 controller faces.
        int minX = Math.min(from.getX(), to.getX()) - 16;
        int maxX = Math.max(from.getX(), to.getX()) + 16;
        int minZ = Math.min(from.getZ(), to.getZ()) - 16;
        int maxZ = Math.max(from.getZ(), to.getZ()) + 16;
        PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparingInt(Node::score));
        Map<BlockPos, Integer> distance = new HashMap<>();
        Map<BlockPos, BlockPos> previous = new HashMap<>();
        queue.add(new Node(from, manhattan(from, to)));
        distance.put(from, 0);
        int expanded = 0;
        while (!queue.isEmpty() && expanded++ < 150_000) {
            BlockPos p = queue.remove().pos();
            if (p.equals(to)) {
                ArrayList<BlockPos> path = new ArrayList<>();
                for (BlockPos q = p; q != null; q = previous.get(q)) path.add(q);
                java.util.Collections.reverse(path);
                return path;
            }
            int current = distance.get(p);
            for (Direction d : new Direction[] { Direction.NORTH, Direction.SOUTH,
                    Direction.EAST, Direction.WEST }) {
                BlockPos next = p.relative(d);
                if (next.getX() < minX || next.getX() > maxX || next.getZ() < minZ
                        || next.getZ() > maxZ || !planner.canCable(next, cable, owner, machines)) continue;
                int cost = current + 1;
                if (cost >= distance.getOrDefault(next, Integer.MAX_VALUE)) continue;
                distance.put(next, cost);
                previous.put(next, p);
                queue.add(new Node(next, cost + manhattan(next, to)));
            }
        }
        return null;
    }

    private static int manhattan(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ());
    }

    private static final class Planner {
        private final LinkedHashMap<BlockPos, Placement> positions = new LinkedHashMap<>();
        private final Map<BlockPos, Integer> owners = new HashMap<>();
        void add(Placement placement, int owner) {
            Placement old = positions.putIfAbsent(placement.pos(), placement);
            if (old != null) {
                if (!old.equals(placement) || owners.get(placement.pos()) != owner) {
                    throw new IllegalArgumentException("AE2 placement collision at " + placement.pos()
                            + " (" + old.id() + " vs " + placement.id() + ")");
                }
                return;
            }
            owners.put(placement.pos(), owner);
        }
        boolean canCable(BlockPos pos, String cable, int owner, Set<BlockPos> machines) {
            if (machines.contains(pos)) return false;
            Placement current = positions.get(pos);
            if (current != null) {
                return owners.get(pos) == owner && current.kind() == Kind.CABLE
                        && current.id().equals(cable);
            }
            // Different cable colors may touch; same-color branches must not merge and exceed channel limits.
            String color = cable.substring(4, cable.indexOf("_smart_dense_cable"));
            for (Direction dir : Direction.values()) {
                BlockPos adjacent = pos.relative(dir);
                Placement other = positions.get(adjacent);
                if (other == null || owners.get(adjacent) == owner) continue;
                if ((other.kind() == Kind.CABLE || other.kind() == Kind.IMPORT)
                        && other.id().startsWith("ae2:" + color + "_")) return false;
            }
            return true;
        }
        boolean canLineY(BlockPos start, BlockPos end, String cable, int owner, Set<BlockPos> machines) {
            for (int y = start.getY(); y <= end.getY(); y++) {
                if (!canCable(new BlockPos(start.getX(), y, start.getZ()), cable, owner, machines)) return false;
            }
            return true;
        }
    }
    static boolean place(ServerLevel level, Placement placement) throws ReflectiveOperationException {
        return switch (placement.kind()) {
            case BLOCK -> placeBlock(level, placement.pos(), placement.id());
            case CABLE -> ensurePart(level, placement.pos(), placement.id(), null) != null;
            case IMPORT -> {
                if (ensurePart(level, placement.pos(), placement.id(), null) == null) yield false;
                Object importer = ensurePart(level, placement.pos(), IMPORT_BUS, placement.side());
                yield importer != null && maxSpeedCards(importer);
            }
            case DRIVE -> placeDrive(level, placement.pos(), placement.side(), placement.cellCount());
        };
    }

    private static boolean placeBlock(ServerLevel level, BlockPos pos, String id) {
        Block block = findBlock(id);
        return block != null && (level.getBlockState(pos).is(block)
                || level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_ALL));
    }

    private static Object ensurePart(ServerLevel level, BlockPos pos, String partId, Direction side)
            throws ReflectiveOperationException {
        Block cableBus = findBlock(CABLE_BUS);
        Item item = findItem(partId);
        if (cableBus == null || item == null || !placeBlock(level, pos, CABLE_BUS)) return null;
        BlockEntity host = level.getBlockEntity(pos);
        if (host == null) return null;
        Object existing = method(host.getClass(), "getPart", 1).invoke(host, side);
        if (existing != null) return existing;
        return method(host.getClass(), "addPart", 3).invoke(host, item, side, null);
    }

    private static boolean maxSpeedCards(Object importer) throws ReflectiveOperationException {
        Item speed = findItem(SPEED_CARD);
        Class<?> type = Class.forName("appeng.api.upgrades.IUpgradeableObject");
        if (speed == null || !type.isInstance(importer)) return false;
        Object upgrades = method(type, "getUpgrades", 0).invoke(importer);
        Class<?> inventoryType = Class.forName("appeng.api.upgrades.IUpgradeInventory");
        if (upgrades == null || !inventoryType.isInstance(upgrades)) return false;
        int max = ((Number) method(inventoryType, "getMaxInstalled", 1).invoke(upgrades, speed)).intValue();
        int installed = ((Number) method(inventoryType, "getInstalledUpgrades", 1).invoke(upgrades, speed)).intValue();
        if (installed >= max) return true;
        Object excess = method(inventoryType, "addItems", 1).invoke(upgrades, new ItemStack(speed, max - installed));
        return !(excess instanceof ItemStack stack) || stack.isEmpty();
    }

    /** ME Drive front cannot connect; orient DOWN for UP-side controller contact. */
    private static boolean placeDrive(ServerLevel level, BlockPos pos, Direction front,
                                      int cells) throws ReflectiveOperationException {
        Block drive = findBlock(DRIVE);
        if (drive == null) return false;
        BlockState desired = drive.defaultBlockState();
        if (!desired.hasProperty(BlockStateProperties.FACING)) return false;
        desired = desired.setValue(BlockStateProperties.FACING, front);
        if (!level.getBlockState(pos).equals(desired)
                && !level.setBlock(pos, desired, Block.UPDATE_ALL)) return false;
        // A real controller block must be adjacent to the connectable BACK.
        if (!level.getBlockState(pos.relative(front.getOpposite())).is(findBlock(CONTROLLER))) return false;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return false;
        Object inventory = method(be.getClass(), "getInternalInventory", 0).invoke(be);
        Class<?> type = Class.forName("appeng.api.inventories.InternalInventory");
        if (inventory == null || !type.isInstance(inventory)) return false;
        int slots = ((Number) method(type, "size", 0).invoke(inventory)).intValue();
        if (slots < cells) return false;
        Method get = method(type, "getStackInSlot", 1);
        Method add = method(type, "addItems", 1);
        Item cell = findItem(CELL);
        if (cell == null) return false;
        for (int slot = 0; slot < cells; slot++) {
            if (get.invoke(inventory, slot) instanceof ItemStack stack && !stack.isEmpty()) continue;
            Object excess = add.invoke(inventory, new ItemStack(cell));
            if (excess instanceof ItemStack stack && !stack.isEmpty()) return false;
        }
        return true;
    }

    private static Method method(Class<?> type, String name, int argumentCount) throws NoSuchMethodException {
        MethodKey key = new MethodKey(type, name, argumentCount);
        Method cached = METHODS.get(key);
        if (cached != null) return cached;
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == argumentCount) {
                METHODS.put(key, method);
                return method;
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name + "/" + argumentCount);
    }

    private static Block findBlock(String text) {
        return BLOCKS.computeIfAbsent(text, key -> {
            ResourceLocation id = ResourceLocation.tryParse(key);
            Block block = id == null ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
            return block == Blocks.AIR ? null : block;
        });
    }

    private static Item findItem(String text) {
        return ITEMS.computeIfAbsent(text, key -> {
            ResourceLocation id = ResourceLocation.tryParse(key);
            return id == null ? null : BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        });
    }
}
