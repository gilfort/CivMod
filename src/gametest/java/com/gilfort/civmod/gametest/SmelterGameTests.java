package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.Fatigue;
import com.gilfort.civmod.job.JobBalancing;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.WorkPlaceLock;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Pattern;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.StockRule;
import com.gilfort.civmod.menu.FuelTab;
import com.gilfort.civmod.menu.FuelTabData;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.StationTypesTab;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Bonuses;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Fuels;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.OccupiedPlaces;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.StockRules;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Smelter (#110, vault {@code Jobs/Smelter.md}, {@code Systems/Producing Jobs.md}): a Producing Base
 * Job smelting requested items at real furnaces, several in parallel, burning fuel from a priority list and keeping the
 * Remaining Heat of each furnace for its next charge.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SmelterGameTests {

    /** Where the Smelter JobBlock stands. */
    static final BlockPos BLOCK = new BlockPos(1, 1, 5);
    /** Where its first furnace stands. */
    static final BlockPos FURNACE = new BlockPos(3, 1, 5);

    private SmelterGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "smelter_fills_request", SmelterGameTests::fillsRequest);
            register(helper, "smelter_remaining_heat", SmelterGameTests::remainingHeat);
            register(helper, "smelter_missing_fuel", SmelterGameTests::missingFuel);
            register(helper, "smelter_missing_single_fuel", SmelterGameTests::missingSingleFuel);
            register(helper, "smelter_missing_fuel_empty_list", SmelterGameTests::missingFuelEmptyList);
            register(helper, "smelter_restore_releases_occupation", SmelterGameTests::restoreReleasesOccupation);
            register(helper, "smelter_occupied_places_pruned", SmelterGameTests::occupiedPlacesPruned);
            register(helper, "smelter_fuel_priority", SmelterGameTests::fuelPriority);
            register(helper, "smelter_parallel_furnaces", SmelterGameTests::parallelFurnaces);
            register(helper, "smelter_player_furnace", SmelterGameTests::playerFurnace);
            register(helper, "smelter_broken_furnace", SmelterGameTests::brokenFurnace);
            register(helper, "smelter_speed_and_exp", SmelterGameTests::speedAndExp);
            register(helper, "smelter_two_smelters", SmelterGameTests::twoSmelters);
            register(helper, "smelter_live_lit_furnaces", SmelterGameTests::liveLitFurnaces);
            register(helper, "smelter_live_charge_rate", SmelterGameTests::liveChargeRate);
            register(helper, "smelter_fuel_tab", SmelterGameTests::fuelTab);
            register(helper, "smelter_catch_up_blessing_averaged", h -> blessedCatchUp(h, true));
            register(helper, "smelter_catch_up_no_blessing", h -> blessedCatchUp(h, false));
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /**
     * Catch-up weighs a blessing by the part of the simulated work time it covers, not by the clock of now: a blessing over
     * the first half of a span that ended long ago speeds the smelting up by 10 %. At level 1 an ingot takes 314 work ticks,
     * 285 with the averaged blessing; 290 work ticks only finish one with it.
     *
     * @param blessed whether the blessing covers the first half of the span (the control run has none)
     */
    private static void blessedCatchUp(GameTestHelper helper, boolean blessed) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 1), new ItemStack(Items.COAL, 1)));
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 1, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        double workTicks = 290.0;
        long dayStart = (Math.floorDiv(level.getOverworldClockTime(), 24000L) - 1) * 24000L;
        long span = (long) Math.ceil(workTicks / (Fatigue.expectedWorkShare() * CivModConfig.CATCH_UP_MULTIPLIER.get()));
        if (blessed) {
            setup.data().setBonuses(setup.settlement(), Bonuses.NONE.start(Bonuses.Kind.WORK_SPEED, dayStart, dayStart + 2000L + span / 2));
        }
        catchUpWork(level, settler, 0L, workTicks);

        int ingots = count(level, setup.clerk(), Items.IRON_INGOT);
        helper.assertTrue(ingots == (blessed ? 1 : 0), (blessed ? "Averaged blessing: " : "No blessing: ") + ingots + " ingot(s) from 290 work ticks");
        setup.data().setBonuses(setup.settlement(), Bonuses.NONE);
        cleanUp(setup, settler);
        helper.succeed();
    }

    /** The Smelter. */
    static Job smelter() {
        return ModJobs.SMELTER.get();
    }

    /**
     * A Clerk's Min rule on 4 iron ingots is fulfilled from raw iron at a furnace; one coal is fetched for the 4 items,
     * the other coal stays in the Clerk's storage.
     */
    private static void fillsRequest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 4), new ItemStack(Items.COAL, 3)));
        helper.assertTrue(StockRules.setRule(setup.data(), setup.clerk(), StockRule.minimum(0, ItemKey.of(Items.IRON_INGOT), 4, 0)), "Rule set");
        StockRules.check(level, setup.clerk(), ClerkGameTests.MORNING);
        Settler settler = worker(helper, setup);
        CraftspersonGameTests.catchUp(level, settler, 6000L);

        helper.assertTrue(count(level, setup.clerk(), Items.IRON_INGOT) == 4, "4 iron ingots delivered: " + count(level, setup.clerk(), Items.IRON_INGOT)
                + ", status " + settler.getWork().status(setup.block()) + ", buffer " + settler.getWork().buffer(setup.block()).stacks());
        helper.assertTrue(count(level, setup.clerk(), Items.RAW_IRON) == 0, "The raw iron was smelted");
        helper.assertTrue(count(level, setup.clerk(), Items.COAL) == 2, "One coal burned for 4 items: " + count(level, setup.clerk(), Items.COAL));
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * Remaining Heat: 8 single-item charges at one furnace burn one coal; the furnace keeps the heat between the
     * charges, the second coal stays in stock.
     */
    private static void remainingHeat(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 8), new ItemStack(Items.COAL, 2)));
        for (int i = 0; i < 8; i++) {
            Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 1, Optional.of(setup.clerk()), Optional.empty());
        }
        Settler settler = worker(helper, setup);
        CraftspersonGameTests.catchUp(level, settler, 12000L);

        helper.assertTrue(count(level, setup.clerk(), Items.IRON_INGOT) == 8, "8 iron ingots: " + count(level, setup.clerk(), Items.IRON_INGOT)
                + ", status " + settler.getWork().status(setup.block()));
        helper.assertTrue(count(level, setup.clerk(), Items.COAL) == 1, "One coal for 8 single-item charges: " + count(level, setup.clerk(), Items.COAL));
        helper.assertTrue(settler.getWork().buffer(setup.block()).stacks().stream().noneMatch(stack -> stack.is(Items.COAL)),
                "No coal left in the buffer: " + settler.getWork().buffer(setup.block()).stacks());
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * No listed fuel in stock with several fuels listed (coal, charcoal): nothing is smelted, job status and request
     * say "Missing: Fuel" (any of them will do).
     */
    private static void missingFuel(GameTestHelper helper) {
        assertMissingFuel(helper, setup -> { }, "Missing: Fuel", List.of(Request.Missing.ANY_FUEL));
    }

    /** Only coal listed and none in stock: job status and request name it ("Missing: 1× Coal"). */
    private static void missingSingleFuel(GameTestHelper helper) {
        assertMissingFuel(helper, setup -> helper.assertTrue(Fuels.clear(helper.getLevel(), setup.block(), 1), "Charcoal removed"),
                "Missing: 1× Coal", List.of(new Request.Missing(ItemKey.of(Items.COAL), 1)));
    }

    /** An empty fuel list: nothing can burn, job status and request say "Missing: Fuel" (the player lists a fuel). */
    private static void missingFuelEmptyList(GameTestHelper helper) {
        assertMissingFuel(helper, setup -> {
            helper.assertTrue(Fuels.clear(helper.getLevel(), setup.block(), 1), "Charcoal removed");
            helper.assertTrue(Fuels.clear(helper.getLevel(), setup.block(), 0), "Coal removed");
            helper.assertTrue(Fuels.of(helper.getLevel(), setup.block()).isEmpty(), "Empty list: " + Fuels.of(helper.getLevel(), setup.block()));
        }, "Missing: Fuel", List.of(Request.Missing.ANY_FUEL));
    }

    private static void assertMissingFuel(GameTestHelper helper, Consumer<Setup> fuelList, String status, List<Request.Missing> requestLine) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 4), new ItemStack(Items.OAK_LOG, 4)));
        fuelList.accept(setup);
        Request request = Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 2, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        CraftspersonGameTests.catchUp(level, settler, 3000L);

        helper.assertTrue(count(level, setup.clerk(), Items.IRON_INGOT) == 0 && count(level, setup.clerk(), Items.RAW_IRON) == 4,
                "Nothing smelted without fuel (oak logs are not listed)");
        String text = settler.getWork().statusText(setup.block()).getString();
        helper.assertTrue(settler.getWork().status(setup.block()) == JobStatus.MISSING_FUEL && text.equals(status), "Job status '" + status + "': " + text);
        List<Request.Missing> missing = Requests.get(setup.settlement(), request.id()).orElseThrow().missing();
        helper.assertTrue(missing.equals(requestLine), "Request line " + requestLine + ": " + missing);
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * Restoring the saved work state (e.g. a reload of the settler) drops the work place of the day until the next
     * decision: its furnace is no longer occupied by the settler meanwhile.
     */
    private static void restoreReleasesOccupation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 1), new ItemStack(Items.COAL, 1)));
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 1, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        catchUpWork(level, settler, 0L, 150.0);
        long day = DayClock.day(level) - 1;
        BlockPos furnace = helper.absolutePos(FURNACE);
        helper.assertTrue(OccupiedPlaces.occupant(setup.data(), furnace, day).isPresent(), "The furnace is occupied while smelting");

        settler.getWork().restore(settler.getWork().snapshot());
        helper.assertTrue(OccupiedPlaces.occupant(setup.data(), furnace, day).isEmpty(),
                "Restored: the occupation is released " + OccupiedPlaces.occupant(setup.data(), furnace, day));
        cleanUp(setup, settler);
        helper.succeed();
    }

    /** Occupations of days before yesterday are dropped with the next occupation: the map does not grow day by day. */
    private static void occupiedPlacesPruned(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of());
        long day = DayClock.day(level);
        BlockPos old = helper.absolutePos(new BlockPos(3, 1, 7));
        BlockPos yesterday = helper.absolutePos(new BlockPos(3, 1, 3));
        java.util.UUID settler = java.util.UUID.randomUUID();
        helper.assertTrue(OccupiedPlaces.occupy(setup.settlement(), old, settler, "Old", setup.block(), day - 5), "Occupied 5 days ago");
        helper.assertTrue(OccupiedPlaces.occupy(setup.settlement(), yesterday, settler, "Old", setup.block(), day - 1), "Occupied yesterday");
        helper.assertTrue(OccupiedPlaces.occupy(setup.settlement(), helper.absolutePos(FURNACE), java.util.UUID.randomUUID(), "New", setup.block(), day),
                "Occupied today");

        helper.assertTrue(OccupiedPlaces.occupant(setup.data(), old, day - 5).isEmpty(), "The occupation of 5 days ago is gone");
        helper.assertTrue(OccupiedPlaces.occupant(setup.data(), yesterday, day - 1).isPresent(), "Yesterday's stays (catch-up of the previous day)");
        OccupiedPlaces.releaseAll(setup.data(), settler);
        TestAssignments.unassign(setup.data(), setup.clerk());
        helper.succeed();
    }

    /**
     * The fuel list's order is the priority: with charcoal moved before coal (◀ on charcoal), charcoal is burnt and the
     * coal stays in stock.
     */
    private static void fuelPriority(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 4), new ItemStack(Items.COAL, 1), new ItemStack(Items.CHARCOAL, 1)));
        helper.assertTrue(Fuels.of(level, setup.block()).equals(List.of(Items.COAL, Items.CHARCOAL)), "Default: coal, then charcoal");
        helper.assertTrue(Fuels.move(level, setup.block(), 1, -1), "Charcoal moved left");
        helper.assertTrue(Fuels.of(level, setup.block()).equals(List.of(Items.CHARCOAL, Items.COAL)), "Charcoal first: " + Fuels.of(level, setup.block()));
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 4, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        CraftspersonGameTests.catchUp(level, settler, 3000L);

        helper.assertTrue(count(level, setup.clerk(), Items.IRON_INGOT) == 4, "4 ingots: " + count(level, setup.clerk(), Items.IRON_INGOT));
        helper.assertTrue(count(level, setup.clerk(), Items.CHARCOAL) == 0 && count(level, setup.clerk(), Items.COAL) == 1,
                "Charcoal burnt, coal kept: charcoal " + count(level, setup.clerk(), Items.CHARCOAL) + ", coal " + count(level, setup.clerk(), Items.COAL));
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * A level-3 JobBlock smelts at 3 furnaces in parallel ({@code parallel_stations} [1, 2, 3, 4, 5]): 6 ingots take the
     * time of 2 per furnace (one alone would make 3 in that time); each furnace burns its own coal, all three are
     * occupied by the Smelter.
     */
    private static void parallelFurnaces(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(JobBalancing.of(smelter()).parallelStations().equals(Optional.of(List.of(1, 2, 3, 4, 5))),
                "parallel_stations from the job file: " + JobBalancing.of(smelter()).parallelStations());
        helper.assertTrue(JobBalancing.of(CraftspersonGameTests.craftJob()).parallelStations().isEmpty()
                && CraftspersonGameTests.profile().parallelStations(5) == 1, "Other Producing Jobs: 1 station per level");
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 6), new ItemStack(Items.COAL, 4)));
        StationTypeGameTests.setLevel(helper, BLOCK, 3);
        helper.setBlock(new BlockPos(3, 1, 7), Blocks.FURNACE);
        helper.setBlock(new BlockPos(3, 1, 3), Blocks.FURNACE);
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 6, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        // Level 1: 314 ticks per item and furnace; 2 rounds of charges fit, 6 single charges would not.
        catchUpWork(level, settler, 0L, 800.0);

        helper.assertTrue(count(level, setup.clerk(), Items.IRON_INGOT) == 6, "6 ingots from 3 furnaces: " + count(level, setup.clerk(), Items.IRON_INGOT)
                + ", status " + settler.getWork().status(setup.block()));
        helper.assertTrue(count(level, setup.clerk(), Items.COAL) == 1, "One coal per furnace: " + count(level, setup.clerk(), Items.COAL));
        // The catch-up worked the previous day.
        long day = DayClock.day(level) - 1;
        for (BlockPos furnace : List.of(FURNACE, new BlockPos(3, 1, 7), new BlockPos(3, 1, 3))) {
            helper.assertTrue(OccupiedPlaces.occupant(setup.data(), helper.absolutePos(furnace), day).map(OccupiedPlaces.Occupation::settler)
                    .equals(Optional.of(settler.getUUID())), "Occupied by the Smelter: " + furnace);
        }
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * A furnace holding a player's items is never used: with only that furnace the Smelter has no work place; an empty
     * furnace placed next is used and the player's items stay untouched.
     */
    private static void playerFurnace(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 1), new ItemStack(Items.COAL, 1)));
        Container own = (Container) level.getBlockEntity(helper.absolutePos(FURNACE));
        own.setItem(0, new ItemStack(Items.COBBLESTONE, 5));
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 1, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        CraftspersonGameTests.catchUp(level, settler, 1000L);
        helper.assertTrue(settler.getWork().status(setup.block()) == JobStatus.NO_WORK_PLACE && count(level, setup.clerk(), Items.IRON_INGOT) == 0,
                "The player's furnace is no work place: " + settler.getWork().status(setup.block()));

        helper.setBlock(new BlockPos(3, 1, 3), Blocks.FURNACE);
        CraftspersonGameTests.catchUp(level, settler, 1000L);
        helper.assertTrue(count(level, setup.clerk(), Items.IRON_INGOT) == 1, "Smelted at the empty furnace: " + settler.getWork().status(setup.block()));
        helper.assertTrue(own.getItem(0).is(Items.COBBLESTONE) && own.getItem(0).getCount() == 5 && own.getItem(2).isEmpty(),
                "The player's furnace is untouched");
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * A furnace broken during a charge: the charge's inputs are back in the buffer, its Remaining Heat is lost; at a
     * new furnace the item needs a second coal.
     */
    private static void brokenFurnace(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 1), new ItemStack(Items.COAL, 2)));
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 1, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        long time = catchUpWork(level, settler, 0L, 150.0);
        helper.assertTrue(count(level, setup.clerk(), Items.COAL) == 1 && count(level, setup.clerk(), Items.RAW_IRON) == 0,
                "Charge running: one coal and the raw iron fetched");

        helper.setBlock(FURNACE, Blocks.AIR);
        helper.assertTrue(settler.getWork().buffer(setup.block()).counts().getOrDefault(ItemKey.of(Items.RAW_IRON), 0) == 1,
                "The charge's input is in the buffer: " + settler.getWork().buffer(setup.block()).stacks());
        helper.setBlock(new BlockPos(3, 1, 3), Blocks.FURNACE);
        catchUpWork(level, settler, time, 1000.0);
        helper.assertTrue(count(level, setup.clerk(), Items.IRON_INGOT) == 1, "The raw iron was still in the buffer and smelted at the new furnace: "
                + settler.getWork().status(setup.block()) + ", buffer " + settler.getWork().buffer(setup.block()).stacks());
        helper.assertTrue(count(level, setup.clerk(), Items.COAL) == 0, "The heat was lost with the furnace: a second coal");
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * Speed per furnace: level 1 needs 200 ÷ (2^(2.75 × (1 − 20) / 80) × 1.0) ≈ 314 ticks per iron ingot, so 2 are done
     * after 700 ticks; EXP 1 per item × JobBlock level 1.
     */
    private static void speedAndExp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 10), new ItemStack(Items.COAL, 2)));
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 10, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        catchUpWork(level, settler, 0L, 700.0);

        int made = settler.getWork().buffer(setup.block()).counts().getOrDefault(ItemKey.of(Items.IRON_INGOT), 0);
        helper.assertTrue(made == 2, "2 ingots after 700 ticks at level 1: " + made);
        int exp = settler.getSkills().get(smelter()).exp();
        helper.assertTrue(exp == 2, "EXP 1 per item: " + exp);
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * Two Smelters at one level-3 JobBlock (3 furnaces each wanted, 4 furnaces there) never share a furnace: each
     * furnace is occupied by one of them, both get furnaces and both smelt.
     */
    private static void twoSmelters(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.RAW_IRON, 12), new ItemStack(Items.COAL, 8)));
        StationTypeGameTests.setLevel(helper, BLOCK, 3);
        List<BlockPos> furnaces = List.of(FURNACE, new BlockPos(3, 1, 7), new BlockPos(3, 1, 3), new BlockPos(5, 1, 5));
        furnaces.forEach(furnace -> helper.setBlock(furnace, Blocks.FURNACE));
        for (int i = 0; i < 4; i++) {
            Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 3, Optional.of(setup.clerk()), Optional.empty());
        }
        Settler first = worker(helper, setup);
        Settler second = ClerkGameTests.settler(helper, new BlockPos(2, 1, 8), setup.data(), setup.settlement());
        second.setCustomName(Component.literal("Ole"));
        second.getFood().setMorningDay(Math.floorDiv(level.getOverworldClockTime(), 24000L));
        helper.assertTrue(TestAssignments.assign(setup.data(), setup.block(), second.getUUID(), "Ole", setup.settlement().id(), List.of(), smelter())
                == JobAssignments.AssignResult.OK, "Second Smelter assigned");
        second.addJob(new SettlerJob(smelter(), setup.block()));
        long dayStart = (Math.floorDiv(level.getOverworldClockTime(), 24000L) - 1) * 24000L;
        first.getWork().setCatchUp(dayStart + 2000L, dayStart + 4000L);
        second.getWork().setCatchUp(dayStart + 2000L, dayStart + 4000L);
        CatchUp.runNow(level, List.of(first, second));

        long day = DayClock.day(level) - 1;
        List<java.util.UUID> occupants = furnaces.stream().map(furnace -> OccupiedPlaces.occupant(setup.data(), helper.absolutePos(furnace), day)
                .map(OccupiedPlaces.Occupation::settler).orElse(null)).toList();
        helper.assertTrue(occupants.contains(first.getUUID()) && occupants.contains(second.getUUID()), "Each Smelter has its own furnaces: " + occupants);
        helper.assertTrue(first.getSkills().get(smelter()).exp() > 0 && second.getSkills().get(smelter()).exp() > 0, "Both smelted");
        helper.assertTrue(count(level, setup.clerk(), Items.IRON_INGOT) == 12, "12 ingots: " + count(level, setup.clerk(), Items.IRON_INGOT));
        TestAssignments.unassign(setup.data(), setup.block());
        second.discard();
        cleanUp(setup, first);
        helper.succeed();
    }

    /**
     * Live play at a level-2 JobBlock with two furnaces: while the charges run both furnaces show their lit state and a
     * player cannot open either ("In use by Ida"), also the one the Smelter does not stand at.
     */
    private static void liveLitFurnaces(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y < 4; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Setup setup = setup(helper, List.of());
        // The inputs lie in the linked chest of the working Clerk.
        Container slots = ClerkGameTests.store(level, setup.clerk());
        slots.setItem(0, new ItemStack(Items.RAW_IRON, 4));
        slots.setItem(1, new ItemStack(Items.COAL, 2));
        StationTypeGameTests.setLevel(helper, BLOCK, 2);
        BlockPos second = new BlockPos(3, 1, 3);
        helper.setBlock(second, Blocks.FURNACE);
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 4, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        settler.setNoAi(false);
        helper.succeedWhen(() -> {
            for (BlockPos furnace : List.of(FURNACE, second)) {
                helper.assertTrue(level.getBlockState(helper.absolutePos(furnace)).getValue(BlockStateProperties.LIT), "Lit: " + furnace
                        + ", status " + settler.getWork().status(setup.block()) + ", at " + helper.relativePos(settler.blockPosition()));
                helper.assertTrue(WorkPlaceLock.refusal(level, helper.absolutePos(furnace)).isPresent(), "In use: " + furnace);
            }
            cleanUp(setup, settler);
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    /**
     * Live play loses no work time between charges (vault {@code Systems/Performance.md}). At level 1 an ingot takes 314
     * work ticks, 31.4 with a 900 % work speed boost, so 255 ticks after the furnace is lit 8 ingots are done. A charge
     * that could only start at the next batch of work would take 40 ticks and leave 6.
     */
    private static void liveChargeRate(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y < 4; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Setup setup = setup(helper, List.of());
        Container slots = ClerkGameTests.store(level, setup.clerk());
        slots.setItem(0, new ItemStack(Items.RAW_IRON, 10));
        slots.setItem(1, new ItemStack(Items.COAL, 2));
        Requests.post(setup.data(), setup.settlement(), ItemKey.of(Items.IRON_INGOT), 10, Optional.of(setup.clerk()), Optional.empty());
        Settler settler = worker(helper, setup);
        long clock = level.getOverworldClockTime();
        settler.getWork().startSpeedBoost(900.0, clock - 1000L, clock + 24000L);
        settler.setNoAi(false);
        long[] litAt = {-1L};
        helper.onEachTick(() -> {
            if (litAt[0] < 0L) {
                if (level.getBlockState(helper.absolutePos(FURNACE)).getValue(BlockStateProperties.LIT)) {
                    litAt[0] = helper.getTick();
                }
            } else if (helper.getTick() == litAt[0] + 255L) {
                int made = settler.getWork().buffer(setup.block()).counts().getOrDefault(ItemKey.of(Items.IRON_INGOT), 0);
                helper.assertTrue(made == 8, "8 ingots 255 ticks after the furnace was lit: " + made + ", status "
                        + settler.getWork().status(setup.block()));
                cleanUp(setup, settler);
                forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                helper.succeed();
            }
        });
    }

    /**
     * The Fuel tab of the Smelter JobBlock (GUI data): coal and charcoal by default; an item set into the next empty
     * slot (Shift + right-click target); ◀ swaps it with its left neighbour; emptying a slot moves the following ones
     * up; only fuel items are taken. The Craftsperson's window has no Fuel tab.
     */
    private static void fuelTab(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = smelterBlock(helper, new BlockPos(1, 1, 1));
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
        JobBlockEntity entity = (JobBlockEntity) level.getBlockEntity(pos);
        JobBlockMenu menu = new JobBlockMenu(1, player.getInventory(), entity, JobBlockInfo.of(smelter(), 1));
        FuelTab tab = menu.tab(FuelTab.class).orElseThrow();
        helper.assertTrue(tab.shown() && menu.tab(StationTypesTab.class).map(StationTypesTab::shown).equals(Optional.of(true)),
                "Fuel tab and Station Types tab shown");
        FuelTabData data = FuelTabData.of(level, pos);
        helper.assertTrue(data.fuel().equals(List.of(Items.COAL, Items.CHARCOAL)) && data.nextEmptyGhostSlot() == 2, "Default list: " + data);

        tab.edit(FuelTabData.Op.SET, data.nextEmptyGhostSlot(), Items.BLAZE_ROD);
        tab.edit(FuelTabData.Op.SET, 3, Items.DIRT);
        helper.assertTrue(FuelTabData.of(level, pos).fuel().equals(List.of(Items.COAL, Items.CHARCOAL, Items.BLAZE_ROD)),
                "Blaze rod added, dirt is no fuel: " + FuelTabData.of(level, pos));
        tab.edit(FuelTabData.Op.LEFT, 2, Items.AIR);
        helper.assertTrue(FuelTabData.of(level, pos).fuel().equals(List.of(Items.COAL, Items.BLAZE_ROD, Items.CHARCOAL)),
                "◀ swaps with the left neighbour: " + FuelTabData.of(level, pos));
        tab.edit(FuelTabData.Op.RIGHT, 2, Items.AIR);
        helper.assertTrue(FuelTabData.of(level, pos).fuel().equals(List.of(Items.COAL, Items.BLAZE_ROD, Items.CHARCOAL)), "Nothing right of the last");
        tab.edit(FuelTabData.Op.CLEAR, 0, Items.AIR);
        helper.assertTrue(FuelTabData.of(level, pos).fuel().equals(List.of(Items.BLAZE_ROD, Items.CHARCOAL)),
                "Emptied: the following move up " + FuelTabData.of(level, pos));
        for (Item fuel : List.of(Items.COAL, Items.STICK, Items.OAK_PLANKS, Items.COAL_BLOCK, Items.BLAZE_ROD)) {
            tab.edit(FuelTabData.Op.SET, FuelTabData.of(level, pos).nextEmptyGhostSlot(), fuel);
        }
        helper.assertTrue(FuelTabData.of(level, pos).fuel().size() == Fuels.SLOTS && FuelTabData.of(level, pos).nextEmptyGhostSlot() == -1,
                "6 slots at most: " + FuelTabData.of(level, pos));

        BlockPos craft = CraftspersonGameTests.craftsperson(helper, new BlockPos(5, 1, 1));
        JobBlockMenu craftMenu = new JobBlockMenu(2, player.getInventory(), (JobBlockEntity) level.getBlockEntity(craft),
                JobBlockInfo.of(CraftspersonGameTests.craftJob(), 1));
        helper.assertTrue(craftMenu.tab(FuelTab.class).isEmpty(), "The Craftsperson burns no fuel: no Fuel tab");
        helper.succeed();
    }

    // ---------------------------------------------------------------- setup

    record Setup(BlockPos clerk, BlockPos block, SettlementData data, Settlement settlement) {
    }

    /** A working Clerk whose storage holds the items, a Smelter JobBlock with a furnace and an iron ingot pattern. */
    static Setup setup(GameTestHelper helper, List<ItemStack> stock) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(new BlockPos(4, 1, 1)));
        for (int i = 0; i < stock.size(); i++) {
            chest.setItem(i, stock.get(i).copy());
        }
        BlockPos block = smelterBlock(helper, BLOCK);
        helper.setBlock(FURNACE, Blocks.FURNACE);
        ironPattern(helper, block, 0);
        return new Setup(clerk, block, data, settlement);
    }

    /** Places a Smelter JobBlock. */
    static BlockPos smelterBlock(GameTestHelper helper, BlockPos relative) {
        TestSettlements.setBlock(helper, relative, ModBlocks.SMELTER_BLOCK.get());
        return helper.absolutePos(relative);
    }

    /** A checked pattern smelting raw iron into an iron ingot. */
    static void ironPattern(GameTestHelper helper, BlockPos block, int slot) {
        ResourceKey<net.minecraft.world.item.crafting.Recipe<?>> recipe = ResourceKey.create(Registries.RECIPE,
                Identifier.withDefaultNamespace("iron_ingot_from_smelting_raw_iron"));
        Pattern pattern = Patterns.transfer(helper.getLevel(), block, smelter(), slot, Optional.of(recipe), List.of(ItemKey.of(Items.RAW_IRON))).orElseThrow();
        helper.assertTrue(pattern.output().is(Items.IRON_INGOT) && (pattern.checked() || Patterns.toggleCheck(helper.getLevel(), block, smelter(), slot)),
                "Iron ingot pattern checked: " + pattern);
    }

    /** A settler working as Smelter at the setup's JobBlock. */
    static Settler worker(GameTestHelper helper, Setup setup) {
        Settler settler = ClerkGameTests.settler(helper, new BlockPos(2, 1, 7), setup.data(), setup.settlement());
        settler.setCustomName(Component.literal("Ida"));
        settler.getFood().setMorningDay(Math.floorDiv(helper.getLevel().getOverworldClockTime(), 24000L));
        helper.assertTrue(TestAssignments.assign(setup.data(), setup.block(), settler.getUUID(), "Ida", setup.settlement().id(), List.of(), smelter())
                == JobAssignments.AssignResult.OK, "Smelter assigned");
        settler.addJob(new SettlerJob(smelter(), setup.block()));
        return settler;
    }

    /**
     * Catches up the previous workday from a time of day for a span whose work time (the span × the average work share
     * × the catch-up multiplier) is the given ticks.
     *
     * @param from the time of day to start at, from 08:00 (every settler is up then)
     * @return the time of day the span ended at, for a following catch-up
     */
    static long catchUpWork(ServerLevel level, Settler settler, long from, double workTicks) {
        long dayStart = (Math.floorDiv(level.getOverworldClockTime(), 24000L) - 1) * 24000L;
        long start = Math.max(from, 2000L);
        long span = (long) Math.ceil(workTicks / (Fatigue.expectedWorkShare() * CivModConfig.CATCH_UP_MULTIPLIER.get()));
        settler.getWork().setCatchUp(dayStart + start, dayStart + start + span);
        CatchUp.runNow(level, List.of(settler));
        return start + span;
    }

    /** How many of an item the Clerk's storage holds. */
    static int count(ServerLevel level, BlockPos clerk, Item item) {
        return ClerkStorage.stock(level, clerk, true).count(stack -> stack.is(item));
    }

    static void cleanUp(Setup setup, Settler settler) {
        TestAssignments.unassign(setup.data(), setup.clerk());
        TestAssignments.unassign(setup.data(), setup.block());
        settler.discard();
    }
}
