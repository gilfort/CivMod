package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.WorkSave;
import com.gilfort.civmod.menu.MissionsTabData;
import com.gilfort.civmod.mission.EquipmentRules;
import com.gilfort.civmod.mission.MissionOdds;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for the provisions a settler takes on a mission (vault {@code Systems/Mission Jobs.md}). */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MissionProvisionsGameTests {

    private static final BlockPos PANTRY = new BlockPos(6, 1, 1);

    private MissionProvisionsGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "mission_provisions_odds", MissionProvisionsGameTests::odds);
            TestFunctions.register(helper, "mission_provisions_full", MissionProvisionsGameTests::fullRation);
            TestFunctions.register(helper, "mission_provisions_partial", MissionProvisionsGameTests::partialRation);
            TestFunctions.register(helper, "mission_provisions_success", MissionProvisionsGameTests::success);
            TestFunctions.register(helper, "mission_provisions_catch_up", MissionProvisionsGameTests::catchUp);
            TestFunctions.register(helper, "mission_provisions_no_food", MissionProvisionsGameTests::noFood);
            TestFunctions.register(helper, "mission_provisions_board", MissionProvisionsGameTests::board);
        });
    }

    /** The bonus is added to success, past its cap up to 100 %; death only takes what is left. */
    private static void odds(GameTestHelper helper) {
        MissionRules.Chances some = MissionOdds.NONE.withSuccessBonus(0.10).apply(new MissionRules.Chances(0.75, 0.03));
        helper.assertTrue(MissionRunGameTests.near(some.success(), 0.85) && MissionRunGameTests.near(some.death(), 0.03), "+10 points: " + some);
        MissionRules.Chances sure = MissionOdds.NONE.withSuccessBonus(0.10).apply(new MissionRules.Chances(0.95, 0.01));
        helper.assertTrue(MissionRunGameTests.near(sure.success(), 1.0) && sure.death() == 0.0, "Capped at 100 %, no death: " + sure);
        MissionRules.Chances squeezed = MissionOdds.NONE.withSuccessBonus(0.10).apply(new MissionRules.Chances(0.80, 0.15));
        helper.assertTrue(MissionRunGameTests.near(squeezed.success(), 0.90) && MissionRunGameTests.near(squeezed.death(), 0.10), "Death takes the rest: " + squeezed);
        helper.succeed();
    }

    /** A settler on a mission of two days, with nothing in its pockets. */
    private static Settler twoDays(GameTestHelper helper) {
        Settler settler = MissionRunGameTests.missionSettler(helper, ModJobs.ADVENTURER.get(), "Adventurer",
                mission -> mission.days() == 2 && mission.recommendedLevel() <= MissionRunGameTests.SKILL);
        for (int i = Settler.POCKETS_START; i < Settler.POCKETS_START + Settler.POCKETS_SIZE; i++) {
            settler.getInventory().setItem(i, ItemStack.EMPTY);
        }
        return settler;
    }

    private static int count(Settler settler, Container pantry, ItemStack item) {
        return settler.getInventory().countItem(item.getItem()) + pantry.countItem(item.getItem());
    }

    /** One food per mission day, from the pockets first, then from the Pantry; all of it gives the full bonus. */
    private static void fullRation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = twoDays(helper);
        TestSettlements.setBlock(helper, PANTRY, ModBlocks.PANTRY_BLOCK.get());
        Container pantry = (Container) level.getBlockEntity(helper.absolutePos(PANTRY));
        // A steak is a meal, so the settler fetches nothing on its own before it leaves.
        settler.getInventory().setItem(Settler.POCKETS_START + 2, new ItemStack(Items.COOKED_BEEF));
        pantry.setItem(0, new ItemStack(Items.BREAD, 5));
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(count(settler, pantry, new ItemStack(Items.COOKED_BEEF)) == 0, "The pocket food went first");
            helper.assertTrue(count(settler, pantry, new ItemStack(Items.BREAD)) == 4, "One bread from the Pantry: "
                    + count(settler, pantry, new ItemStack(Items.BREAD)));
            helper.assertTrue(MissionRunGameTests.near(trip.successBonus(), 0.10), "Full bonus: " + trip.successBonus());
        });
    }

    /** Half the food gives half the bonus, and the settler leaves anyway; a bowl stays with it. */
    private static void partialRation(GameTestHelper helper) {
        Settler settler = twoDays(helper);
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.MUSHROOM_STEW));
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(MissionRunGameTests.near(trip.successBonus(), 0.05), "Half the bonus: " + trip.successBonus());
            helper.assertTrue(settler.getInventory().countItem(Items.MUSHROOM_STEW) == 0, "The stew is used up");
            helper.assertTrue(settler.getInventory().countItem(Items.BOWL) == 1, "Its bowl is kept");
        });
    }

    /** The bonus taken at departure counts for the roll at the return, and survives saving. */
    private static void success(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = MissionRunGameTests.adventurer(helper);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            // A bonus of 100 points leaves no other outcome than success.
            var ops = level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
            var saved = WorkSave.BuffersSnapshot.CODEC.encodeStart(ops, new WorkSave.BuffersSnapshot(List.of(), List.of(), List.of(),
                    WorkSave.CatchUpState.NONE, Optional.of(trip.withSuccessBonus(1.0)))).getOrThrow();
            settler.getWork().restore(WorkSave.BuffersSnapshot.CODEC.parse(ops, saved).getOrThrow());
            helper.assertTrue(settler.getWork().missionTrip().orElseThrow().successBonus() == 1.0, "Bonus saved");
            int expBefore = settler.getSkills().get(ModJobs.ADVENTURER.get()).exp();
            int levelBefore = settler.getSkills().get(ModJobs.ADVENTURER.get()).level();
            helper.assertTrue(settler.getWork().returnFromMission(level, trip.returnTime()), "Back at the return time");
            helper.assertFalse(settler.isRemoved() || settler.getWork().buffer(trip.board()).isEmpty(), "A success with loot");
            helper.assertTrue(Missions.get(level.registryAccess(), trip.mission()).isPresent()
                    && (settler.getSkills().get(ModJobs.ADVENTURER.get()).exp() != expBefore
                            || settler.getSkills().get(ModJobs.ADVENTURER.get()).level() != levelBefore), "EXP gained");
        });
    }

    /** A return caught up later rolls with the bonus taken at departure. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = MissionRunGameTests.adventurer(helper);
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF));
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            helper.assertTrue(MissionRunGameTests.near(trip.successBonus(), 0.10), "Taken at departure: " + trip.successBonus());
            // A bonus of 100 points leaves no other outcome than success.
            settler.getWork().restore(new WorkSave.BuffersSnapshot(List.of(), List.of(), List.of(), WorkSave.CatchUpState.NONE,
                    Optional.of(trip.withSuccessBonus(1.0))));
            settler.getWork().setCatchUp(level.getOverworldClockTime(), trip.returnTime() + 1000);
            CatchUp.runNow(level, List.of(settler));
            helper.assertFalse(settler.isRemoved() || settler.getWork().isAway(), "Back");
            Container board = (Container) level.getBlockEntity(helper.absolutePos(MissionRunGameTests.BOARD));
            helper.assertFalse(board.isEmpty() && settler.getWork().buffer(trip.board()).isEmpty(), "A success with loot");
        });
    }

    /** With no food to take, there is no bonus to show. */
    private static void noFood(GameTestHelper helper) {
        EquipmentRules none = EquipmentRules.merge(List.of(JsonParser.parseString("{\"food_per_day\": 0}")));
        helper.assertTrue(none.offeredProvisionBonus() == 0.0, "No food, no bonus: " + none);
        helper.assertTrue(MissionRunGameTests.near(EquipmentRules.FALLBACK.offeredProvisionBonus(), 0.10), "With food: +10");
        helper.succeed();
    }

    /** The Missions tab tells the client what full provisions add; the chances it shows leave them out. */
    private static void board(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = MissionRunGameTests.adventurer(helper);
        MissionsTabData tab = MissionsTabData.of(level, helper.absolutePos(MissionRunGameTests.BOARD));
        helper.assertTrue(MissionRunGameTests.near(tab.provisionBonus(), EquipmentRules.FALLBACK.provisionBonus()) && MissionRunGameTests.near(tab.provisionBonus(), 0.10),
                "Up to +10: " + tab.provisionBonus());
        helper.assertTrue(tab.settlers().getFirst().odds().successBonus() == 0.0, "Shown without provisions");
        settler.discard();
        helper.succeed();
    }
}
