package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.menu.MissionsTabData;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for the Totem of Undying on a mission (vault {@code Systems/Mission Jobs.md}). */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MissionTotemGameTests {

    private static final Identifier SAVED = CivMod.id("totem_saved");

    private MissionTotemGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "mission_totem_rescue", MissionTotemGameTests::rescue);
            register(helper, "mission_totem_second_death", MissionTotemGameTests::secondDeath);
            register(helper, "mission_totem_catch_up", MissionTotemGameTests::catchUp);
            register(helper, "mission_totem_board", MissionTotemGameTests::board);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Runs {@code whileAway} once the settler has vanished on its mission. */
    private static void onceAway(GameTestHelper helper, Settler settler, Consumer<MissionTrip> whileAway) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0] || !settler.getWork().isAway()) {
                return;
            }
            done[0] = true;
            whileAway.accept(settler.getWork().missionTrip().orElseThrow());
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
            helper.succeed();
        });
    }

    private static long totems(Settler settler) {
        return settler.getInventory().getItems().stream().filter(stack -> stack.is(Items.TOTEM_OF_UNDYING)).mapToInt(ItemStack::getCount).sum();
    }

    private static long savedEntries(Settler settler) {
        return settler.getPast().chronicle().entries().stream().filter(entry -> entry.type().equals(SAVED)).count();
    }

    /** A death roll uses up the Totem from the pockets and the second roll decides; the diary tells of it. */
    private static void rescue(GameTestHelper helper) {
        Settler settler = MissionRunGameTests.adventurer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.DEATH, MissionRules.Outcome.SUCCESS);
        settler.getInventory().setItem(Settler.POCKETS_START + 3, new ItemStack(Items.TOTEM_OF_UNDYING));
        onceAway(helper, settler, trip -> {
            helper.assertTrue(settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime()), "Back at the return time");
            helper.assertFalse(settler.isRemoved(), "Saved by the Totem");
            helper.assertTrue(totems(settler) == 0, "Totem used up: " + totems(settler));
            helper.assertTrue(savedEntries(settler) == 1, "One diary entry: " + settler.getPast().chronicle().entries());
            helper.assertFalse(settler.getWork().buffer(trip.board()).isEmpty(), "The second roll was a success: loot");
        });
    }

    /** A Totem saves once: with a second death roll the settler is gone, whatever other Totem it carries. */
    private static void secondDeath(GameTestHelper helper) {
        Settler settler = MissionRunGameTests.adventurer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.DEATH);
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.TOTEM_OF_UNDYING));
        onceAway(helper, settler, trip -> {
            helper.assertTrue(settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime()), "The mission ends");
            helper.assertTrue(settler.isRemoved(), "The second death stands");
            // The offhand Totem went first; the one in the pockets was never used.
            helper.assertTrue(settler.getInventory().getItem(Settler.OFFHAND).isEmpty() && totems(settler) == 1,
                    "Totems left: " + totems(settler));
        });
    }

    /** A death caught up later is saved the same way, and the entry has the day the mission ended. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = MissionRunGameTests.adventurer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.DEATH, MissionRules.Outcome.FAILED);
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        onceAway(helper, settler, trip -> {
            long returnDay = DayClock.day(trip.returnTime());
            TestSettlements.foundedOn(SettlementData.get(level).settlementAt(helper.absolutePos(MissionRunGameTests.BOARD)).orElseThrow(),
                    returnDay - 5);
            settler.getPast().updateChronicle(chronicle -> chronicle.withFoundingDay(returnDay - 5));
            settler.getWork().setCatchUp(level.getOverworldClockTime(), trip.returnTime() + 1000);
            CatchUp.runNow(level, List.of(settler));
            helper.assertFalse(settler.isRemoved() || settler.getWork().isAway(), "Saved and back");
            helper.assertTrue(totems(settler) == 0, "Totem used up");
            List<DiaryEntry> saved = settler.getPast().chronicle().entries().stream().filter(entry -> entry.type().equals(SAVED)).toList();
            helper.assertTrue(saved.size() == 1 && saved.getFirst().settlementDay().equals(Optional.of(6L)),
                    "One entry, dated with the return: " + saved);
        });
    }

    /** The Missions tab tells which settler carries a Totem: offhand and pockets count, the tool belt does not. */
    private static void board(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = MissionRunGameTests.adventurer(helper);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        SimpleContainer inventory = settler.getInventory();
        inventory.setItem(Settler.BELT_START, new ItemStack(Items.TOTEM_OF_UNDYING));
        helper.assertFalse(shown(helper, level, board), "The tool belt does not count");
        inventory.setItem(Settler.POCKETS_START + Settler.POCKETS_SIZE - 1, new ItemStack(Items.TOTEM_OF_UNDYING));
        helper.assertTrue(shown(helper, level, board), "A Totem in the last pocket");
        inventory.setItem(Settler.POCKETS_START + Settler.POCKETS_SIZE - 1, ItemStack.EMPTY);
        inventory.setItem(Settler.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        helper.assertTrue(shown(helper, level, board), "A Totem in the offhand");
        settler.discard();
        helper.succeed();
    }

    private static boolean shown(GameTestHelper helper, ServerLevel level, BlockPos board) {
        List<MissionsTabData.MissionSettler> settlers = MissionsTabData.of(level, board).settlers();
        helper.assertTrue(settlers.size() == 1, "The Adventurer is listed: " + settlers);
        return settlers.getFirst().totem();
    }
}
