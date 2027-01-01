package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.ObjIntConsumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.job.WorkSave;
import com.gilfort.civmod.menu.MissionsTabData;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.mission.MissionOffer;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Archaeologian (vault {@code Jobs/Archaeologian.md}): its unlock and missions, the brush it needs and
 * wears, and what it digs up.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ArchaeologianGameTests {

    private ArchaeologianGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "archaeologian_missions", ArchaeologianGameTests::missions);
            TestFunctions.register(helper, "archaeologian_unlock", ArchaeologianGameTests::unlock);
            TestFunctions.register(helper, "archaeologian_needs_brush", ArchaeologianGameTests::needsBrush);
            TestFunctions.register(helper, "archaeologian_orders_brush", ArchaeologianGameTests::ordersBrush);
            TestFunctions.register(helper, "archaeologian_loses_brush", ArchaeologianGameTests::losesBrush);
            TestFunctions.register(helper, "archaeologian_not_predicted", ArchaeologianGameTests::notPredicted);
            TestFunctions.register(helper, "archaeologian_finds", ArchaeologianGameTests::finds);
            TestFunctions.register(helper, "archaeologian_wear", ArchaeologianGameTests::wear);
            TestFunctions.register(helper, "archaeologian_wear_failed", ArchaeologianGameTests::wearFailed);
            TestFunctions.register(helper, "archaeologian_brush_breaks", ArchaeologianGameTests::brushBreaks);
        });
    }

    /** What an Archaeologian mission is expected to be. */
    private record Dig(String name, int level, int days, List<ResourceKey<LootTable>> loot) {
    }

    /** The five archaeology missions: 3 to 5 finds each from the vanilla archaeology loot. */
    private static void missions(GameTestHelper helper) {
        Map<Identifier, Mission> missions = Missions.all(helper.getLevel().registryAccess());
        ResourceKey<LootTable> common = BuiltInLootTables.TRAIL_RUINS_ARCHAEOLOGY_COMMON;
        List<Dig> digs = List.of(
                new Dig("desert_well", 10, 1, List.of(BuiltInLootTables.DESERT_WELL_ARCHAEOLOGY)),
                new Dig("warm_ocean_ruin", 20, 1, List.of(BuiltInLootTables.OCEAN_RUIN_WARM_ARCHAEOLOGY)),
                new Dig("cold_ocean_ruin", 20, 1, List.of(BuiltInLootTables.OCEAN_RUIN_COLD_ARCHAEOLOGY)),
                new Dig("desert_pyramid_dig", 35, 2, List.of(BuiltInLootTables.DESERT_PYRAMID_ARCHAEOLOGY)),
                // The common table three times, the rare one once.
                new Dig("trail_ruins", 50, 3, List.of(common, common, common, BuiltInLootTables.TRAIL_RUINS_ARCHAEOLOGY_RARE)));
        for (Dig dig : digs) {
            Mission mission = missions.get(CivMod.id(dig.name()));
            helper.assertTrue(mission != null, "Mission " + dig.name() + " missing: " + missions.keySet());
            helper.assertTrue(mission.jobs().equals(List.of(ModJobs.ARCHAEOLOGIAN.get())), dig.name() + ": Archaeologian only");
            helper.assertTrue(mission.recommendedLevel() == dig.level() && mission.days() == dig.days(),
                    dig.name() + ": level " + mission.recommendedLevel() + ", days " + mission.days());
            helper.assertTrue(mission.rolls() == 3 && mission.maxRolls() == 5, dig.name() + ": " + mission.rolls() + " to " + mission.maxRolls() + " finds");
            helper.assertTrue(mission.weight() == 10 && mission.maxPerOffer() == 3,
                    dig.name() + ": weight " + mission.weight() + ", max " + mission.maxPerOffer());
            helper.assertTrue(mission.lootTables().equals(dig.loot()), dig.name() + " loot: " + mission.lootTables());
        }
        helper.assertTrue(missions.values().stream().filter(mission -> mission.jobs().contains(ModJobs.ARCHAEOLOGIAN.get())).count() == digs.size(),
                "No other mission is for the Archaeologian");
        helper.succeed();
    }

    /** A brush in a Station Types slot unlocks the Archaeologian: the board then offers its missions. */
    private static void unlock(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        BlockPos board = new BlockPos(0, 64, 0);
        TestSettlements.place(data, board, ModJobs.ADVENTURER.get(), 2);
        Map<Identifier, Mission> pool = Missions.all(helper.getLevel().registryAccess());
        RandomSource random = RandomSource.create(3L);
        helper.assertTrue(digs(MissionOffers.refresh(data, board, 0L, pool, random), pool) == 0, "Without a brush no archaeology");
        TestAssignments.setStationType(data, board, 1, Items.BRUSH);
        List<MissionOffer.Entry> offer = MissionOffers.refresh(data, board, 1L, pool, random);
        Map<?, Integer> quotas = MissionRules.quotas(List.of(ModJobs.ADVENTURER.get(), ModJobs.ARCHAEOLOGIAN.get()), 2, 1);
        helper.assertTrue(digs(offer, pool) == quotas.get(ModJobs.ARCHAEOLOGIAN.get()), "A level-2 board offers 2 digs: " + offer);
        helper.succeed();
    }

    private static long digs(List<MissionOffer.Entry> offer, Map<Identifier, Mission> pool) {
        return offer.stream().filter(entry -> pool.get(entry.mission()).jobs().contains(ModJobs.ARCHAEOLOGIAN.get())).count();
    }

    /** Without a brush it takes no mission and says a tool is missing; a brush in the collect inventory is fetched. */
    private static void needsBrush(GameTestHelper helper) {
        // The settler walks, and the floor can reach past the chunks the test structure keeps ticking.
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = archaeologian(helper);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        settler.getWork().decideNow(helper.getLevel());
        // Well past the pick interval.
        helper.runAfterDelay(200, () -> {
            helper.assertTrue(settler.getWork().missionTrip().isEmpty(), "No mission without a brush: " + settler.getWork().missionTrip());
            helper.assertTrue(settler.getWork().status(board) == JobStatus.NO_TOOL, "Status: " + settler.getWork().status(board));
            BlockPos chest = new BlockPos(6, 1, 1);
            helper.setBlock(chest, Blocks.CHEST);
            JobAssignments.cyclePoint(SettlementData.get(helper.getLevel()), board, helper.absolutePos(chest), false, true);
            helper.getBlockEntity(chest, ChestBlockEntity.class).setItem(0, new ItemStack(Items.BRUSH));
            settler.getWork().tryAgain(board);
            settler.getWork().decideNow(helper.getLevel());
            helper.succeedWhen(() -> {
                helper.assertTrue(settler.getInventory().getItem(Settler.BELT_START).is(Items.BRUSH), "The brush is on the belt");
                helper.assertTrue(settler.getWork().missionTrip().filter(MissionTrip::departed).isPresent(), "It left");
                settler.discard();
                forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
            });
        });
    }

    /** The Home Clerk is asked for a brush; the request ends with the Job. */
    private static void ordersBrush(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = ToolSupplyGameTests.toolWorker(helper, new BlockPos(1, 1, 13), ModJobs.ARCHAEOLOGIAN.get(), 25, ItemStack.EMPTY);
        ToolSupplyGameTests.ask(helper, settler);
        helper.assertTrue(brushRequests(settlement, settler) == 1, "A brush is asked for: " + settlement.requests());
        settler.removeJob(ToolSupplyGameTests.jobBlock(settler));
        helper.assertTrue(brushRequests(settlement, settler) == 0, "No Job, no order: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, settler);
    }

    private static long brushRequests(Settlement settlement, Settler settler) {
        return ToolSupplyGameTests.requestsOf(settlement, settler).stream().filter(request -> request.item().is(Items.BRUSH)).count();
    }

    /** A brush gone between the pick and the departure: the mission goes back to the board, still marked. */
    private static void losesBrush(GameTestHelper helper) {
        Settler settler = archaeologian(helper);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        MissionOffer.Entry marked = MissionRunGameTests.offer(helper).stream().filter(MissionOffer.Entry::marked).findFirst().orElseThrow();
        int offered = MissionRunGameTests.offer(helper).size();
        SettlementData data = SettlementData.get(helper.getLevel());
        helper.assertTrue(MissionOffers.take(data, board, MissionRunGameTests.offer(helper).indexOf(marked), marked.mission()), "Taken");
        settler.getWork().restore(new WorkSave.BuffersSnapshot(List.of(), List.of(), List.of(), WorkSave.CatchUpState.NONE,
                Optional.of(new MissionTrip(board, marked.mission(), -1L))));
        settler.getWork().decideNow(helper.getLevel());
        helper.assertTrue(settler.getWork().missionTrip().isEmpty(), "Stays home: " + settler.getWork().missionTrip());
        helper.assertTrue(MissionRunGameTests.offer(helper).size() == offered
                && MissionRunGameTests.offer(helper).stream().anyMatch(entry -> entry.marked() && entry.mission().equals(marked.mission())),
                "The mission is back: " + MissionRunGameTests.offer(helper));
        settler.discard();
        helper.succeed();
    }

    /** The Missions tab names no settler without a brush as the one who would take a mission. */
    private static void notPredicted(GameTestHelper helper) {
        Settler settler = archaeologian(helper);
        helper.assertTrue(predicted(helper).isEmpty(), "Nobody without a brush");
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.BRUSH));
        helper.assertTrue(predicted(helper).isPresent(), "With a brush");
        settler.discard();
        helper.succeed();
    }

    private static OptionalInt predicted(GameTestHelper helper) {
        MissionsTabData tab = MissionsTabData.of(helper.getLevel(), helper.absolutePos(MissionRunGameTests.BOARD));
        List<MissionOffer.Entry> offer = tab.offer();
        int marked = offer.indexOf(offer.stream().filter(MissionOffer.Entry::marked).findFirst().orElseThrow());
        return MissionRules.picker(offer, Missions.all(helper.getLevel().registryAccess()), marked, tab.pickers());
    }

    /** A success draws between the mission's fewest and most finds, plus one per 20 levels above it. */
    private static void finds(GameTestHelper helper) {
        Mission mission = Missions.all(helper.getLevel().registryAccess()).get(CivMod.id("warm_ocean_ruin"));
        RandomSource random = RandomSource.create(7L);
        Set<Integer> even = new TreeSet<>();
        Set<Integer> above = new TreeSet<>();
        for (int i = 0; i < 200; i++) {
            even.add(MissionRules.rolls(mission, 39, random));
            above.add(MissionRules.rolls(mission, 40, random));
        }
        helper.assertTrue(even.equals(Set.of(3, 4, 5)), "At the mission's level: " + even);
        helper.assertTrue(above.equals(Set.of(4, 5, 6)), "20 levels above: " + above);
        helper.succeed();
    }

    /** The brush loses 1 durability per find. */
    private static void wear(GameTestHelper helper) {
        onReturn(helper, MissionRules.Outcome.SUCCESS, new ItemStack(Items.BRUSH), (settler, finds) -> {
            helper.assertTrue(finds >= 3 && finds <= 5, "3 to 5 finds: " + finds);
            ItemStack brush = settler.getInventory().getItem(Settler.BELT_START);
            helper.assertTrue(brush.getDamageValue() == finds, "Wear " + brush.getDamageValue() + " for " + finds + " finds");
        });
    }

    /** A failed mission brings no finds and costs the brush nothing. */
    private static void wearFailed(GameTestHelper helper) {
        onReturn(helper, MissionRules.Outcome.FAILED, new ItemStack(Items.BRUSH), (settler, finds) -> {
            ItemStack brush = settler.getInventory().getItem(Settler.BELT_START);
            helper.assertTrue(finds == 0 && brush.is(Items.BRUSH) && brush.getDamageValue() == 0, "Untouched: " + brush.getDamageValue());
        });
    }

    /** A brush that breaks partway still brings every find. */
    private static void brushBreaks(GameTestHelper helper) {
        ItemStack worn = new ItemStack(Items.BRUSH);
        worn.setDamageValue(worn.getMaxDamage() - 1);
        onReturn(helper, MissionRules.Outcome.SUCCESS, worn, (settler, finds) -> {
            helper.assertTrue(finds >= 3, "All finds: " + finds);
            helper.assertTrue(settler.getInventory().getItem(Settler.BELT_START).isEmpty(), "The brush broke");
        });
    }

    /** Sends an Archaeologian with the brush away and checks it at its return, given the number of items it brought. */
    private static void onReturn(GameTestHelper helper, MissionRules.Outcome outcome, ItemStack brush, ObjIntConsumer<Settler> check) {
        Settler settler = archaeologian(helper);
        settler.getWork().forceMissionOutcome(outcome);
        settler.getInventory().setItem(Settler.BELT_START, brush);
        MissionRunGameTests.onceAway(helper, settler, trip -> {
            settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime());
            check.accept(settler, settler.getWork().buffer(trip.board()).count());
        });
    }

    /** An Archaeologian on a level-2 board with a one-day dig marked, without a brush. */
    private static Settler archaeologian(GameTestHelper helper) {
        return MissionRunGameTests.missionSettler(helper, ModJobs.ARCHAEOLOGIAN.get(), "Archaeologian");
    }
}
