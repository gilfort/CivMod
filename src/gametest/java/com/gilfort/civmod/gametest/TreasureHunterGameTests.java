package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.menu.StationTypesTabData;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.mission.MissionOffer;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for the Treasure Hunter (vault {@code Jobs/Treasure Hunter.md}), a Mission Specialization of the Adventurer. */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class TreasureHunterGameTests {

    private static final BlockPos BOARD = new BlockPos(1, 1, 1);

    private TreasureHunterGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "treasure_hunter_unlock", TreasureHunterGameTests::unlock);
            register(helper, "treasure_hunter_missions", TreasureHunterGameTests::missions);
            register(helper, "treasure_hunter_expedition", TreasureHunterGameTests::expedition);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static Job treasureHunter() {
        return ModJobs.REGISTRY.getValue(CivMod.id("treasure_hunter"));
    }

    /** A compass in a Station Types slot unlocks the Treasure Hunter, which has the base values of the Adventurer. */
    private static void unlock(GameTestHelper helper) {
        TestSettlements.setBlock(helper, BOARD, ModBlocks.MISSION_BOARD.get());
        BlockPos board = helper.absolutePos(BOARD);
        Job hunter = treasureHunter();
        helper.assertTrue(hunter != null && hunter.category() == JobCategory.MISSION
                && hunter.parent().equals(Optional.of(ModJobs.ADVENTURER.get())),
                "A Mission Specialization of the Adventurer");
        helper.assertTrue(hunter.baseExp() == 10 && hunter.hungerFactor() == 1.0, "Base EXP 10, hunger 1.0");
        helper.assertTrue(StationTypeGameTests.unlock(helper, board, 0, Items.COMPASS), "The compass is taken");
        List<Job> unlocked = StationTypesTabData.of(helper.getLevel(), board).unlocked();
        helper.assertTrue(unlocked.equals(List.of(ModJobs.ADVENTURER.get(), hunter)), "The compass unlocks it: " + unlocked);
        helper.succeed();
    }

    /**
     * Stronghold and Trial Chambers (Lv 60) and Ancient City (Lv 80) take three days with 3 rolls of the structure's chest
     * loot, and only a board with the compass offers them.
     */
    private static void missions(GameTestHelper helper) {
        Map<Identifier, Mission> missions = Missions.all(helper.getLevel().registryAccess());
        assertMission(helper, missions, new Expected("stronghold", 60, List.of(BuiltInLootTables.STRONGHOLD_CORRIDOR,
                BuiltInLootTables.STRONGHOLD_CROSSING, BuiltInLootTables.STRONGHOLD_LIBRARY)));
        assertMission(helper, missions, new Expected("trial_chambers", 60, List.of(BuiltInLootTables.TRIAL_CHAMBERS_REWARD)));
        assertMission(helper, missions, new Expected("ancient_city", 80, List.of(BuiltInLootTables.ANCIENT_CITY)));

        SettlementData data = new SettlementData();
        BlockPos board = new BlockPos(0, 64, 0);
        TestSettlements.place(data, board, ModJobs.ADVENTURER.get(), 5);
        List<MissionOffer.Entry> locked = MissionOffers.refresh(data, board, 1L, missions, RandomSource.create(2L));
        helper.assertTrue(hunterMissions(locked, missions) == 0, "None without the compass: " + locked);
        TestAssignments.setStationType(data, board, 1, Items.COMPASS);
        List<MissionOffer.Entry> unlocked = MissionOffers.refresh(data, board, 2L, missions, RandomSource.create(2L));
        helper.assertTrue(hunterMissions(unlocked, missions) == 5, "As many as the board level: " + unlocked);
        helper.succeed();
    }

    private static long hunterMissions(List<MissionOffer.Entry> offer, Map<Identifier, Mission> missions) {
        return offer.stream().filter(entry -> missions.get(entry.mission()).jobs().contains(treasureHunter())).count();
    }

    /** What a Treasure Hunter mission is expected to be. */
    private record Expected(String name, int level, List<ResourceKey<LootTable>> loot) {
    }

    private static void assertMission(GameTestHelper helper, Map<Identifier, Mission> missions, Expected expected) {
        String name = expected.name();
        Mission mission = missions.get(CivMod.id(name));
        helper.assertTrue(mission != null, "Mission " + name + " missing: " + missions.keySet());
        helper.assertTrue(mission.jobs().equals(List.of(treasureHunter())), name + ": Treasure Hunter only");
        helper.assertTrue(mission.recommendedLevel() == expected.level() && mission.days() == 3 && mission.rolls() == 3,
                name + ": level " + mission.recommendedLevel() + ", days " + mission.days() + ", rolls " + mission.rolls());
        helper.assertTrue(mission.weight() == 10 && mission.maxPerOffer() == 3, name + ": weight " + mission.weight() + ", max " + mission.maxPerOffer());
        helper.assertTrue(mission.lootTables().equals(expected.loot()), name + " loot: " + mission.lootTables());
    }

    /** A Treasure Hunter of level 60 leaves on a level-60 mission and returns three days later with its chest loot. */
    private static void expedition(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job hunter = treasureHunter();
        Settler settler = MissionRunGameTests.missionSettler(helper, hunter, "Hunter", mission -> mission.recommendedLevel() == 60);
        // The mission needs skill 60, the cap of a level-3 board.
        helper.getBlockEntity(MissionRunGameTests.BOARD, JobBlockEntity.class).setJobLevel(3);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        SettlementManager.setLevel(SettlementData.get(level), board, 3, SettlementManager.Listener.NONE);
        settler.getSkills().set(hunter, new SettlerSkills.Skill(60, 0));
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.SUCCESS);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            long today = Math.floorDiv(level.getOverworldClockTime(), 24000L);
            helper.assertTrue(trip.returnTime() == MissionRules.returnTime(today, 3), "Three days: " + trip);
            helper.assertTrue(settler.getWork().returnFromMission(level, trip.returnTime()), "Back at the return time");
            helper.assertTrue(settler.getWork().buffer(board).count() > 0, "Returns with loot");
        });
    }
}
