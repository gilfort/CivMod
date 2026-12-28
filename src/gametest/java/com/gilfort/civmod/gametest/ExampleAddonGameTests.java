package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.api.MissionProfile;
import com.gilfort.civmod.api.ProducingProfile;
import com.gilfort.civmod.api.ServiceProfile;
import com.gilfort.civmod.api.SimpleCollectionProfile;
import com.gilfort.civmod.api.TableOffer;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.item.ScrollOfAssignmentItem;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobBuffer;
import com.gilfort.civmod.enchanting.TableOffers;
import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Pattern;
import com.gilfort.civmod.logistics.StockRule;
import com.gilfort.civmod.menu.FoundTabData;
import com.gilfort.civmod.menu.JobBlockTabs;
import com.gilfort.civmod.menu.PatternsTabData;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.StockRules;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the example addon ({@code example-addon/}, mod id {@code civmod_example}), which the dev runs load next
 * to CivMod: its Jobs run through their category like built-in ones.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ExampleAddonGameTests {

    private static final Identifier SCOUT = Identifier.fromNamespaceAndPath("civmod_example", "scout");
    private static final Identifier SCOUTING_TRIP = Identifier.fromNamespaceAndPath("civmod_example", "scouting_trip");
    private static final Identifier SAND_DIGGER = Identifier.fromNamespaceAndPath("civmod_example", "sand_digger");
    private static final Identifier SAND_DIGGER_BLOCK = Identifier.fromNamespaceAndPath("civmod_example", "sand_digger_block");
    private static final Identifier BELL_RINGER = Identifier.fromNamespaceAndPath("civmod_example", "bell_ringer");
    private static final Identifier BELL_RINGER_BLOCK = Identifier.fromNamespaceAndPath("civmod_example", "bell_ringer_block");
    private static final Identifier SAND = Identifier.withDefaultNamespace("sand");
    private static final Identifier RED_SAND = Identifier.withDefaultNamespace("red_sand");
    private static final long DAY = 24000L;
    private static final Identifier STUDY_TABLE = Identifier.fromNamespaceAndPath("civmod_example", "study_table");
    private static final Identifier STONECUTTER = Identifier.fromNamespaceAndPath("civmod_example", "stonecutter");

    private static final Identifier LONG_RINGING = Identifier.fromNamespaceAndPath("civmod_example", "long_ringing");

    private ExampleAddonGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "example_scout_mission", ExampleAddonGameTests::scoutMission);
            register(helper, "example_sand_digger_produces", ExampleAddonGameTests::sandDiggerProduces);
            register(helper, "example_sand_digger_exclusion", ExampleAddonGameTests::sandDiggerExclusion);
            register(helper, "example_sand_digger_blocked", ExampleAddonGameTests::sandDiggerBlocked);
            register(helper, "example_stonecutter_request", ExampleAddonGameTests::stonecutterRequest);
            register(helper, "example_stonecutter_work_point", ExampleAddonGameTests::stonecutterWorkPoint);
            register(helper, "example_recipe_viewer_transfer", ExampleAddonGameTests::recipeViewerTransfer);
            register(helper, "example_stonecutter_innate", ExampleAddonGameTests::stonecutterInnate);
            register(helper, "example_bell_ringer_service", ExampleAddonGameTests::bellRingerService);
            register(helper, "example_improvement", ExampleAddonGameTests::improvement);
            register(helper, "example_study_table_offers", ExampleAddonGameTests::studyTableOffers);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /**
     * The Study Table of the example addon is a station of the Enchanter (block tag {@code civmod:stations/enchanter}) and the addon's
     * offer provider answers for it: three offers of 5, 10 and 15 levels. An enchanting table next to it gets the base mod's offers.
     */
    private static void studyTableOffers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Block studyTable = BuiltInRegistries.BLOCK.getValue(STUDY_TABLE);
        helper.assertTrue(studyTable != Blocks.AIR && studyTable.defaultBlockState().is(
                TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("civmod", "stations/enchanter"))), "A station of the Enchanter");
        helper.setBlock(new BlockPos(1, 1, 1), studyTable);
        helper.setBlock(new BlockPos(4, 1, 1), Blocks.ENCHANTING_TABLE);
        for (long seed = 0; seed < 6; seed++) {
            Optional<TableOffer> offer = TableOffers.topmost(level, helper.absolutePos(new BlockPos(1, 1, 1)), seed);
            helper.assertTrue(offer.isPresent() && offer.get().level() == 15 && offer.get().enchantments().size() == 1
                    && offer.get().enchantments().get(0).level() == 3, "The addon's top offer at the Study Table: " + offer);
            Optional<TableOffer> vanilla = TableOffers.topmost(level, helper.absolutePos(new BlockPos(4, 1, 1)), seed);
            helper.assertTrue(vanilla.isEmpty() || vanilla.get().level() <= 8, "The base mod's offer at an enchanting table without shelves: " + vanilla);
        }
        helper.succeed();
    }

    /**
     * The Scout is a Mission Specialization of the Adventurer with its own profile; it takes its datapack mission from a
     * board with a spyglass in its Station Types, leaves, returns with loot and delivers it to the board.
     */
    private static void scoutMission(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job scout = ModJobs.REGISTRY.getValue(SCOUT);
        helper.assertTrue(scout != null && scout.category() == JobCategory.MISSION && scout.parent().orElseThrow() == ModJobs.ADVENTURER.get(),
                "The Scout is a Mission Specialization of the Adventurer: " + scout);
        helper.assertTrue(scout.profile(MissionProfile.class).filter(profile -> profile != MissionProfile.NEUTRAL).isPresent(), "Own profile");
        helper.assertTrue(scout.unlockItem().equals(Optional.of(Items.SPYGLASS)), "Unlocked on the Mission Board by a spyglass");
        helper.assertTrue(scout.displayName().getString().equals("Scout"), "Lang key: " + scout.displayName().getString());
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = MissionRunGameTests.missionSettler(helper, scout, "Scout");
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.SUCCESS);
        BlockPos board = helper.absolutePos(MissionRunGameTests.BOARD);
        boolean[] returned = new boolean[1];
        helper.onEachTick(() -> {
            if (returned[0] || !settler.getWork().isAway()) {
                return;
            }
            MissionTrip trip = settler.getWork().missionTrip().orElseThrow();
            helper.assertTrue(trip.mission().equals(SCOUTING_TRIP), "Away on the addon's mission: " + trip);
            helper.assertTrue(settler.getWork().returnFromMission(level, trip.returnTime()), "Back at the return time");
            returned[0] = true;
            helper.assertTrue(settler.getWork().buffer(board).count() > 0, "Returned with loot");
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(returned[0], "The Scout should leave on its mission");
            JobBuffer buffer = settler.getWork().buffer(board);
            Container container = (Container) level.getBlockEntity(board);
            helper.assertTrue(buffer.isEmpty() && !container.isEmpty(), "The loot is delivered to the board inventory");
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    /**
     * Sets up a Sand Digger JobBlock at (1, 1, 1) on a stone floor and a settler with a stone shovel and plenty of food
     * working it. Placed as a block (not from an item), the JobBlock starts without its starter tool.
     *
     * @param sand the blocks laid in turn on the floor at x 4–7, z 4–7 (empty for none)
     * @return the settler (its job is the first one)
     */
    private static Settler sandDigger(GameTestHelper helper, List<Block> sand) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        BlockPos relative = new BlockPos(1, 1, 1);
        TestSettlements.setBlock(helper, relative, BuiltInRegistries.BLOCK.getValue(SAND_DIGGER_BLOCK));
        int index = 0;
        for (int x = 4; x < 8; x++) {
            for (int z = 4; z < 8; z++) {
                if (!sand.isEmpty()) {
                    helper.setBlock(new BlockPos(x, 1, z), sand.get(index++ % sand.size()));
                }
            }
        }
        BlockPos jobBlock = helper.absolutePos(relative);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(jobBlock).orElseThrow();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 1, 2)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setCustomName(Component.literal("Digger"));
        level.addFreshEntity(settler);
        settler.joinSettlement(data, settlement);
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_SHOVEL));
        // Plenty of food: hunger must not limit the test.
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
        helper.assertTrue(SettlementWorld.assign(level, jobBlock, settler, job(SAND_DIGGER)) == JobAssignments.AssignResult.OK,
                "Sand Digger assigned");
        return settler;
    }

    private static Job job(Identifier id) {
        return ModJobs.REGISTRY.getValue(id);
    }

    private static int count(Container container, Item item) {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (container.getItem(i).is(item)) {
                total += container.getItem(i).getCount();
            }
        }
        return total;
    }

    private static void cleanUp(ServerLevel level, Settler settler, List<long[]> forced) {
        settler.discard();
        forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
    }

    /**
     * The Sand Digger is a Resource Collection Job built with the {@link SimpleCollectionProfile} builder, with its own
     * JobBlock (Found tab), lang key and settlers file. It scans the sand around its JobBlock and digs it live without
     * touching the world; a caught-up day delivers sand into its drop-off (the JobBlock inventory).
     */
    private static void sandDiggerProduces(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job digger = job(SAND_DIGGER);
        helper.assertTrue(digger != null && digger.category() == JobCategory.RESOURCE_COLLECTION
                && digger.profile(SimpleCollectionProfile.class).isPresent(), "The Sand Digger is a builder Resource Collection Job: " + digger);
        helper.assertTrue(digger.displayName().getString().equals("Sand Digger"), "Lang key: " + digger.displayName().getString());
        helper.assertValueEqual(JobBlockTabGameTests.keys(JobBlockTabs.of(digger)), List.of("civmod.gui.job_block.tab.workers", "civmod.gui.job_block.tab.storage",
                "civmod.gui.job_block.tab.found"), "Workers, Storage, Found");
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = sandDigger(helper, List.of(Blocks.SAND));
        BlockPos jobBlock = settler.getJobs().get(0).jobBlock();
        BlockPos sand = helper.absolutePos(new BlockPos(5, 1, 5));
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().buffer(jobBlock).stacks().stream().anyMatch(stack -> stack.is(Items.SAND)),
                        "No sand dug yet (status " + settler.getWork().status(jobBlock) + ")"))
                .thenExecute(() -> {
                    helper.assertTrue(level.getBlockState(sand).is(Blocks.SAND), "The sand is never dug away");
                    helper.assertTrue(FoundTabData.of(level, jobBlock).entry(SAND).isPresent(), "Found tab lists sand: " + FoundTabData.of(level, jobBlock));
                    Container container = (Container) level.getBlockEntity(jobBlock);
                    long clock = level.getOverworldClockTime();
                    settler.getWork().setCatchUp(clock - DAY, clock);
                    CatchUp.runNow(level, List.of(settler));
                    helper.assertTrue(count(container, Items.SAND) >= 20, "Sand expected in the drop-off after a caught-up day: "
                            + count(container, Items.SAND));
                    cleanUp(level, settler, forced);
                })
                .thenSucceed();
    }

    /** Exclusions work for builder Jobs: with red sand excluded the Found tab marks it and a caught-up day yields only sand. */
    private static void sandDiggerExclusion(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = sandDigger(helper, List.of(Blocks.SAND, Blocks.RED_SAND));
        BlockPos jobBlock = settler.getJobs().get(0).jobBlock();
        SettlementWorld.toggleExcluded(level, jobBlock, settler.getJobs().get(0).jobType(), RED_SAND);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(FoundTabData.of(level, jobBlock).entry(RED_SAND).filter(FoundTabData.Entry::excluded).isPresent(),
                        "Red sand not listed as excluded: " + FoundTabData.of(level, jobBlock)))
                .thenExecute(() -> {
                    Container container = (Container) level.getBlockEntity(jobBlock);
                    long clock = level.getOverworldClockTime();
                    settler.getWork().setCatchUp(clock - DAY, clock);
                    CatchUp.runNow(level, List.of(settler));
                    int red = count(container, Items.RED_SAND) + settler.getWork().buffer(jobBlock).stacks().stream()
                            .filter(stack -> stack.is(Items.RED_SAND)).mapToInt(ItemStack::getCount).sum();
                    helper.assertTrue(red == 0, "Excluded red sand produced: " + red);
                    helper.assertTrue(count(container, Items.SAND) >= 20, "Sand expected: " + count(container, Items.SAND));
                    cleanUp(level, settler, forced);
                })
                .thenSucceed();
    }

    /**
     * Without sand in reach the Sand Digger pauses with the status "Blocked" and its profile's reason: the reason is the
     * status text, and the problem bubble shows the reason's icon.
     */
    private static void sandDiggerBlocked(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = sandDigger(helper, List.of());
        BlockPos jobBlock = settler.getJobs().get(0).jobBlock();
        settler.getFood().setMorningDay(Math.floorDiv(level.getOverworldClockTime(), DAY));
        settler.getWork().decideNow(level);
        helper.assertTrue(settler.getWork().status(jobBlock) == JobStatus.BLOCKED, "Blocked: " + settler.getWork().status(jobBlock));
        helper.assertTrue(JobStatus.BLOCKED.isBlocked(), "The settler works its next priority meanwhile");
        helper.assertTrue(settler.getWork().statusText(jobBlock).getString().equals("No sand in reach"),
                "The profile's reason: " + settler.getWork().statusText(jobBlock).getString());
        helper.assertTrue(settler.getWork().recentThoughts().contains(new ThoughtBubble.Show(settler.getId(), ThoughtBubble.BLOCKED, Items.SAND, true)),
                "Problem bubble with the reason's icon: " + settler.getWork().recentThoughts());
        cleanUp(level, settler, forced);
        helper.succeed();
    }

    /**
     * The Stonecutter is a Producing Specialization of the Craftsperson with its own profile and job factor 1.2: a
     * stonecutter put into the Station Types slot of a level-2 Craftsperson JobBlock unlocks it there, its own library
     * follows {@code stonecutting} recipes, and it fills a Clerk request for stone bricks from stone at a stonecutter.
     */
    private static void stonecutterRequest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job stonecutter = ModJobs.REGISTRY.getValue(STONECUTTER);
        helper.assertTrue(stonecutter != null && stonecutter.category() == JobCategory.PRODUCING
                && stonecutter.parent().orElseThrow() == ModJobs.CRAFTSPERSON.get(), "A Producing Specialization of the Craftsperson: " + stonecutter);
        helper.assertTrue(stonecutter.unlockItem().equals(Optional.of(Items.STONECUTTER)) && stonecutter.jobFactor() == 1.2,
                "Unlocked by a stonecutter, job factor 1.2: " + stonecutter.jobFactor());
        helper.assertTrue(stonecutter.profile(ProducingProfile.class).orElseThrow().recipeTypes().equals(List.of(RecipeType.STONECUTTING)),
                "Stonecutting recipes");

        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(new BlockPos(4, 1, 1)));
        chest.setItem(0, new ItemStack(Items.STONE, 4));
        helper.assertTrue(StockRules.setRule(data, clerk, StockRule.minimum(0, ItemKey.of(Items.STONE_BRICKS), 4, 0)), "Rule set");
        StockRules.check(level, clerk, ClerkGameTests.MORNING);

        BlockPos craft = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        StationTypeGameTests.setLevel(helper, new BlockPos(1, 1, 5), 2);
        helper.assertTrue(StationTypeGameTests.unlock(helper, craft, 1, Items.STONECUTTER), "Unlocked through the Station Types slot");
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.STONECUTTER);
        helper.assertTrue(stonecutter.isValidWorkPlace(level, helper.absolutePos(new BlockPos(3, 1, 5))), "A stonecutter is its station");
        Settler settler = ClerkGameTests.settler(helper, new BlockPos(2, 1, 7), data, settlement);
        settler.setCustomName(Component.literal("Stella"));
        settler.getFood().setMorningDay(Math.floorDiv(level.getOverworldClockTime(), 24000L));
        helper.assertTrue(TestAssignments.assign(data, craft, settler.getUUID(), "Stella", settlement.id(), List.of(), stonecutter)
                == JobAssignments.AssignResult.OK, "Stonecutter assigned");
        settler.addJob(new SettlerJob(stonecutter, craft));

        // Slot 0 holds the Stonecutter's innate recipe (cobblestone → mossy cobblestone).
        Pattern bricks = Patterns.setOutput(level, craft, stonecutter, 1, ItemKey.of(Items.STONE_BRICKS)).orElseThrow();
        helper.assertTrue(bricks.checked() && bricks.grid().getFirst().is(Items.STONE) && bricks.count() == 1,
                "A stonecutting pattern, checked automatically: " + bricks);
        CraftspersonGameTests.catchUp(level, settler, 4000L);

        helper.assertTrue(ClerkStorage.stock(level, clerk, true).count(stack -> stack.is(Items.STONE_BRICKS)) == 4, "Stone bricks delivered");
        helper.assertTrue(ClerkStorage.stock(level, clerk, true).count(stack -> stack.is(Items.STONE)) == 0, "Stone used up");
        helper.assertTrue(Requests.byPriority(settlement).isEmpty(), "Request done: " + Requests.byPriority(settlement));
        TestAssignments.unassign(data, clerk);
        settler.discard();
        helper.succeed();
    }

    /**
     * A stonecutter is a valid scroll work point at a Craftsperson JobBlock with the Stonecutter unlocked (the
     * Stonecutter's station, not the Craftsperson's), and the Stonecutter works there: the stonecutter sits out of reach
     * of the nearest-station search (more than 8 blocks above the JobBlock), so only the work point makes it the station of
     * the day.
     */
    private static void stonecutterWorkPoint(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job stonecutter = ModJobs.REGISTRY.getValue(STONECUTTER);
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(new BlockPos(4, 1, 1)));
        chest.setItem(0, new ItemStack(Items.STONE, 4));
        helper.assertTrue(StockRules.setRule(data, clerk, StockRule.minimum(0, ItemKey.of(Items.STONE_BRICKS), 4, 0)), "Rule set");
        StockRules.check(level, clerk, ClerkGameTests.MORNING);

        BlockPos craft = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        BlockPos cutter = helper.absolutePos(new BlockPos(3, 11, 5));
        level.setBlockAndUpdate(cutter, Blocks.STONECUTTER.defaultBlockState());
        SettlementBlock block = data.settlementAt(craft).flatMap(found -> found.block(craft)).orElseThrow();
        helper.assertTrue(ScrollOfAssignmentItem.workPlaceJob(level, block, cutter).isEmpty(), "No Stonecutter unlocked, no work point");

        StationTypeGameTests.setLevel(helper, new BlockPos(1, 1, 5), 2);
        helper.assertTrue(StationTypeGameTests.unlock(helper, craft, 1, Items.STONECUTTER), "Stonecutter unlocked");
        block = data.settlementAt(craft).flatMap(found -> found.block(craft)).orElseThrow();
        // The stonecutter also unlocks CivMod's Stonemason, which works at stonecutters too: the point serves both.
        helper.assertTrue(ScrollOfAssignmentItem.workPlaceJob(level, block, cutter).isPresent() && stonecutter.isValidWorkPlace(level, cutter),
                "Unlocked: a work point for the Stonecutter: " + ScrollOfAssignmentItem.workPlaceJob(level, block, cutter));
        helper.assertFalse(ModJobs.CRAFTSPERSON.get().isValidWorkPlace(level, cutter), "Not a Craftsperson station");
        helper.assertTrue(JobAssignments.cyclePoint(data, craft, cutter, true, false) == JobAssignments.PointResult.WORK, "Work point set");

        Settler settler = ClerkGameTests.settler(helper, new BlockPos(2, 1, 7), data, settlement);
        settler.setCustomName(Component.literal("Stella"));
        settler.getFood().setMorningDay(Math.floorDiv(level.getOverworldClockTime(), 24000L));
        helper.assertTrue(TestAssignments.assign(data, craft, settler.getUUID(), "Stella", settlement.id(), List.of(), stonecutter)
                == JobAssignments.AssignResult.OK, "Stonecutter assigned");
        settler.addJob(new SettlerJob(stonecutter, craft));
        helper.assertTrue(Patterns.setOutput(level, craft, stonecutter, 1, ItemKey.of(Items.STONE_BRICKS)).orElseThrow().checked(), "Bricks checked");
        CraftspersonGameTests.catchUp(level, settler, 4000L);

        helper.assertTrue(ClerkStorage.stock(level, clerk, true).count(stack -> stack.is(Items.STONE_BRICKS)) == 4,
                "Stone bricks cut at the work point (status " + settler.getWork().status(craft) + ")");
        TestAssignments.unassign(data, clerk);
        settler.discard();
        level.setBlockAndUpdate(cutter, Blocks.AIR.defaultBlockState());
        helper.succeed();
    }

    /**
     * The example addon gives its Stonecutter one innate recipe by JSON only
     * ({@code data/civmod_example/recipe/stonecutter/mossy_cobblestone.json}): it sits locked in slot 0 of the
     * Stonecutter's library, checked, and fills a Clerk request for mossy cobblestone at the stonecutter.
     */
    private static void stonecutterInnate(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job stonecutter = ModJobs.REGISTRY.getValue(STONECUTTER);
        FletcherGameTests.Setup setup = FletcherGameTests.setup(helper, List.of(new ItemStack(Items.COBBLESTONE, 2)),
                List.of(new ItemStack(Items.MOSSY_COBBLESTONE, 2)));
        BlockPos craft = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        StationTypeGameTests.setLevel(helper, new BlockPos(1, 1, 5), 2);
        helper.assertTrue(StationTypeGameTests.unlock(helper, craft, 1, Items.STONECUTTER), "Stonecutter unlocked");
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.STONECUTTER);
        Patterns.syncInnate(level, craft, stonecutter);
        Pattern innate = PatternsTabData.of(level, craft, stonecutter).pattern(0).orElseThrow();
        helper.assertTrue(innate.innate() && innate.output().is(Items.MOSSY_COBBLESTONE) && innate.checked()
                && innate.recipe().equals(Optional.of(ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("civmod_example",
                        "stonecutter/mossy_cobblestone")))), "The innate recipe in slot 0, locked and checked: " + innate);
        Settler settler = FletcherGameTests.worker(helper, setup, craft, stonecutter);
        CraftspersonGameTests.catchUp(level, settler, 4000L);
        helper.assertTrue(FletcherGameTests.count(level, setup.clerk(), Items.MOSSY_COBBLESTONE) == 2,
                "Mossy cobblestone delivered (status " + settler.getWork().status(craft) + ")");
        FletcherGameTests.cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * A recipe viewer's transfer button fills a pattern from every recipe type the library's Job follows: in the
     * Stonecutter's library of a Craftsperson JobBlock a stonecutting recipe becomes a recipe pattern (checked
     * automatically), while a recipe of a type the Job does not follow is refused and leaves the slot empty. Each
     * Patterns tab tells the client which recipe types its Job follows.
     */
    private static void recipeViewerTransfer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job stonecutter = ModJobs.REGISTRY.getValue(STONECUTTER);
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        BlockPos craft = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        StationTypeGameTests.setLevel(helper, new BlockPos(1, 1, 5), 2);
        helper.assertTrue(StationTypeGameTests.unlock(helper, craft, 1, Items.STONECUTTER), "Stonecutter unlocked");
        ResourceKey<Recipe<?>> bricks = ResourceKey.create(Registries.RECIPE, Identifier.withDefaultNamespace("stone_bricks_from_stone_stonecutting"));
        ResourceKey<Recipe<?>> sticks = ResourceKey.create(Registries.RECIPE, Identifier.withDefaultNamespace("stick"));
        List<ItemKey> stickGrid = List.of(ItemKey.EMPTY, ItemKey.of(Items.OAK_PLANKS), ItemKey.EMPTY, ItemKey.EMPTY, ItemKey.of(Items.OAK_PLANKS), ItemKey.EMPTY, ItemKey.EMPTY, ItemKey.EMPTY, ItemKey.EMPTY);

        // The Smelter adds smelting (#110), the Smith smithing (#111), the Cook smoking, the Founder blasting (#129) and the Alchemist brewing (#270): their Patterns
        // tabs get the JEI / REI transfer like the Craftsperson's.
        helper.assertTrue(Set.copyOf(Patterns.allRecipeTypes()).equals(Set.of(RecipeType.CRAFTING, RecipeType.SMELTING, RecipeType.SMITHING,
                RecipeType.SMOKING, RecipeType.BLASTING, RecipeType.STONECUTTING, RecipeType.BREWING)) && Patterns.allRecipeTypes().size() == 7,
                "Recipe viewers offer the transfer for the recipe types of every Producing Job: " + Patterns.allRecipeTypes());
        Job craftsperson = ModJobs.CRAFTSPERSON.get();
        PatternsTabData tab = PatternsTabData.of(level, craft, craftsperson);
        helper.assertTrue(tab.follows(RecipeType.CRAFTING) && !tab.follows(RecipeType.STONECUTTING), "The Craftsperson's library follows crafting");
        helper.assertTrue(Patterns.transfer(level, craft, craftsperson, 0, Optional.of(bricks), List.of(ItemKey.of(Items.STONE))).isEmpty(),
                "The Craftsperson refuses a stonecutting recipe");
        helper.assertTrue(PatternsTabData.of(level, craft, craftsperson).pattern(0).isEmpty(), "Refused: the slot stays empty");

        tab = PatternsTabData.of(level, craft, stonecutter);
        helper.assertTrue(tab.follows(RecipeType.STONECUTTING) && !tab.follows(RecipeType.CRAFTING), "The Stonecutter's library follows stonecutting");
        helper.assertTrue(Patterns.transfer(level, craft, stonecutter, 0, Optional.of(bricks), List.of(ItemKey.of(Items.STONE))).isEmpty(),
                "The innate recipe in slot 0 refuses a transfer");
        Pattern pattern = Patterns.transfer(level, craft, stonecutter, 1, Optional.of(bricks), List.of(ItemKey.of(Items.STONE))).orElseThrow();
        helper.assertTrue(pattern.output().is(Items.STONE_BRICKS) && pattern.recipe().equals(Optional.of(bricks)) && !pattern.exact()
                && pattern.grid().getFirst().is(Items.STONE) && pattern.checked(), "A stonecutting recipe pattern, checked automatically: " + pattern);
        helper.assertTrue(Patterns.transfer(level, craft, stonecutter, 2, Optional.of(sticks), stickGrid).isEmpty(),
                "The Stonecutter refuses a crafting recipe");
        helper.assertTrue(PatternsTabData.of(level, craft, stonecutter).pattern(2).isEmpty(), "Refused: the slot stays empty");
        TestAssignments.unassign(data, clerk);
        helper.succeed();
    }

    /**
     * The Bell Ringer is a Service Job built with a {@link ServiceProfile}: next to its JobBlock inside the window of its
     * act it rings the morning bell once. Settlers in the radius work faster ({@code WorkSpeed}), players in the radius get
     * Haste ({@code MobEffect}); those outside the radius get nothing.
     */
    private static void bellRingerService(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job ringer = job(BELL_RINGER);
        helper.assertTrue(ringer != null && ringer.category() == JobCategory.SERVICE && ringer.profile(ServiceProfile.class).isPresent(),
                "The Bell Ringer is a Service Job with a Service profile: " + ringer);
        helper.assertTrue(ringer.displayName().getString().equals("Bell Ringer"), "Lang key: " + ringer.displayName().getString());
        helper.assertValueEqual(JobBlockTabGameTests.keys(JobBlockTabs.of(ringer)), List.of("civmod.gui.job_block.tab.workers", "civmod.gui.job_block.tab.storage"),
                "Workers, Storage");
        for (int x = 0; x < 18; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(17, 0, 8));
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), BuiltInRegistries.BLOCK.getValue(BELL_RINGER_BLOCK));
        BlockPos jobBlock = helper.absolutePos(new BlockPos(1, 1, 1));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(jobBlock).orElseThrow();
        Settler ringing = member(helper, settlement, new BlockPos(2, 1, 2), "Ringer");
        Settler hearing = member(helper, settlement, new BlockPos(7, 1, 1), "Hearing");
        Settler deaf = member(helper, settlement, new BlockPos(15, 1, 1), "Deaf");
        // Frozen: a settler that strolls would walk in or out of the radius the test measures.
        hearing.setNoAi(true);
        deaf.setNoAi(true);
        ServerPlayer near = TestPlayers.add(helper, Vec3.atBottomCenterOf(jobBlock).add(6.0, 0.0, 0.0));
        ServerPlayer far = TestPlayers.add(helper, Vec3.atBottomCenterOf(jobBlock).add(14.0, 0.0, 0.0));
        helper.assertTrue(SettlementWorld.assign(level, jobBlock, ringing, ringer) == JobAssignments.AssignResult.OK, "Bell Ringer assigned");
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(near.hasEffect(MobEffects.HASTE), "The bell has not rung yet"))
                .thenExecute(() -> {
                    helper.assertTrue(near.getEffect(MobEffects.HASTE).getDuration() > 1000, "Haste for a minute: " + near.getEffect(MobEffects.HASTE));
                    helper.assertTrue(!far.hasEffect(MobEffects.HASTE), "No Haste outside the radius");
                    helper.assertTrue(hearing.getWork().speedBoost().percent() == 10.0
                            && hearing.getWork().speedBoost().until() - hearing.getWork().speedBoost().from() == 3000L,
                            "Settlers in the radius work 10 % faster for three hours: " + hearing.getWork().speedBoost());
                    helper.assertTrue(deaf.getWork().speedBoost().percent() == 0.0, "Settlers outside the radius do not");
                    helper.assertTrue(ringing.getSkills().get(ringer).exp() == 5, "EXP for the act: " + ringing.getSkills().get(ringer).exp());
                    TestPlayers.remove(near);
                    TestPlayers.remove(far);
                    ringing.discard();
                    hearing.discard();
                    deaf.discard();
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    /**
     * The example addon's improvement Long Ringing is an ordinary improvement: the Bell Ringer researches it, the addon asks
     * for the tier through the API and its own effect makes the Haste of the bell last 30 seconds longer per tier.
     */
    private static void improvement(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job ringer = job(BELL_RINGER);
        Improvement ringing = Improvements.get(LONG_RINGING).orElseThrow();
        helper.assertTrue(Improvement.name(LONG_RINGING).getString().equals("Long Ringing"), "Lang key: " + Improvement.name(LONG_RINGING).getString());
        helper.assertTrue(Improvements.forJob(ringer).containsKey(LONG_RINGING) && !ringing.isFor(ModJobs.LUMBERJACK.get()),
                "Assigned to the Bell Ringer only");
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), BuiltInRegistries.BLOCK.getValue(BELL_RINGER_BLOCK));
        BlockPos jobBlock = helper.absolutePos(new BlockPos(1, 1, 1));
        Settlement settlement = SettlementData.get(level).settlementAt(jobBlock).orElseThrow();
        Settler settler = member(helper, settlement, new BlockPos(2, 1, 2), "Ringer");
        ServerPlayer player = TestPlayers.add(helper, Vec3.atBottomCenterOf(jobBlock).add(4.0, 0.0, 0.0));
        helper.assertValueEqual(CivModApi.improvementTier(settler, ringer, LONG_RINGING), 0, "No tier before the job");
        helper.assertTrue(SettlementWorld.assign(level, jobBlock, settler, ringer) == JobAssignments.AssignResult.OK, "Bell Ringer assigned");
        helper.assertTrue(settler.getImprovements().choose(ringer, Optional.of(LONG_RINGING)), "The research is chosen");
        Talent.gainExp(settler, ringer, ringing.tiers().getFirst().cost(), 20);
        helper.assertValueEqual(CivModApi.improvementTier(settler, ringer, LONG_RINGING), 1, "Researched tier I");
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(player.hasEffect(MobEffects.HASTE), "The bell has not rung yet"))
                .thenExecute(() -> {
                    int duration = player.getEffect(MobEffects.HASTE).getDuration();
                    helper.assertTrue(duration > 1700 && duration <= 1800, "Haste 30 seconds longer at tier I: " + duration);
                    settler.removeJob(jobBlock);
                    helper.assertValueEqual(CivModApi.improvementTier(settler, ringer, LONG_RINGING), 0, "No tier without the job");
                    TestPlayers.remove(player);
                    cleanUp(level, settler, forced);
                })
                .thenSucceed();
    }

    private static Settler member(GameTestHelper helper, Settlement settlement, BlockPos relative, String name) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(relative));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setCustomName(Component.literal(name));
        level.addFreshEntity(settler);
        settler.joinSettlement(SettlementData.get(level), settlement);
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
        return settler;
    }
}
