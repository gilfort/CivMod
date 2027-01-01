package com.gilfort.civmod.gametest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.mission.MissionOffer;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.StationTypes;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for Missions and the daily mission offer of the Mission Board (vault {@code Systems/Mission Jobs.md}).
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MissionOfferGameTests {

    private static final BlockPos BOARD = new BlockPos(0, 64, 0);
    private static final Identifier COMMON = CivMod.id("test_common");
    private static final Identifier RARE = CivMod.id("test_rare");
    private static final Identifier SPECIAL = CivMod.id("test_special");

    private MissionOfferGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "mission_offer_size", MissionOfferGameTests::offerSize);
            register(helper, "mission_draw_per_job", MissionOfferGameTests::drawPerJob);
            register(helper, "mission_draw_weights", MissionOfferGameTests::drawWeights);
            register(helper, "mission_draw_maximum", MissionOfferGameTests::drawMaximum);
            register(helper, "mission_draw_level_filter", MissionOfferGameTests::drawLevelFilter);
            register(helper, "mission_refill_keeps_marked", MissionOfferGameTests::refillKeepsMarked);
            register(helper, "mission_offer_daily_refill", MissionOfferGameTests::dailyRefill);
            register(helper, "mission_offer_per_board", MissionOfferGameTests::perBoard);
            register(helper, "mission_offer_persistence", MissionOfferGameTests::persistence);
            register(helper, "mission_samples", MissionOfferGameTests::samples);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    static Mission mission(Job job, int weight, int maxPerOffer) {
        return new Mission(Component.literal("Test"), Component.empty(), Optional.empty(), List.of(BuiltInLootTables.SIMPLE_DUNGEON), 1, 10, 2,
                List.of(job), weight, maxPerOffer);
    }

    private static Job specialization() {
        return ModJobs.REGISTRY.getValue(CivMod.id("gametest_mission_specialization"));
    }

    private static long count(List<MissionOffer.Entry> offer, Identifier mission) {
        return offer.stream().filter(entry -> entry.mission().equals(mission)).count();
    }

    /**
     * Each Mission Job of the board has its own number of missions: the Adventurer the board level plus 1 per open
     * Station Types slot without a Specialization (an empty board: level + 1); every unlocked Specialization as many as
     * the board level.
     */
    private static void offerSize(GameTestHelper helper) {
        Job adventurer = ModJobs.ADVENTURER.get();
        Job other = specialization();
        Job scout = ModJobs.REGISTRY.getValue(Identifier.fromNamespaceAndPath("civmod_example", "scout"));
        helper.assertTrue(MissionRules.quotas(List.of(adventurer), 1, 1).equals(Map.of(adventurer, 2)), "Level 1, empty slot: 2 Adventurer missions");
        helper.assertTrue(MissionRules.quotas(List.of(adventurer, other), 1, 0).equals(Map.of(adventurer, 1, other, 1)), "Level 1 with a Specialization: 1 + 1");
        helper.assertTrue(MissionRules.quotas(List.of(adventurer, other), 2, 1).equals(Map.of(adventurer, 3, other, 2)),
                "Level 2 with a Specialization, one slot empty: 3 + 2");
        helper.assertTrue(MissionRules.quotas(List.of(adventurer), 2, 2).equals(Map.of(adventurer, 4)), "Level 2, empty slots: 4 Adventurer missions");
        helper.assertTrue(MissionRules.quotas(List.of(adventurer, other, scout), 4, 2).equals(Map.of(adventurer, 6, other, 4, scout, 4)),
                "Level 4, two slots empty: 4 + 2, 4 per Specialization");
        helper.assertTrue(MissionRules.quotas(List.of(adventurer), 5, 5).equals(Map.of(adventurer, 10)), "Level 5 without Specializations: 10");
        helper.assertTrue(MissionRules.quotas(List.of(adventurer, other, scout), 5, 3).values().stream().mapToInt(Integer::intValue).sum() == 18,
                "Level 5, two Specializations: 5 + 3 + 5 + 5");
        helper.assertTrue(MissionRules.MAX_OFFER_SIZE == 30, "Largest offer: 5 + 5 × 5");
        // The Bard is no Mission Specialization any more (#210): the Adventurer's single pool keeps the vault size, 2 x level.
        Job alone = ModJobs.LUMBERJACK.get();
        helper.assertFalse(StationTypes.hasStationTypes(alone), "The Lumberjack has no Specializations");
        for (int level = 1; level <= 5; level++) {
            int slots = StationTypes.emptySlots(new SettlementBlock(BOARD, alone, level, true));
            helper.assertTrue(slots == level, "Level " + level + ": every open slot is empty: " + slots);
            helper.assertTrue(MissionRules.quotas(List.of(alone), level, slots).equals(Map.of(alone, 2 * level)),
                    "A pool without Specializations offers 2 x level at level " + level);
        }
        helper.succeed();
    }

    /** Every Mission Job's missions are drawn for its own quota; a kept marked entry counts towards its job's quota. */
    private static void drawPerJob(GameTestHelper helper) {
        Map<Identifier, Mission> pool = new LinkedHashMap<>();
        pool.put(COMMON, mission(ModJobs.ADVENTURER.get(), 50, 100));
        pool.put(SPECIAL, mission(specialization(), 1, 100));
        Map<Job, Integer> quotas = new LinkedHashMap<>();
        quotas.put(ModJobs.ADVENTURER.get(), 3);
        quotas.put(specialization(), 2);
        List<MissionOffer.Entry> offer = MissionRules.refill(List.of(), pool, quotas, RandomSource.create(8L));
        helper.assertTrue(count(offer, COMMON) == 3 && count(offer, SPECIAL) == 2, "3 Adventurer and 2 Specialization missions: " + offer);
        List<MissionOffer.Entry> kept = MissionRules.refill(List.of(new MissionOffer.Entry(SPECIAL, true)), pool, quotas, RandomSource.create(8L));
        helper.assertTrue(count(kept, COMMON) == 3 && count(kept, SPECIAL) == 2 && kept.getFirst().marked(),
                "The marked Specialization mission uses one of its 2: " + kept);
        helper.succeed();
    }

    /** A mission with weight 3 is drawn about three times as often as one with weight 1. */
    private static void drawWeights(GameTestHelper helper) {
        Map<Identifier, Mission> pool = new LinkedHashMap<>();
        pool.put(COMMON, mission(ModJobs.ADVENTURER.get(), 3, 100));
        pool.put(RARE, mission(ModJobs.ADVENTURER.get(), 1, 100));
        RandomSource random = RandomSource.create(42L);
        long common = 0;
        long total = 0;
        for (int i = 0; i < 100; i++) {
            List<MissionOffer.Entry> offer = MissionRules.refill(List.of(), pool, Map.of(ModJobs.ADVENTURER.get(), 20), random);
            helper.assertTrue(offer.size() == 20, "Full offer: " + offer.size());
            common += count(offer, COMMON);
            total += offer.size();
        }
        double share = common / (double) total;
        helper.assertTrue(share > 0.70 && share < 0.80, "Weight 3 of 4 should give ~75 %, got " + share);
        helper.succeed();
    }

    /** A mission appears at most its maximum per offer; with every mission at its maximum the offer stays short. */
    private static void drawMaximum(GameTestHelper helper) {
        Map<Identifier, Mission> pool = new LinkedHashMap<>();
        pool.put(RARE, mission(ModJobs.ADVENTURER.get(), 1000, 1));
        pool.put(COMMON, mission(ModJobs.ADVENTURER.get(), 1, 3));
        List<MissionOffer.Entry> offer = MissionRules.refill(List.of(), pool, Map.of(ModJobs.ADVENTURER.get(), 10), RandomSource.create(1L));
        helper.assertTrue(count(offer, RARE) == 1, "Rare at most once: " + offer);
        helper.assertTrue(count(offer, COMMON) == 3, "Common at most three times: " + offer);
        helper.assertTrue(offer.size() == 4, "The pool is exhausted after 4 entries: " + offer);
        helper.assertTrue(offer.stream().noneMatch(MissionOffer.Entry::marked), "New entries are unmarked");
        helper.succeed();
    }

    /** Only missions a Mission Job unlocked at the board (by its Station Types) can take are drawn. */
    private static void drawLevelFilter(GameTestHelper helper) {
        Map<Identifier, Mission> pool = new LinkedHashMap<>();
        pool.put(SPECIAL, mission(specialization(), 1, 20));
        pool.put(COMMON, mission(ModJobs.ADVENTURER.get(), 1, 20));
        SettlementData data = new SettlementData();
        BlockPos board = new BlockPos(0, 64, 0);
        placeBoard(data, board, 5);
        List<MissionOffer.Entry> locked = MissionOffers.refresh(data, board, 1L, pool, RandomSource.create(2L));
        helper.assertTrue(count(locked, SPECIAL) == 0 && count(locked, COMMON) == 10, "Without Station Types only Adventurer missions (5 + 5 empty slots): " + locked);
        TestAssignments.setStationType(data, board, 1, Items.BELL);
        List<MissionOffer.Entry> unlocked = MissionOffers.refresh(data, board, 2L, pool, RandomSource.create(2L));
        helper.assertTrue(count(unlocked, SPECIAL) > 0, "The bell adds Specialization missions: " + unlocked);
        helper.succeed();
    }

    /**
     * A refill keeps marked entries (counted towards size and maximum), replaces unmarked ones and drops marked entries
     * whose mission no longer exists.
     */
    private static void refillKeepsMarked(GameTestHelper helper) {
        Map<Identifier, Mission> pool = new LinkedHashMap<>();
        pool.put(RARE, mission(ModJobs.ADVENTURER.get(), 1000, 1));
        pool.put(COMMON, mission(ModJobs.ADVENTURER.get(), 1, 20));
        List<MissionOffer.Entry> before = List.of(new MissionOffer.Entry(COMMON, true), new MissionOffer.Entry(COMMON, false),
                new MissionOffer.Entry(RARE, true), new MissionOffer.Entry(CivMod.id("removed"), true));
        List<MissionOffer.Entry> after = MissionRules.refill(before, pool, Map.of(ModJobs.ADVENTURER.get(), 4), RandomSource.create(3L));
        helper.assertTrue(after.size() == 4, "Refilled to 4: " + after);
        helper.assertTrue(after.subList(0, 2).equals(List.of(new MissionOffer.Entry(COMMON, true), new MissionOffer.Entry(RARE, true))),
                "Marked entries stay first, in order: " + after);
        helper.assertTrue(after.subList(2, 4).equals(List.of(new MissionOffer.Entry(COMMON, false), new MissionOffer.Entry(COMMON, false))),
                "The rare mission is at its maximum, so only common ones are drawn: " + after);
        helper.succeed();
    }

    private static Map<Identifier, Mission> distinctPool() {
        Map<Identifier, Mission> pool = new LinkedHashMap<>();
        for (int i = 0; i < 30; i++) {
            pool.put(CivMod.id("test_" + i), mission(ModJobs.ADVENTURER.get(), 1, 1));
        }
        return pool;
    }

    private static Settlement placeBoard(SettlementData data, BlockPos pos, int level) {
        return TestSettlements.place(data, pos, ModJobs.ADVENTURER.get(), level)
                .settlement().orElseThrow();
    }

    private static List<MissionOffer.Entry> entries(SettlementData data, BlockPos board) {
        return data.settlementAt(board).flatMap(s -> s.block(board)).orElseThrow().missionOffer().entries();
    }

    /**
     * The first access fills the offer; within a day it stays; the next day unmarked entries are replaced and marked
     * ones stay. Other JobBlocks have no offer.
     */
    private static void dailyRefill(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        placeBoard(data, BOARD, 2);
        Map<Identifier, Mission> pool = distinctPool();
        RandomSource random = RandomSource.create(5L);
        List<MissionOffer.Entry> first = MissionOffers.refresh(data, BOARD, 10L, pool, random);
        helper.assertTrue(first.size() == 4, "A level-2 board offers 4 missions: " + first);
        helper.assertTrue(MissionOffers.setMarked(data, BOARD, 1, first.get(1).mission(), true), "Entry 1 is marked");
        helper.assertTrue(MissionOffers.setMarked(data, BOARD, 2, first.get(2).mission(), true), "Entry 2 is marked");
        helper.assertTrue(MissionOffers.setMarked(data, BOARD, 2, first.get(2).mission(), false), "Entry 2 is unmarked again");
        helper.assertFalse(MissionOffers.setMarked(data, BOARD, 3, first.get(0).mission(), true), "A stale mission id changes nothing");
        helper.assertFalse(entries(data, BOARD).get(3).marked(), "Entry 3 stays unmarked");
        helper.assertFalse(MissionOffers.setMarked(data, BOARD, 9, first.get(0).mission(), true), "No entry 9");
        List<MissionOffer.Entry> sameDay = MissionOffers.refresh(data, BOARD, 10L, pool, random);
        helper.assertTrue(sameDay.equals(entries(data, BOARD)) && sameDay.size() == 4 && sameDay.get(1).marked()
                && sameDay.get(0).mission().equals(first.get(0).mission()), "Unchanged within the day: " + sameDay);
        List<MissionOffer.Entry> nextDay = MissionOffers.refresh(data, BOARD, 11L, pool, random);
        helper.assertTrue(nextDay.size() == 4, "Refilled to 4: " + nextDay);
        helper.assertTrue(nextDay.get(0).equals(new MissionOffer.Entry(first.get(1).mission(), true)), "The marked entry stays: " + nextDay);
        helper.assertTrue(nextDay.subList(1, 4).stream().noneMatch(MissionOffer.Entry::marked), "New entries are unmarked: " + nextDay);
        List<Identifier> replaced = List.of(first.get(0).mission(), first.get(2).mission(), first.get(3).mission());
        helper.assertTrue(!nextDay.subList(1, 4).stream().map(MissionOffer.Entry::mission).toList().equals(replaced),
                "Unmarked entries are drawn again: " + nextDay);

        BlockPos lumberjack = new BlockPos(5, 64, 0);
        TestSettlements.place(data, lumberjack, ModJobs.LUMBERJACK.get(), 1);
        helper.assertTrue(MissionOffers.refresh(data, lumberjack, 11L, pool, random).isEmpty(), "A Lumberjack block has no offer");
        helper.succeed();
    }

    /** Several boards in one settlement each have their own offer and marks. */
    private static void perBoard(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = placeBoard(data, BOARD, 1);
        BlockPos second = new BlockPos(5, 64, 0);
        helper.assertTrue(placeBoard(data, second, 3) == settlement, "Both boards in one settlement");
        Map<Identifier, Mission> pool = distinctPool();
        RandomSource random = RandomSource.create(6L);
        List<MissionOffer.Entry> offer = MissionOffers.refresh(data, BOARD, 0L, pool, random);
        helper.assertTrue(offer.size() == 2, "Level 1: 2 missions");
        helper.assertTrue(MissionOffers.refresh(data, second, 0L, pool, random).size() == 6, "Level 3 without Specializations: 4 + 2 empty slots");
        MissionOffers.setMarked(data, BOARD, 0, offer.get(0).mission(), true);
        helper.assertTrue(entries(data, BOARD).get(0).marked(), "Marked on the first board");
        helper.assertTrue(entries(data, second).stream().noneMatch(MissionOffer.Entry::marked), "Nothing marked on the second board");
        helper.succeed();
    }

    /** The three sample missions load from the mod's datapack and fill a level-1 board for the Adventurer. */
    private static void samples(GameTestHelper helper) {
        Map<Identifier, Mission> missions = Missions.all(helper.getLevel().registryAccess());
        for (String name : List.of("dungeon_raid", "abandoned_mineshaft", "village_heist")) {
            Mission mission = missions.get(CivMod.id(name));
            helper.assertTrue(mission != null, "Sample mission " + name + " missing: " + missions.keySet());
            helper.assertTrue(mission.jobs().contains(ModJobs.ADVENTURER.get()), name + " is an Adventurer mission");
            helper.assertTrue(mission.lootTables().stream().allMatch(table -> table.identifier().getNamespace().equals("minecraft")),
                    name + " uses vanilla loot tables");
        }
        for (String type : List.of("plains", "desert", "savanna", "snow", "taiga", "jungle", "swamp")) {
            Mission invite = missions.get(CivMod.id("invite_villagers_" + type));
            Mission migration = missions.get(CivMod.id("village_migration_" + type));
            helper.assertTrue(invite != null && migration != null, "Villager missions for " + type + " missing: " + missions.keySet());
            boolean rare = type.equals("jungle") || type.equals("swamp");
            for (Mission mission : List.of(invite, migration)) {
                helper.assertTrue(mission.jobs().equals(List.of(ModJobs.ADVENTURER.get())), type + ": Adventurer only");
                helper.assertTrue(mission.villagers().orElseThrow().type().is(Identifier.withDefaultNamespace(type)), type + ": biome type");
                helper.assertTrue(rare ? mission.weight() < missions.get(CivMod.id("invite_villagers_plains")).weight()
                        : mission.weight() == missions.get(CivMod.id("invite_villagers_plains")).weight(), type + ": weight " + mission.weight());
            }
            helper.assertTrue(invite.recommendedLevel() == 5 && invite.days() == 2 && invite.villagers().orElseThrow().count() == 1,
                    "Invite Villagers: Lv 5, 2 days, 1 Villager");
            helper.assertTrue(migration.recommendedLevel() == 40 && migration.days() == 3 && migration.villagers().orElseThrow().count() == 3,
                    "Village Migration: Lv 40, 3 days, 3 Villagers");
        }
        assertStructureMission(helper, missions, new StructureMission("shipwreck", 15, 1, 2,
                List.of(BuiltInLootTables.SHIPWRECK_SUPPLY, BuiltInLootTables.SHIPWRECK_TREASURE, BuiltInLootTables.SHIPWRECK_MAP)));
        assertStructureMission(helper, missions, new StructureMission("desert_pyramid", 25, 2, 2, List.of(BuiltInLootTables.DESERT_PYRAMID)));
        assertStructureMission(helper, missions, new StructureMission("jungle_temple", 30, 2, 2, List.of(BuiltInLootTables.JUNGLE_TEMPLE)));
        assertStructureMission(helper, missions, new StructureMission("pillager_outpost", 35, 2, 3, List.of(BuiltInLootTables.PILLAGER_OUTPOST)));
        // The Villager missions weigh 24 in total (2 each, 1 for jungle and swamp), so they are about every fifth offer.
        int villagerWeight = missions.values().stream().filter(mission -> mission.villagers().isPresent()).mapToInt(Mission::weight).sum();
        helper.assertTrue(villagerWeight == 24, "Villager missions weigh 24 in total: " + villagerWeight);
        helper.assertTrue(missions.get(CivMod.id("village_heist")).weight() == 30 && missions.get(CivMod.id("dungeon_raid")).weight() == 20
                && missions.get(CivMod.id("abandoned_mineshaft")).weight() == 20, "Loot weights 30, 20 and 20");
        helper.assertTrue(missions.values().stream().noneMatch(mission -> mission.jobs().contains(ModJobs.BARD.get())), "No mission is for the Bard");
        Mission dungeon = missions.get(CivMod.id("dungeon_raid"));
        helper.assertTrue(dungeon.lootTables().equals(List.of(BuiltInLootTables.SIMPLE_DUNGEON)), "Dungeon Raid loot: " + dungeon.lootTables());
        SettlementData data = new SettlementData();
        placeBoard(data, BOARD, 1);
        helper.assertTrue(MissionOffers.refresh(data, BOARD, 0L, missions, RandomSource.create(9L)).size() == 2, "A level-1 board fills its offer");
        helper.succeed();
    }

    /** What a structure loot mission is expected to be. */
    private record StructureMission(String name, int level, int days, int rolls, List<ResourceKey<LootTable>> loot) {
    }

    private static void assertStructureMission(GameTestHelper helper, Map<Identifier, Mission> missions, StructureMission expected) {
        String name = expected.name();
        Mission mission = missions.get(CivMod.id(name));
        helper.assertTrue(mission != null, "Loot mission " + name + " missing: " + missions.keySet());
        helper.assertTrue(mission.jobs().equals(List.of(ModJobs.ADVENTURER.get())), name + ": Adventurer only");
        helper.assertTrue(mission.recommendedLevel() == expected.level() && mission.days() == expected.days() && mission.rolls() == expected.rolls(),
                name + ": level " + mission.recommendedLevel() + ", days " + mission.days() + ", rolls " + mission.rolls());
        helper.assertTrue(mission.weight() == 10 && mission.maxPerOffer() == 4, name + ": weight " + mission.weight() + ", max " + mission.maxPerOffer());
        helper.assertTrue(mission.lootTables().equals(expected.loot()), name + " loot: " + mission.lootTables());
    }

    /** Offer, marks and refill day survive a save / load round trip. */
    private static void persistence(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        placeBoard(data, BOARD, 2);
        List<MissionOffer.Entry> offer = MissionOffers.refresh(data, BOARD, 7L, distinctPool(), RandomSource.create(7L));
        MissionOffers.setMarked(data, BOARD, 3, offer.get(3).mission(), true);
        var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
        SettlementData loaded = SettlementData.CODEC.parse(ops, SettlementData.CODEC.encodeStart(ops, data).getOrThrow()).getOrThrow();
        MissionOffer saved = data.settlementAt(BOARD).flatMap(s -> s.block(BOARD)).orElseThrow().missionOffer();
        MissionOffer restored = loaded.settlementAt(BOARD).flatMap(s -> s.block(BOARD)).orElseThrow().missionOffer();
        helper.assertTrue(restored.equals(saved) && restored.day() == 7L && restored.entries().get(3).marked(), "Offer lost: " + restored);
        helper.assertTrue(MissionOffers.refresh(loaded, BOARD, 7L, distinctPool(), RandomSource.create(8L)).equals(saved.entries()),
                "No second refill on the same day after loading");
        helper.succeed();
    }
}
