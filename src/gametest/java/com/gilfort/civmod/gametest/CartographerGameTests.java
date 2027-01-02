package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.mission.MapSearches;
import com.gilfort.civmod.mission.MapTarget;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.mission.MissionOdds;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.mission.OutcomeRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.mission.MissionOffer;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;
import com.mojang.serialization.Codec;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.MapDecorations;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Cartographer (vault {@code Jobs/Cartographer.md}): its unlock, its missions and the map search
 * behind them, with a scripted search because the GameTest world is not controlled.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CartographerGameTests {

    /** Grid cell of the vanilla village structure set, in chunks. */
    private static final int VILLAGE_SPACING = 34;

    private CartographerGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "cartographer_missions", CartographerGameTests::missions);
            TestFunctions.register(helper, "cartographer_death_only", CartographerGameTests::deathOnly);
            TestFunctions.register(helper, "cartographer_finds_map", CartographerGameTests::findsMap);
            TestFunctions.register(helper, "cartographer_finds_nothing", CartographerGameTests::findsNothing);
            TestFunctions.register(helper, "cartographer_search_survives_restart", CartographerGameTests::searchSurvivesRestart);
            TestFunctions.register(helper, "cartographer_catch_up", CartographerGameTests::catchUp);
            TestFunctions.register(helper, "cartographer_death", CartographerGameTests::death);
            TestFunctions.register(helper, "cartographer_discarded", CartographerGameTests::discarded);
            TestFunctions.register(helper, "cartographer_structure_candidates", CartographerGameTests::structureCandidates);
            TestFunctions.register(helper, "cartographer_structure_map", CartographerGameTests::structureMap);
            TestFunctions.register(helper, "cartographer_other_biome", CartographerGameTests::otherBiome);
            TestFunctions.register(helper, "cartographer_other_structure", CartographerGameTests::otherStructure);
            TestFunctions.register(helper, "cartographer_repeat_distance", CartographerGameTests::repeatDistance);
            TestFunctions.register(helper, "cartographer_nether_map", CartographerGameTests::netherMap);
            TestFunctions.register(helper, "cartographer_end_map", CartographerGameTests::endMap);
        });
    }

    /** What an Overworld mission, for a biome or a structure, is expected to be. */
    private record Target(String name, int level, int days) {
    }

    /** What a Nether or End mission is expected to be. */
    private record Far(String name, int level, ResourceKey<Level> dimension, String upgrade) {
    }

    /** Unlocked by a cartography table; the targets with the days and levels of the spec. */
    private static void missions(GameTestHelper helper) {
        helper.assertTrue(ModJobs.CARTOGRAPHER.get().parent().filter(ModJobs.ADVENTURER.get()::equals).isPresent(),
                "A Specialization of the Adventurer");
        helper.assertTrue(ModJobs.CARTOGRAPHER.get().unlockItem().filter(Items.CARTOGRAPHY_TABLE::equals).isPresent(),
                "Unlocked by a cartography table");
        Map<Identifier, Mission> missions = Missions.all(helper.getLevel().registryAccess());
        for (Target target : List.of(new Target("map_village", 5, 1), new Target("map_shipwreck", 10, 1), new Target("map_desert", 15, 1),
                new Target("map_jungle", 20, 1), new Target("map_pillager_outpost", 30, 2), new Target("map_desert_pyramid", 34, 2),
                new Target("map_jungle_temple", 38, 2), new Target("map_trail_ruins", 42, 2), new Target("map_badlands", 46, 2),
                new Target("map_cherry_grove", 50, 2), new Target("map_trial_chambers", 60, 3), new Target("map_monument", 63, 3),
                new Target("map_mansion", 66, 3), new Target("map_mushroom_fields", 69, 3), new Target("map_stronghold", 72, 3),
                new Target("map_ancient_city", 75, 3))) {
            Mission mission = missions.get(CivMod.id(target.name()));
            helper.assertTrue(mission != null, "Mission " + target.name() + " missing: " + missions.keySet());
            helper.assertTrue(mission.jobs().equals(List.of(ModJobs.CARTOGRAPHER.get())), target.name() + ": Cartographer only");
            helper.assertTrue(mission.recommendedLevel() == target.level() && mission.days() == target.days(),
                    target.name() + ": level " + mission.recommendedLevel() + ", days " + mission.days());
            helper.assertTrue(mission.map().isPresent() && mission.maxPerOffer() == 1, target.name() + ": one map target per offer");
            helper.assertTrue(mission.map().get().dimension().equals(Level.OVERWORLD) && mission.upgrade().isEmpty(),
                    target.name() + ": in the Overworld, without an upgrade");
        }
        for (Far far : List.of(new Far("map_fortress", 80, Level.NETHER, "nether"), new Far("map_bastion", 85, Level.NETHER, "nether"),
                new Far("map_end_city", 90, Level.END, "end"))) {
            Mission mission = missions.get(CivMod.id(far.name()));
            helper.assertTrue(mission != null, "Mission " + far.name() + " missing: " + missions.keySet());
            helper.assertTrue(mission.jobs().equals(List.of(ModJobs.CARTOGRAPHER.get())) && mission.maxPerOffer() == 1,
                    far.name() + ": Cartographer only, one per offer");
            helper.assertTrue(mission.recommendedLevel() == far.level() && mission.days() == 3,
                    far.name() + ": level " + mission.recommendedLevel() + ", days " + mission.days());
            helper.assertTrue(mission.map().orElseThrow().dimension().equals(far.dimension())
                    && mission.upgrade().filter(upgrade -> upgrade.is(CivMod.id(far.upgrade()))).isPresent(),
                    far.name() + ": dimension and upgrade " + mission.upgrade());
        }
        helper.succeed();
    }

    /** No success roll: only the death chance is rolled, whatever the provisions add. */
    private static void deathOnly(GameTestHelper helper) {
        Map<Identifier, Mission> missions = Missions.all(helper.getLevel().registryAccess());
        Job job = ModJobs.CARTOGRAPHER.get();
        MissionOdds fed = MissionOdds.NONE.withSuccessBonus(0.1);
        MissionRules.Chances easy = MissionRules.missionChances(OutcomeRules.FALLBACK, missions.get(CivMod.id("map_desert")), 25, job, fed);
        MissionRules.Chances hard = MissionRules.missionChances(OutcomeRules.FALLBACK, missions.get(CivMod.id("map_mushroom_fields")), 25, job, fed);
        helper.assertTrue(easy.success() == 0.0 && MissionRunGameTests.near(easy.death(), 0.01), "Above the level: " + easy);
        helper.assertTrue(hard.success() == 0.0 && MissionRunGameTests.near(hard.death(), 0.60), "44 levels below: " + hard);
        helper.succeed();
    }

    /** A found place comes home as a map named after the target, marked at that spot. */
    private static void findsMap(GameTestHelper helper) {
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        BlockPos place = new BlockPos(board.getX() + 128, 0, board.getZ() - 64);
        MapSearches.script(new MapSearches.Script((target, pos) -> pos.getX() == place.getX() && pos.getZ() == place.getZ(), 100_000));
        Settler settler = cartographer(helper);
        remember(helper, "map_village", place);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.FAILED);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            ItemStack map = returnWithMap(helper, settler, trip);
            Mission mission = Missions.get(helper.getLevel().registryAccess(), trip.mission()).orElseThrow();
            helper.assertTrue(map.get(DataComponents.ITEM_NAME).equals(Component.translatable("civmod.mission.map.name", mission.title())),
                    "Named after the target: " + map.get(DataComponents.ITEM_NAME));
            assertMarked(helper, map, place);
            helper.assertTrue(map.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines().isEmpty(), "No coordinates in the Overworld");
            helper.assertTrue(searches(helper).search(settler.getUUID()).isEmpty(), "The search is over");
            MapSearches.script(null);
        });
    }

    /**
     * Ring by ring on a 64-block grid from the board, 10000 samples for a one-day mission and a quarter more at skill 25; without
     * a hit the mission fails and brings nothing.
     */
    private static void findsNothing(GameTestHelper helper) {
        List<BlockPos> sampled = new ArrayList<>();
        MapSearches.script(new MapSearches.Script((target, pos) -> {
            sampled.add(pos);
            return false;
        }, 100_000));
        Settler settler = cartographer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.SUCCESS);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(sampled.size() == 12_500, "Samples: " + sampled.size());
            BlockPos board = trip.board();
            helper.assertTrue(sampled.get(0).getX() == board.getX() && sampled.get(0).getZ() == board.getZ(), "Starts at the board");
            int ring = 0;
            for (BlockPos pos : sampled) {
                int dx = pos.getX() - board.getX();
                int dz = pos.getZ() - board.getZ();
                int next = Math.max(Math.abs(dx), Math.abs(dz)) / 64;
                helper.assertTrue(dx % 64 == 0 && dz % 64 == 0 && (next == ring || next == ring + 1), "Ring by ring: " + pos);
                ring = next;
            }
            helper.assertTrue(new HashSet<>(sampled).size() == sampled.size(), "No place twice");
            helper.assertTrue(settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime()), "Back at the return time");
            helper.assertTrue(settler.getWork().buffer(board).stacks().isEmpty(), "No map: " + settler.getWork().buffer(board).stacks());
            MapSearches.script(null);
        });
    }

    /**
     * A search that is not done at the return time keeps the settler away; saved and loaded, it goes on where it was and brings
     * the map later.
     */
    private static void searchSurvivesRestart(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        List<BlockPos> sampled = new ArrayList<>();
        MapSearches.script(new MapSearches.Script((target, pos) -> {
            sampled.add(pos);
            return sampled.size() == 12_000;
        }, 500));
        Settler settler = cartographer(helper);
        rememberBiomes(helper, helper.absolutePos(MissionRunGameTests.BOARD));
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.FAILED);
        boolean[] reloaded = new boolean[1];
        helper.succeedWhen(() -> {
            MissionTrip trip = settler.getWork().missionTrip().orElse(null);
            if (!reloaded[0]) {
                helper.assertTrue(searches(helper).search(settler.getUUID()).isPresent(), "No search yet");
                MapSearches.Search search = searches(helper).search(settler.getUUID()).orElseThrow();
                helper.assertTrue(search.tried() > 0 && !search.finished(), "Under way: " + search);
                helper.assertTrue(search.wanted().reported().size() == 1, "With the reported place: " + search);
                helper.assertFalse(settler.getWork().returnFromMission(level, trip.returnTime()), "Not back while searching");
                reload(level);
                helper.assertTrue(searches(helper).search(settler.getUUID()).equals(Optional.of(search)), "Saved: " + search);
                reloaded[0] = true;
            }
            helper.assertTrue(settler.getWork().isAway() && searches(helper).search(settler.getUUID()).orElseThrow().finished(),
                    "Still searching");
            helper.assertTrue(sampled.size() == 12_000 && new HashSet<>(sampled).size() == 12_000, "Went on: " + sampled.size());
            helper.assertTrue(settler.getWork().returnFromMission(level, trip.returnTime() + 100), "Back, a little late");
            helper.assertTrue(settler.getWork().buffer(trip.board()).stacks().size() == 1, "With the map");
            MapSearches.script(null);
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    /** Catch-up past the return time does not finish the search at once; it brings the map once the search is done. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        MapSearches.script(new MapSearches.Script((target, pos) -> false, 1));
        Settler settler = cartographer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.FAILED);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        boolean[] searching = new boolean[1];
        helper.succeedWhen(() -> {
            helper.assertTrue(settler.getWork().isAway(), "Not away yet");
            MissionTrip trip = settler.getWork().missionTrip().orElseThrow();
            if (!searching[0]) {
                settler.getWork().setCatchUp(level.getOverworldClockTime(), trip.returnTime() + 1000);
                CatchUp.runNow(level, List.of(settler));
                helper.assertTrue(settler.getWork().isAway(), "Still away: the search is not done");
                MapSearches.script(new MapSearches.Script((target, pos) -> true, 1));
                searching[0] = true;
            }
            helper.assertTrue(searches(helper).search(settler.getUUID()).orElseThrow().finished(), "Still searching");
            settler.getWork().setCatchUp(trip.returnTime() - 1, trip.returnTime() + 1000);
            CatchUp.runNow(level, List.of(settler));
            helper.assertFalse(settler.getWork().isAway(), "Returned during catch-up");
            Container container = (Container) level.getBlockEntity(board);
            helper.assertTrue(container.hasAnyMatching(stack -> stack.is(Items.FILLED_MAP))
                    || settler.getWork().buffer(board).stacks().stream().anyMatch(stack -> stack.is(Items.FILLED_MAP)), "Map brought");
            MapSearches.script(null);
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    /** Death stays possible without a success roll, even with the place found; the search goes with the settler. */
    private static void death(GameTestHelper helper) {
        MapSearches.script(new MapSearches.Script((target, pos) -> true, 1));
        Settler settler = cartographer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.DEATH);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime()), "The mission ends");
            helper.assertTrue(settler.isRemoved(), "Died despite the find");
            helper.assertTrue(searches(helper).search(settler.getUUID()).isEmpty(), "No search left");
            helper.assertTrue(settlement(helper).mapMemory().places().isEmpty(), "Nothing reported: " + settlement(helper).mapMemory());
            MapSearches.script(null);
        });
    }

    /** An unload keeps the search of a settler away; a settler removed for good takes it along. */
    private static void discarded(GameTestHelper helper) {
        MapSearches.script(new MapSearches.Script((target, pos) -> false, 1));
        Settler settler = cartographer(helper);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(searches(helper).search(settler.getUUID()).isPresent(), "Searching");
            settler.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            helper.assertTrue(searches(helper).search(settler.getUUID()).isPresent(), "Kept on unload");
            settler.discard();
            helper.assertTrue(searches(helper).search(settler.getUUID()).isEmpty(), "Cancelled with the settler");
            MapSearches.script(null);
        });
    }

    /**
     * A structure search takes the candidates of the structure's placement, ring by ring of its grid cells from the board: 200 for
     * a one-day mission and a quarter more at skill 25.
     */
    private static void structureCandidates(GameTestHelper helper) {
        List<BlockPos> candidates = new ArrayList<>();
        MapSearches.script(new MapSearches.Script((target, pos) -> {
            candidates.add(pos);
            return false;
        }, 100_000));
        Settler settler = villageCartographer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.SUCCESS);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(candidates.size() == 250, "Candidates: " + candidates.size());
            helper.assertTrue(new HashSet<>(candidates).size() == candidates.size(), "No place twice");
            int boardX = Math.floorDiv(trip.board().getX() >> 4, VILLAGE_SPACING);
            int boardZ = Math.floorDiv(trip.board().getZ() >> 4, VILLAGE_SPACING);
            int ring = 0;
            for (BlockPos pos : candidates) {
                int dx = Math.floorDiv(pos.getX() >> 4, VILLAGE_SPACING) - boardX;
                int dz = Math.floorDiv(pos.getZ() >> 4, VILLAGE_SPACING) - boardZ;
                int next = Math.max(Math.abs(dx), Math.abs(dz));
                helper.assertTrue(next == ring || next == ring + 1, "Ring by ring: " + pos);
                ring = next;
            }
            helper.assertTrue(settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime()), "Back at the return time");
            helper.assertTrue(settler.getWork().buffer(trip.board()).stacks().isEmpty(), "No map: " + settler.getWork().buffer(trip.board()).stacks());
            MapSearches.script(null);
        });
    }

    /** A structure that generates at a candidate comes home as a map named after the target, marked there. */
    private static void structureMap(GameTestHelper helper) {
        List<BlockPos> candidates = new ArrayList<>();
        MapSearches.script(new MapSearches.Script((target, pos) -> {
            candidates.add(pos);
            return candidates.size() == 3;
        }, 100_000));
        Settler settler = villageCartographer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.FAILED);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(candidates.size() == 3, "Stops at the find: " + candidates.size());
            ItemStack map = returnWithMap(helper, settler, trip);
            helper.assertTrue(map.get(DataComponents.ITEM_NAME).equals(Component.translatable("civmod.mission.map.name",
                    Component.translatable("mission.civmod.map_village"))), "Named after the target: " + map.get(DataComponents.ITEM_NAME));
            assertMarked(helper, map, candidates.get(2));
            MapSearches.script(null);
        });
    }

    /**
     * A biome search passes samples nearer than 500 blocks to a reported place of its target by, and the delivered map adds its
     * place to the settlement's memory, which is saved with the settlement.
     */
    private static void otherBiome(GameTestHelper helper) {
        MapSearches.script(new MapSearches.Script((target, pos) -> true, 100_000));
        Settler settler = cartographer(helper);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        rememberBiomes(helper, board);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.FAILED);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            Identifier mission = trip.mission();
            helper.assertTrue(settlement(helper).mapMemory().of(mission).size() == 1, "Not remembered before the delivery");
            helper.assertTrue(settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime()), "Back at the return time");
            List<BlockPos> reported = settlement(helper).mapMemory().of(mission);
            helper.assertTrue(reported.size() == 2, "Remembered: " + reported);
            // Rings 1 to 5 stay within 453 blocks; ring 6 starts at its corner.
            BlockPos place = reported.get(1);
            helper.assertTrue(place.getX() == board.getX() - 384 && place.getZ() == board.getZ() - 384, "Another place: " + place);
            ItemStack map = settler.getWork().buffer(trip.board()).stacks().get(0);
            assertMarked(helper, map, place);
            var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
            Settlement loaded = Settlement.CODEC.parse(ops, Settlement.CODEC.encodeStart(ops, settlement(helper)).getOrThrow())
                    .getOrThrow();
            helper.assertTrue(loaded.mapMemory().equals(settlement(helper).mapMemory()), "Saved: " + loaded.mapMemory());
            MapSearches.script(null);
        });
    }

    /** A structure search passes a reported place by, and only that one. */
    private static void otherStructure(GameTestHelper helper) {
        List<BlockPos> candidates = new ArrayList<>();
        MapSearches.script(new MapSearches.Script((target, pos) -> {
            candidates.add(pos);
            return true;
        }, 100_000));
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        Identifier village = CivMod.id("map_village");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        searches(helper).start(first, new MapSearches.Wanted(village, List.of()), origin, 200);
        helper.succeedWhen(() -> {
            MapSearches.Search search = searches(helper).search(first).orElseThrow();
            helper.assertTrue(search.finished(), "Still searching");
            BlockPos reported = search.hit().orElseThrow();
            if (searches(helper).search(second).isEmpty()) {
                searches(helper).start(second, new MapSearches.Wanted(village, List.of(reported)), origin, 200);
            }
            MapSearches.Search next = searches(helper).search(second).orElseThrow();
            helper.assertTrue(next.finished(), "Still searching");
            helper.assertTrue(candidates.size() == 3 && !candidates.get(2).equals(reported)
                    && next.hit().equals(Optional.of(candidates.get(2))),
                    "The next place: " + next.hit() + " of " + candidates);
            helper.assertTrue(next.tried() == 2, "The reported place counts against the quota: " + next.tried());
            searches(helper).cancel(first);
            searches(helper).cancel(second);
            MapSearches.script(null);
        });
    }

    /** 500 blocks between two places of a biome target, four times as many in a Large Biomes world. */
    private static void repeatDistance(GameTestHelper helper) {
        ChunkGenerator flat = helper.getLevel().getChunkSource().getGenerator();
        ChunkGenerator large = new NoiseBasedChunkGenerator(flat.getBiomeSource(), helper.getLevel().registryAccess()
                .lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.LARGE_BIOMES));
        helper.assertTrue(MapSearches.biomeRepeatDistance(flat) == 500, "Default: " + MapSearches.biomeRepeatDistance(flat));
        helper.assertTrue(MapSearches.biomeRepeatDistance(large) == 2000, "Large Biomes: " + MapSearches.biomeRepeatDistance(large));
        helper.succeed();
    }

    /** The Nether search starts at the board's x and z divided by 8; the map shows the Nether and states X and Z. */
    private static void netherMap(GameTestHelper helper) {
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        // Nether fortresses and bastions share one grid of 27 chunks.
        farMap(helper, ModItems.NETHER_UPGRADE.get(), "map_fortress", Level.NETHER, 27,
                new BlockPos(Math.floorDiv(board.getX(), 8), 0, Math.floorDiv(board.getZ(), 8)));
    }

    /** The End search starts at 0/0, wherever the board is; the map shows the End and states X and Z. */
    private static void endMap(GameTestHelper helper) {
        farMap(helper, ModItems.END_UPGRADE.get(), "map_end_city", Level.END, 20, BlockPos.ZERO);
    }

    /** Runs a mission whose first candidate hits; {@code spacing} is the grid of the target's structure set, in chunks. */
    private static void farMap(GameTestHelper helper, Item upgrade, String name, ResourceKey<Level> dimension, int spacing,
            BlockPos start) {
        List<BlockPos> candidates = new ArrayList<>();
        MapSearches.script(new MapSearches.Script((target, pos) -> {
            candidates.add(pos);
            return target.dimension().equals(dimension);
        }, 100_000));
        TestSettlements.setBlock(helper, MissionRunGameTests.BOARD, ModBlocks.MISSION_BOARD.get());
        CraftingUpgradeGameTests.click(helper, helper.makeMockPlayer(GameType.SURVIVAL), MissionRunGameTests.BOARD, new ItemStack(upgrade));
        Settler settler = MissionRunGameTests.missionSettler(helper, ModJobs.CARTOGRAPHER.get(), "Cartographer",
                mission -> mission.title().equals(Component.translatable("mission.civmod." + name)));
        assignMarked(helper, settler);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.FAILED);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(candidates.size() == 1, "The first candidate: " + candidates);
            BlockPos place = candidates.get(0);
            helper.assertTrue(cell(place.getX(), spacing) == cell(start.getX(), spacing)
                    && cell(place.getZ(), spacing) == cell(start.getZ(), spacing), "Starts at " + start + ": " + place);
            ItemStack map = returnWithMap(helper, settler, trip);
            assertMarked(helper, map, place);
            helper.assertTrue(MapItem.getSavedData(map, helper.getLevel()).dimension.equals(dimension), "A map of " + dimension);
            List<String> lore = map.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines().stream()
                    .map(line -> line.getString()).toList();
            helper.assertTrue(lore.equals(List.of(Component.translatable("civmod.mission.map.coordinates",
                    Integer.toString(place.getX()), Integer.toString(place.getZ())).getString())), "X and Z in the tooltip: " + lore);
            helper.assertTrue(settlement(helper).mapMemory().of(trip.mission()).equals(List.of(place)),
                    "Remembered: " + settlement(helper).mapMemory());
            MapSearches.script(null);
        });
    }

    /** The settler returns at its return time with one map. */
    private static ItemStack returnWithMap(GameTestHelper helper, Settler settler, MissionTrip trip) {
        helper.assertTrue(settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime()), "Back at the return time");
        List<ItemStack> brought = settler.getWork().buffer(trip.board()).stacks();
        helper.assertTrue(brought.size() == 1 && brought.get(0).is(Items.FILLED_MAP), "One map: " + brought);
        return brought.get(0);
    }

    private static void assertMarked(GameTestHelper helper, ItemStack map, BlockPos place) {
        MapDecorations.Entry mark = map.get(DataComponents.MAP_DECORATIONS).decorations().get("+");
        helper.assertTrue(mark != null && mark.x() == place.getX() && mark.z() == place.getZ(), "Marked at the place: " + mark);
    }

    /** The player assigns the marked mission: the settler takes it whatever its level. */
    private static void assignMarked(GameTestHelper helper, Settler settler) {
        List<MissionOffer.Entry> offer = MissionRunGameTests.offer(helper);
        int marked = IntStream.range(0, offer.size()).filter(index -> offer.get(index).marked()).findFirst().orElseThrow();
        helper.assertTrue(MissionOffers.assign(SettlementData.get(helper.getLevel()), helper.absolutePos(MissionRunGameTests.BOARD),
                marked, offer.get(marked).mission(), settler.getUUID(), ModJobs.CARTOGRAPHER.get(),
                Missions.all(helper.getLevel().registryAccess())), "Assigned");
    }

    /** The grid cell of a block coordinate. */
    private static int cell(int block, int spacingChunks) {
        return Math.floorDiv(block >> 4, spacingChunks);
    }

    private static Settlement settlement(GameTestHelper helper) {
        return SettlementData.get(helper.getLevel()).settlementAt(helper.absolutePos(MissionRunGameTests.BOARD)).orElseThrow();
    }

    private static void remember(GameTestHelper helper, String mission, BlockPos place) {
        SettlementData.get(helper.getLevel()).updateMapMemory(settlement(helper), memory -> memory.with(CivMod.id(mission), place));
    }

    /** A place reported for each of the one-day biome targets, whichever the settler takes. */
    private static void rememberBiomes(GameTestHelper helper, BlockPos place) {
        remember(helper, "map_desert", place);
        remember(helper, "map_jungle", place);
    }

    /** A Cartographer on a level-2 board with a one-day biome target marked. */
    private static Settler cartographer(GameTestHelper helper) {
        return MissionRunGameTests.missionSettler(helper, ModJobs.CARTOGRAPHER.get(), "Cartographer",
                mission -> mission.days() == 1 && mission.map().flatMap(MapTarget::biomes).isPresent() && mission.recommendedLevel() <= 25);
    }

    /** The same with the village target marked. */
    private static Settler villageCartographer(GameTestHelper helper) {
        return MissionRunGameTests.missionSettler(helper, ModJobs.CARTOGRAPHER.get(), "Cartographer",
                mission -> mission.title().equals(Component.translatable("mission.civmod.map_village")));
    }

    private static MapSearches searches(GameTestHelper helper) {
        return MapSearches.of(helper.getLevel().getServer());
    }

    /** What a restart does to the searches: they are written out and read back. */
    private static void reload(ServerLevel level) {
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        Codec<MapSearches> codec = MapSearches.CODEC;
        MapSearches loaded = codec.parse(ops, codec.encodeStart(ops, MapSearches.of(level.getServer())).getOrThrow()).getOrThrow();
        level.getServer().overworld().getDataStorage().set(MapSearches.TYPE, loaded);
    }
}
