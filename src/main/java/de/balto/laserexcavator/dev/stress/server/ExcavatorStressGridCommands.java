package de.balto.laserexcavator.dev.stress.server;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import de.balto.laserexcavator.LaserExcavator;
import de.balto.laserexcavator.block.ModBlocks;
import de.balto.laserexcavator.block.blockentities.ExcavatorBlockEntity;
import de.balto.laserexcavator.block.excavator.ExcavatorBlock;
import de.balto.laserexcavator.block.excavator.ExcavatorExcavationPattern;
import de.balto.laserexcavator.block.excavator.ExcavatorScanState;
import de.balto.laserexcavator.config.LaserExcavatorConfig;
import de.balto.laserexcavator.debug.ExcavatorProfiler;
import de.balto.laserexcavator.item.ModItems;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.items.ItemStackHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Self-powered, data-driven stress grid; optional AE2 is resolved at runtime. */
@Mod.EventBusSubscriber(modid = LaserExcavator.MODID)
public final class ExcavatorStressGridCommands {
    private static final int FOUNDATION_BLOCKS_PER_TICK = 1_024;
    private static final int MACHINES_PER_TICK = 16;
    private static final int NETWORK_BLOCKS_PER_TICK = 32;
    private static final int AE2_SETTLE_TICKS = 40;
    private static final int START_CHECKS_PER_TICK = 64;
    private static final int MAINTENANCE_PERIOD_TICKS = 20;
    private static final int FORWARD_OFFSET = 20;

    private static final List<Block> ORES = List.of(
            Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
            Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
            Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
            Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
            Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
            Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
            Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
            Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE
    );

    private static BuildTask activeBuild;
    // Retained after cancellation so generated machines can still be cleared safely.
    private static StressRun managedRun;

    private ExcavatorStressGridCommands() {}

    /** Mutable only while parsing command parameters. All plans use immutable Settings. */
    static final class Options {
        int count;
        int columns;
        int layers = 1;
        int gapX = 1;
        int gapZ = 1;
        int gapY;
        int width = 32;
        int height = 256;
        int length = 32;
        boolean ae2;
        boolean ores;
        boolean oreTest;
        boolean natural;
        boolean layerByLayer;
        int tier = 5;

        Options(int count) { this.count = count; }

        StressGridLayout.Settings freeze() {
            return new StressGridLayout.Settings(count, columns, layers, gapX, gapZ, gapY,
                    width, height, length, ae2, ores, natural, layerByLayer, tier);
        }

        static Options parse(int count, String flags) {
            Options result = new Options(count);
            String[] parts = flags.trim().split("\\s+");

            // Read oreTest first so explicit dimensions and spacing override its
            // natural-world defaults regardless of the option order.
            for (String part : parts) {
                String[] assignment = part.split("=", 2);
                String key = assignment[0].toLowerCase(Locale.ROOT);
                if (key.equals("oretest") || key.equals("oreonly")) {
                    result.oreTest = parseBoolean(assignment.length == 2 ? assignment[1] : "true");
                }
            }
            if (result.oreTest) {
                result.ores = result.natural = true;
                result.width = result.length = 16;
                result.gapX = result.gapZ = 4;
                result.tier = 0;
            }

            Integer exactSpacingX = null;
            Integer exactSpacingZ = null;
            for (String part : parts) {
                if (part.isEmpty()) continue;
                String[] assignment = part.split("=", 2);
                String key = assignment[0].toLowerCase(Locale.ROOT);
                String value = assignment.length == 2 ? assignment[1] : "true";
                switch (key) {
                    case "columns", "cols" -> result.columns = Integer.parseInt(value);
                    case "layers" -> result.layers = Integer.parseInt(value);
                    case "gap" -> result.gapX = result.gapZ = Integer.parseInt(value);
                    case "gapx" -> result.gapX = Integer.parseInt(value);
                    case "gapz" -> result.gapZ = Integer.parseInt(value);
                    case "gapy" -> result.gapY = Integer.parseInt(value);
                    case "spacingx" -> exactSpacingX = Integer.parseInt(value);
                    case "spacingz" -> exactSpacingZ = Integer.parseInt(value);
                    case "width" -> result.width = Integer.parseInt(value);
                    case "height" -> result.height = Integer.parseInt(value);
                    case "length" -> result.length = Integer.parseInt(value);
                    case "ae2" -> result.ae2 = parseBoolean(value);
                    case "ores" -> result.ores = parseBoolean(value);
                    case "oretest", "oreonly" -> {} // Already handled above.
                    case "natural" -> result.natural = parseBoolean(value);
                    case "layerbylayer", "layered" -> result.layerByLayer = parseBoolean(value);
                    case "tier" -> result.tier = Integer.parseInt(value);
                    default -> throw new IllegalArgumentException("Unknown option: " + key);
                }
            }
            if (result.oreTest && (!result.ores || !result.natural)) {
                throw new IllegalArgumentException("oreTest=true requires natural=true and ores=true");
            }
            if (exactSpacingX != null) result.gapX = exactSpacingX - result.width;
            if (exactSpacingZ != null) result.gapZ = exactSpacingZ - result.length;
            return result;
        }

        private static boolean parseBoolean(String text) {
            if ("true".equalsIgnoreCase(text)) return true;
            if ("false".equalsIgnoreCase(text)) return false;
            throw new IllegalArgumentException("Expected true/false, got " + text);
        }
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("excavatorstressgrid")
                        .requires(source -> LaserExcavatorConfig.stressTestCommandsEnabled()
                                && source.hasPermission(2))
                        .then(Commands.literal("build")
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, StressGridLayout.MAX_MACHINES))
                                        .executes(context -> start(context.getSource(),
                                                new Options(IntegerArgumentType.getInteger(context, "count")), false))
                                        .then(Commands.literal("ae2")
                                                .executes(context -> {
                                                    Options options = new Options(IntegerArgumentType.getInteger(context, "count"));
                                                    options.ae2 = true;
                                                    return start(context.getSource(), options, false);
                                                }))
                                        .then(Commands.literal("options")
                                                .then(Commands.argument("flags", StringArgumentType.greedyString())
                                                        .executes(context -> configured(context.getSource(),
                                                                IntegerArgumentType.getInteger(context, "count"),
                                                                StringArgumentType.getString(context, "flags"), false))))))
                        .then(Commands.literal("preview")
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, StressGridLayout.MAX_MACHINES))
                                        .executes(context -> start(context.getSource(),
                                                new Options(IntegerArgumentType.getInteger(context, "count")), true))
                                        .then(Commands.literal("ae2")
                                                .executes(context -> {
                                                    Options options = new Options(IntegerArgumentType.getInteger(context, "count"));
                                                    options.ae2 = true;
                                                    return start(context.getSource(), options, true);
                                                }))
                                        .then(Commands.literal("options")
                                                .then(Commands.argument("flags", StringArgumentType.greedyString())
                                                        .executes(context -> configured(context.getSource(),
                                                                IntegerArgumentType.getInteger(context, "count"),
                                                                StringArgumentType.getString(context, "flags"), true))))))
                        .then(Commands.literal("status").executes(context -> status(context.getSource())))
                        .then(Commands.literal("cancel").executes(context -> cancel(context.getSource())))
                        .then(Commands.literal("clear").executes(context -> clear(context.getSource())))
        );
    }

    private static int configured(CommandSourceStack source, int count, String flags, boolean preview)
            throws CommandSyntaxException {
        try {
            return start(source, Options.parse(count, flags), preview);
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("Invalid stress-grid options: " + e.getMessage()));
            return 0;
        }
    }

    private static int start(CommandSourceStack source, Options options, boolean preview)
            throws CommandSyntaxException {
        if (!preview && (activeBuild != null || managedRun != null)) {
            source.sendFailure(Component.literal("A stress grid is already managed. Use /excavatorstressgrid status, "
                    + "cancel, then clear before starting another."));
            return 0;
        }
        if (!LaserExcavatorConfig.fuelSlotEnabled()) {
            source.sendFailure(Component.literal("Internal fuel generator must be enabled for stress tests."));
            return 0;
        }
        if (options.tier != 0 && options.tier != 3 && options.tier != 5) {
            source.sendFailure(Component.literal("tier must be 0, 3 or 5"));
            return 0;
        }
        if (options.oreTest && options.tier != 0) {
            source.sendFailure(Component.literal("oreTest=true uses tier=0 (no speed/efficiency upgrades)."));
            return 0;
        }
        if (!options.natural && options.tier == 0) {
            source.sendFailure(Component.literal("tier=0 is reserved for natural ore tests"));
            return 0;
        }
        if (options.width > LaserExcavatorConfig.areaSize(options.natural ? 0 : 3)
                || options.length > LaserExcavatorConfig.areaSize(options.natural ? 0 : 3)
                || options.height > LaserExcavatorConfig.MAX_VERTICAL_SIZE.get()) {
            source.sendFailure(Component.literal("Requested excavation area exceeds configured machine limits."));
            return 0;
        }
        boolean overlapping = options.gapX < 0 || options.gapZ <= 0;
        boolean needsFilter = options.ores || options.ae2 || overlapping;
        int requiredSlots = (options.natural ? 0 : 3) + (needsFilter ? 1 : 0);
        if (LaserExcavatorConfig.upgradeSlotCount() < requiredSlots) {
            source.sendFailure(Component.literal("Stress test needs " + requiredSlots + " upgrade slots."));
            return 0;
        }
        int entries = options.ores ? ORES.size() : options.ae2 ? (overlapping ? 7 : 6)
                : overlapping ? 2 : 0;
        if (needsFilter && LaserExcavatorConfig.filterCapacity(5) < entries) {
            source.sendFailure(Component.literal("Tier-5 filter needs at least " + entries + " entries."));
            return 0;
        }
        if (options.ae2) {
            List<String> missing = StressAe2Builder.missingContent();
            if (!missing.isEmpty()) {
                source.sendFailure(Component.literal("AE2 is missing: " + String.join(", ", missing)));
                return 0;
            }
        }

        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = source.getLevel();
        BlockPos center = player.blockPosition().relative(player.getDirection(), FORWARD_OFFSET);
        int baseY = player.blockPosition().getY();
        try {
            StressGridLayout grid = StressGridLayout.plan(options.freeze(), center, baseY,
                    level.getMinBuildHeight(), (level.getMaxBuildHeight() - 1));
            StressAe2Builder.Plan ae2 = StressAe2Builder.plan(grid, level.getMinBuildHeight(), (level.getMaxBuildHeight() - 1));
            String summary = "Grid " + options.count + " (" + grid.dimensions() + "), footprint "
                    + grid.footprintX + "x" + grid.footprintZ + ", pitch "
                    + grid.pitchX + "/" + grid.pitchZ + "/" + grid.pitchY
                    + ", " + (options.ae2 ? "one shared ME network, "
                    + ae2.importers() + " import buses, " + ae2.cells() + " 256k cells, "
                    + ae2.placements().size() + " network blocks" : "standalone output clearing")
                    + (options.natural ? ", natural terrain" : ", internal coal power")
                    + (options.ores ? ", ore whitelist" : "") + ".";
            if (preview) {
                source.sendSuccess(() -> Component.literal("PREVIEW only: " + summary), false);
                return 1;
            }
            StressRun run = new StressRun(level, options.ae2, options.count);
            managedRun = run;
            activeBuild = new BuildTask(level, player.getUUID(), grid, ae2, run);
            source.sendSuccess(() -> Component.literal("Building: " + summary
                    + " Use /excavatorstressgrid status for progress."), true);
            return 1;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("Invalid grid: " + e.getMessage()));
            return 0;
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (activeBuild == null && managedRun == null) return;
        long profile = ExcavatorProfiler.begin(ExcavatorProfiler.Section.TEST_GRID_MAINTENANCE);
        try {
            MinecraftServer server = event.getServer();
            if (!LaserExcavatorConfig.stressTestCommandsEnabled()
                    || managedRun == null || managedRun.level.getServer() != server) {
                activeBuild = null;
                managedRun = null;
                return;
            }
            BuildTask build = activeBuild;
            if (build != null) {
                build.tick();
                if (build.finished) {
                    activeBuild = null;
                    if (build.networkFailures == 0) managedRun.activate();
                    ServerPlayer owner = server.getPlayerList().getPlayer(build.owner);
                    if (owner != null) {
                        owner.sendSystemMessage(Component.literal("Stress grid constructed: "
                                + build.placed + "/" + build.grid.settings.count() + " machines, "
                                + build.networkFailures + " AE2 placement failures. "
                                + (build.networkFailures == 0 ? "Starting excavators."
                                : "Start blocked; inspect latest.log and clear the grid.")));
                    }
                }
            }
            if (activeBuild == null) managedRun.tick();
        } finally {
            ExcavatorProfiler.end(ExcavatorProfiler.Section.TEST_GRID_MAINTENANCE, profile);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        activeBuild = null;
        managedRun = null;
    }

    static int status(CommandSourceStack source) {
        if (activeBuild != null) {
            BuildTask b = activeBuild;
            source.sendSuccess(() -> Component.literal("Build " + b.grid.dimensions()
                    + ": foundation " + b.foundationDone + "/" + b.foundationTargets
                    + ", excavators " + b.machineIndex + "/" + b.grid.machines.size()
                    + ", AE2 placements " + b.networkIndex + "/" + b.ae2.placements().size()
                    + ", failures " + b.machineFailures + "/" + b.networkFailures + "."), false);
            return 1;
        }
        if (managedRun != null) {
            StressRun run = managedRun;
            RunStats stats = run.stats();
            source.sendSuccess(() -> Component.literal("Grid " + (run.active ? "RUNNING" : "STOPPED")
                    + ": machines " + run.machines.size() + ", loaded " + stats.loaded
                    + ", scanning " + stats.scanning + ", ready " + stats.ready
                    + ", excavating " + stats.excavating + ", storage-full " + stats.full
                    + ", complete " + stats.complete + ", pending " + run.pending.size() + "."), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal("No managed stress grid."), false);
        return 1;
    }

    static int cancel(CommandSourceStack source) {
        if (activeBuild == null && (managedRun == null || !managedRun.active)) {
            source.sendSuccess(() -> Component.literal("No active stress-grid build/run."), false);
            return 1;
        }
        activeBuild = null;
        if (managedRun != null) managedRun.active = false;
        source.sendSuccess(() -> Component.literal("Stress-grid management stopped. "
                + "Existing excavators remain in the world. Use /excavatorstressgrid clear to remove them."), true);
        return 1;
    }

    static int clear(CommandSourceStack source) {
        if (managedRun == null || managedRun.level != source.getLevel()) {
            source.sendFailure(Component.literal("No managed grid in this dimension."));
            return 0;
        }
        activeBuild = null;
        managedRun.active = false;
        int removed = 0;
        ArrayList<BlockPos> stillUnloaded = new ArrayList<>();
        for (BlockPos pos : managedRun.machines) {
            if (!source.getLevel().hasChunkAt(pos)) {
                stillUnloaded.add(pos);
                continue;
            }
            if (removeMachine(source.getLevel(), pos)) removed++;
        }
        int pendingRemoval = stillUnloaded.size();
        if (pendingRemoval == 0) {
            managedRun = null;
        } else {
            managedRun.machines.clear();
            managedRun.machines.addAll(stillUnloaded);
            managedRun.pending.clear();
        }
        int count = removed;
        source.sendSuccess(() -> Component.literal("Removed " + count
                + " loaded excavators; " + pendingRemoval + " in unloaded chunks are still tracked "
                + "(rerun clear once loaded). Foundations and AE2 infrastructure remain."), true);
        return 1;
    }

    private static boolean removeMachine(ServerLevel level, BlockPos pos) {
        if (!level.getBlockState(pos).is(ModBlocks.EXCAVATOR.get())) return false;
        if (level.getBlockEntity(pos) instanceof ExcavatorBlockEntity excavator) {
            clearInventory(excavator.getOutputInventory());
            clearInventory(excavator.getUpgradeInventory());
            clearInventory(excavator.getFuelInventory());
        }
        return level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private static void clearInventory(ItemStackHandler inventory) {
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (!inventory.getStackInSlot(slot).isEmpty()) inventory.setStackInSlot(slot, ItemStack.EMPTY);
        }
    }

    private record FoundationRow(int minX, int maxX, int y, int z) {}

    private static final class BuildTask {
        final ServerLevel level;
        final UUID owner;
        final StressGridLayout grid;
        final StressAe2Builder.Plan ae2;
        final StressRun run;
        final List<FoundationRow> foundation = new ArrayList<>();
        final long foundationTargets;
        final BlockState foundationState;
        int foundationIndex;
        int foundationX;
        long foundationDone;
        int machineIndex;
        int networkIndex;
        int machineFailures;
        int networkFailures;
        int placed;
        int settle = AE2_SETTLE_TICKS;
        boolean finished;

        BuildTask(ServerLevel level, UUID owner, StressGridLayout grid,
                  StressAe2Builder.Plan ae2, StressRun run) {
            this.level = level;
            this.owner = owner;
            this.grid = grid;
            this.ae2 = ae2;
            this.run = run;
            foundationState = grid.settings.gapX() < 0 || grid.settings.gapZ() <= 0
                    ? Blocks.STONE_BRICKS.defaultBlockState() : Blocks.STONE.defaultBlockState();
            if (!grid.settings.natural()) {
                for (StressGridLayout.Row row : grid.machineRows) {
                    if (row.layer() != 0) continue;
                    List<StressGridLayout.Machine> machines = row.machines();
                    foundation.add(new FoundationRow(
                            machines.get(0).pos().getX() - grid.settings.width() / 2,
                            machines.get(machines.size() - 1).pos().getX() + (grid.settings.width() - 1) / 2,
                            machines.get(0).pos().getY() - 1,
                            machines.get(0).pos().getZ()));
                }
            }
            foundationX = foundation.isEmpty() ? 0 : foundation.get(0).minX();
            long total = 0;
            for (FoundationRow row : foundation) total += row.maxX() - row.minX() + 1L;
            foundationTargets = total;
            if (!grid.settings.ae2()) settle = 0;
        }

        void tick() {
            if (foundationIndex < foundation.size()) { buildFoundation(); return; }
            if (machineIndex < grid.machines.size()) { buildMachines(); return; }
            if (networkIndex < ae2.placements().size()) { buildNetwork(); return; }
            if (settle-- > 0) return;
            finished = true;
        }

        private void buildFoundation() {
            int budget = FOUNDATION_BLOCKS_PER_TICK;
            while (budget-- > 0 && foundationIndex < foundation.size()) {
                FoundationRow row = foundation.get(foundationIndex);
                level.setBlock(new BlockPos(foundationX, row.y(), row.z()), foundationState,
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                foundationDone++;
                if (++foundationX > row.maxX()) {
                    foundationIndex++;
                    if (foundationIndex < foundation.size()) foundationX = foundation.get(foundationIndex).minX();
                }
            }
        }

        private void buildMachines() {
            int budget = MACHINES_PER_TICK;
            while (budget-- > 0 && machineIndex < grid.machines.size()) {
                StressGridLayout.Machine machine = grid.machines.get(machineIndex++);
                if (grid.settings.natural()) machine = naturalMachine(machine);
                if (machine != null && configure(machine)) {
                    run.add(machine.pos());
                    placed++;
                } else machineFailures++;
            }
        }

        private StressGridLayout.Machine naturalMachine(StressGridLayout.Machine machine) {
            BlockPos pos = machine.pos();
            int surface = level.getMinBuildHeight() + 1;
            int minX = pos.getX() - machine.width() / 2;
            for (int x = minX; x < minX + machine.width(); x++) {
                for (int z = pos.getZ() + 1; z <= pos.getZ() + machine.length(); z++) {
                    surface = Math.max(surface, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z));
                }
            }
            surface = Math.max(surface, level.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ()));
            if (surface >= (level.getMaxBuildHeight() - 1) || surface - level.getMinBuildHeight() > LaserExcavatorConfig.MAX_VERTICAL_SIZE.get()) {
                LaserExcavator.LOGGER.warn("Natural stress machine outside valid Y range at {}", pos);
                return null;
            }
            return new StressGridLayout.Machine(new BlockPos(pos.getX(), surface, pos.getZ()),
                    machine.facing(), machine.width(), surface - level.getMinBuildHeight(), machine.length());
        }

        private boolean configure(StressGridLayout.Machine spec) {
            BlockState state = ModBlocks.EXCAVATOR.get().defaultBlockState()
                    .setValue(ExcavatorBlock.FACING, spec.facing());
            if (!level.setBlock(spec.pos(), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) return false;
            if (!(level.getBlockEntity(spec.pos()) instanceof ExcavatorBlockEntity excavator)) return false;
            ItemStackHandler upgrades = excavator.getUpgradeInventory();
            boolean natural = grid.settings.natural();
            int slot = 0;
            if (!natural) {
                upgrades.setStackInSlot(slot++, new ItemStack(grid.settings.upgradeTier() == 3
                        ? ModItems.SPEED_UPGRADE_TIER_3.get() : ModItems.SPEED_UPGRADE_TIER_5.get()));
                upgrades.setStackInSlot(slot++, new ItemStack(grid.settings.upgradeTier() == 3
                        ? ModItems.ENERGY_EFFICIENCY_UPGRADE_TIER_3.get()
                        : ModItems.ENERGY_EFFICIENCY_UPGRADE_TIER_5.get()));
                upgrades.setStackInSlot(slot++, new ItemStack(ModItems.AREA_UPGRADE_128.get()));
            }
            boolean overlap = grid.settings.gapX() < 0 || grid.settings.gapZ() < 0;
            if (grid.settings.ores() || grid.settings.ae2() || overlap) {
                upgrades.setStackInSlot(slot, new ItemStack(ModItems.FILTER_UPGRADE_TIER_5.get()));
                if (!applyFilter(excavator, grid.settings.ores(), grid.settings.ae2(), overlap)) {
                    LaserExcavator.LOGGER.warn("Stress filter failed at {}", spec.pos());
                    removeMachine(level, spec.pos());
                    return false;
                }
            }
            if (grid.settings.layerByLayer()
                    && !excavator.setExcavationPattern(ExcavatorExcavationPattern.LAYERS)) {
                removeMachine(level, spec.pos());
                return false;
            }
            excavator.setSelectionWidth(spec.width());
            excavator.setSelectionHeight(spec.height());
            excavator.setSelectionLength(spec.length());
            return true;
        }

        private boolean applyFilter(ExcavatorBlockEntity excavator, boolean ores, boolean ae2, boolean overlap) {
            if (!excavator.setFilterWhitelist(ores)) return false;
            if (ores) {
                for (int slot = 0; slot < ORES.size(); slot++) {
                    if (!excavator.setFilterBlock(slot, ORES.get(slot))) return false;
                }
                return true;
            }
            ArrayList<Block> protection = new ArrayList<>();
            protection.add(ModBlocks.EXCAVATOR.get());
            if (overlap) protection.add(Blocks.STONE_BRICKS);
            if (ae2) {
                for (String id : List.of("ae2:cable_bus", "ae2:controller", "ae2:drive",
                        "ae2:creative_energy_cell", "ae2:energy_cell")) {
                    ResourceLocation key = ResourceLocation.tryParse(id);
                    if (key == null) continue;
                    BuiltInRegistries.BLOCK.getOptional(key).ifPresent(block -> {
                        if (block != Blocks.AIR && !protection.contains(block)) protection.add(block);
                    });
                }
            }
            for (int slot = 0; slot < protection.size(); slot++) {
                if (!excavator.setFilterBlock(slot, protection.get(slot))) return false;
            }
            return true;
        }

        private void buildNetwork() {
            int budget = NETWORK_BLOCKS_PER_TICK;
            while (budget-- > 0 && networkIndex < ae2.placements().size()) {
                StressAe2Builder.Placement placement = ae2.placements().get(networkIndex++);
                try {
                    if (!StressAe2Builder.place(level, placement)) {
                        networkFailures++;
                        LaserExcavator.LOGGER.warn("Stress AE2 placement failed at {} ({})",
                                placement.pos(), placement.id());
                    }
                } catch (ReflectiveOperationException | RuntimeException e) {
                    networkFailures++;
                    LaserExcavator.LOGGER.warn("Stress AE2 placement exception at {} ({})",
                            placement.pos(), placement.id(), e);
                }
            }
        }
    }

    private record RunStats(int loaded, int scanning, int ready, int excavating, int full, int complete) {}

    private static final class StressRun {
        final ServerLevel level;
        final boolean ae2;
        final ArrayList<BlockPos> machines;
        final ArrayList<BlockPos> pending;
        int startupCursor;
        int serviceCursor;
        boolean active;

        StressRun(ServerLevel level, boolean ae2, int count) {
            this.level = level;
            this.ae2 = ae2;
            machines = new ArrayList<>(count);
            pending = new ArrayList<>(count);
        }

        void add(BlockPos pos) {
            BlockPos fixed = pos.immutable();
            machines.add(fixed);
            pending.add(fixed);
        }

        void activate() { active = true; }

        void tick() {
            if (!active) return;
            serviceSomeMachines();
            int checks = Math.min(START_CHECKS_PER_TICK, pending.size());
            while (checks-- > 0 && !pending.isEmpty()) {
                if (startupCursor >= pending.size()) startupCursor = 0;
                BlockPos pos = pending.get(startupCursor);
                if (!level.hasChunkAt(pos)) { startupCursor++; continue; }
                if (!(level.getBlockEntity(pos) instanceof ExcavatorBlockEntity excavator)) {
                    pending.remove(startupCursor);
                    continue;
                }
                service(excavator);
                ExcavatorScanState state = excavator.getScanState();
                if (state == ExcavatorScanState.IDLE) {
                    excavator.beginScan();
                    startupCursor++;
                } else if (state == ExcavatorScanState.READY) {
                    excavator.beginExcavation();
                    pending.remove(startupCursor);
                } else if (state == ExcavatorScanState.EXCAVATING
                        || state == ExcavatorScanState.STORAGE_FULL
                        || state == ExcavatorScanState.COMPLETE) {
                    pending.remove(startupCursor);
                } else startupCursor++;
            }
        }

        private void serviceSomeMachines() {
            int budget = Math.max(1, (machines.size() + MAINTENANCE_PERIOD_TICKS - 1)
                    / MAINTENANCE_PERIOD_TICKS);
            while (budget-- > 0 && !machines.isEmpty()) {
                if (serviceCursor >= machines.size()) serviceCursor = 0;
                BlockPos pos = machines.get(serviceCursor++);
                if (!level.hasChunkAt(pos)) continue;
                if (level.getBlockEntity(pos) instanceof ExcavatorBlockEntity excavator) service(excavator);
            }
        }

        private void service(ExcavatorBlockEntity excavator) {
            if (!ae2) clearInventory(excavator.getOutputInventory());
            ItemStackHandler fuel = excavator.getFuelInventory();
            if (fuel.getStackInSlot(0).isEmpty()) {
                fuel.insertItem(0, new ItemStack(Blocks.COAL_BLOCK), false);
            }
        }

        RunStats stats() {
            int loaded = 0, scanning = 0, ready = 0, excavating = 0, full = 0, complete = 0;
            for (BlockPos pos : machines) {
                if (!level.hasChunkAt(pos)) continue;
                if (!(level.getBlockEntity(pos) instanceof ExcavatorBlockEntity machine)) continue;
                loaded++;
                switch (machine.getScanState()) {
                    case SCANNING -> scanning++;
                    case READY -> ready++;
                    case EXCAVATING -> excavating++;
                    case STORAGE_FULL -> full++;
                    case COMPLETE -> complete++;
                    default -> {}
                }
            }
            return new RunStats(loaded, scanning, ready, excavating, full, complete);
        }
    }
}
