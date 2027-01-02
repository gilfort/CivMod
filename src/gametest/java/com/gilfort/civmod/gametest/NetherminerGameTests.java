package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.item.ScrollOfAssignmentItem;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.MineScan;
import com.gilfort.civmod.job.MinerOutput;
import com.gilfort.civmod.job.MinerWeights;
import com.gilfort.civmod.menu.WorkersTabData;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.settlement.TimeWindow;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for the Netherminer: unlock, portal, trip, yield and status. */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class NetherminerGameTests {

    /** Fast enough to bring something within a few decisions; the level-1 block caps it. */
    private static final int SKILL = 60;
    static final BlockPos FIRST_BLOCK = new BlockPos(1, 1, 1);
    static final BlockPos SECOND_BLOCK = new BlockPos(1, 1, 7);
    /** The lower west block of the portal's 2 x 3 inside. */
    static final BlockPos PORTAL = new BlockPos(6, 1, 5);
    /** What the default table of the spec can bring in, as items (stone drops as such, ores as vanilla loot). */
    static final Set<Item> NETHER_ITEMS = Set.of(Items.NETHERRACK, Items.BLACKSTONE, Items.BASALT, Items.SOUL_SAND, Items.SOUL_SOIL,
            Items.MAGMA_BLOCK, Items.GLOWSTONE_DUST, Items.QUARTZ, Items.GOLD_NUGGET, Items.ANCIENT_DEBRIS);

    private NetherminerGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "netherminer_trip", NetherminerGameTests::trip);
            register(helper, "netherminer_unlock_and_portal", NetherminerGameTests::unlockAndPortal);
            register(helper, "netherminer_shares_portal", NetherminerGameTests::sharesPortal);
            register(helper, "netherminer_portal_gone", NetherminerGameTests::portalGone);
            register(helper, "netherminer_block_broken", NetherminerGameTests::blockBroken);
            register(helper, "netherminer_job_removed", NetherminerGameTests::jobRemoved);
            register(helper, "netherminer_eats", NetherminerGameTests::eats);
            register(helper, "netherminer_work_day_ends", NetherminerGameTests::workDayEnds);
            register(helper, "netherminer_weights", NetherminerGameTests::weights);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A floor, and a lit portal in its obsidian frame unless the test builds none. */
    static List<long[]> ground(GameTestHelper helper, boolean portal) {
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(10, 0, 10));
        for (int x = 0; x <= 10; x++) {
            for (int z = 0; z <= 10; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.SMOOTH_STONE);
            }
        }
        if (portal) {
            portal(helper);
        }
        return forced;
    }

    private static void portal(GameTestHelper helper) {
        for (int x = -1; x <= 2; x++) {
            for (int y = -1; y <= 3; y++) {
                if (x == -1 || x == 2 || y == -1 || y == 3) {
                    helper.setBlock(PORTAL.offset(x, y, 0), Blocks.OBSIDIAN);
                }
            }
        }
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 3; y++) {
                // Without neighbour updates, as vanilla lights a portal: a half-filled one would vanish again.
                helper.getLevel().setBlock(helper.absolutePos(PORTAL.offset(x, y, 0)),
                        Blocks.NETHER_PORTAL.defaultBlockState().setValue(NetherPortalBlock.AXIS, Direction.Axis.X),
                        Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
    }

    private static void breakPortal(GameTestHelper helper) {
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 3; y++) {
                helper.setBlock(PORTAL.offset(x, y, 0), Blocks.AIR);
            }
        }
    }

    /** A Miner block with obsidian in its Station Types slot and a settler with a stone pickaxe as its Netherminer. */
    static Settler netherminer(GameTestHelper helper, BlockPos block, String name) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, block, ModBlocks.MINER_BLOCK.get());
        BlockPos jobBlock = helper.absolutePos(block);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(jobBlock).orElseThrow();
        helper.assertTrue(StationTypeGameTests.unlock(helper, jobBlock, 0, Items.OBSIDIAN), "Obsidian goes into the Station Types slot");
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(block.offset(2, 0, 1)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setCustomName(Component.literal(name));
        level.addFreshEntity(settler);
        settler.joinSettlement(data, settlement);
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_PICKAXE));
        // Fast enough to bring something within a few decisions.
        settler.getSkills().set(ModJobs.NETHERMINER.get(), new SettlerSkills.Skill(SKILL, 0));
        helper.assertTrue(TestAssignments.assign(data, jobBlock, settler.getUUID(), name, settlement.id(), List.of(), ModJobs.NETHERMINER.get())
                == JobAssignments.AssignResult.OK, "Assignment failed");
        settler.addJob(new SettlerJob(ModJobs.NETHERMINER.get(), jobBlock));
        return settler;
    }

    static JobStatus status(GameTestHelper helper, Settler settler, BlockPos block) {
        return settler.getWork().status(helper.absolutePos(block));
    }

    static int buffered(GameTestHelper helper, Settler settler) {
        return settler.getWork().buffer(helper.absolutePos(FIRST_BLOCK)).count();
    }

    private static void awayWithYield(GameTestHelper helper, Settler settler) {
        helper.assertTrue(settler.getWork().isAway() && buffered(helper, settler) > 0,
                "Behind the portal with finds: status " + status(helper, settler, FIRST_BLOCK) + ", " + buffered(helper, settler) + " item(s)");
    }

    static void finish(GameTestHelper helper, List<long[]> forced, Settler... settlers) {
        for (Settler settler : settlers) {
            settler.discard();
        }
        forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
    }

    /**
     * It steps through the nearest portal, is invisible with status "In the Nether" in both windows, collects materials
     * of the Nether table, reappears where it vanished when its hours are over and delivers; no second trip that day.
     */
    private static void trip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = ground(helper, true);
        Settler settler = netherminer(helper, FIRST_BLOCK, "Delver");
        BlockPos jobBlock = helper.absolutePos(FIRST_BLOCK);
        helper.startSequence()
                .thenWaitUntil(() -> awayWithYield(helper, settler))
                .thenExecute(() -> {
                    ShownJobGameTests.assertShows(helper, settler, ModJobs.NETHERMINER.get());
                    helper.assertTrue(settler.isInvisible() && !settler.isPickable() && settler.level() == level, "Hidden, still in this world");
                    helper.assertTrue(status(helper, settler, FIRST_BLOCK) == JobStatus.IN_THE_NETHER, "Status " + status(helper, settler, FIRST_BLOCK));
                    String window = settler.statusText().getString();
                    helper.assertTrue(window.equals("In the Nether"), "Settler window: " + window);
                    WorkersTabData.Worker row = WorkersTabData.of(level, jobBlock, ModJobs.MINER.get(), 1).workers().getFirst();
                    helper.assertTrue(row.away().isPresent() && row.away().get().mission().isEmpty(), "Block window: in the Nether " + row);
                    Vec3 exit = settler.position();
                    helper.assertTrue(exit.distanceTo(Vec3.atCenterOf(helper.absolutePos(PORTAL))) < 4.0, "Vanished at the portal " + exit);
                    settler.setJobWindow(jobBlock, java.util.Optional.of(new TimeWindow(16, 17)));
                    settler.getWork().decideNow(level);
                    helper.assertTrue(!settler.isInvisible() && !settler.getWork().isAway(), "Back when its hours are over");
                    helper.assertTrue(settler.position().distanceTo(exit) < 0.5, "Where it vanished");
                    Set<Item> found = settler.getWork().buffer(jobBlock).stacks().stream().map(ItemStack::getItem).collect(Collectors.toSet());
                    helper.assertTrue(NETHER_ITEMS.containsAll(found), "Only Nether materials: " + found);
                    settler.setJobWindow(jobBlock, java.util.Optional.empty());
                })
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().buffer(jobBlock).isEmpty()
                        && !((Container) level.getBlockEntity(jobBlock)).isEmpty(), "Delivered to the drop-off"))
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertFalse(settler.getWork().isAway(), "One trip a day");
                    finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /**
     * Without obsidian the block takes no portal mark; with it a portal can be marked. Without an active portal the job
     * is blocked, and an unlit frame is none.
     */
    private static void unlockAndPortal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = ground(helper, true);
        breakPortal(helper);
        Settler settler = netherminer(helper, FIRST_BLOCK, "Waiter");
        BlockPos jobBlock = helper.absolutePos(FIRST_BLOCK);
        BlockPos portal = helper.absolutePos(PORTAL);
        var block = StationTypeGameTests.block(level, jobBlock);
        helper.assertTrue(ScrollOfAssignmentItem.workPlaceJob(level, block, portal).isEmpty(), "An unlit frame is no work point");
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(status(helper, settler, FIRST_BLOCK) == JobStatus.NO_WORK_PLACE,
                        "Blocked without a portal: " + status(helper, settler, FIRST_BLOCK)))
                .thenExecute(() -> {
                    helper.assertFalse(settler.getWork().isAway(), "Nowhere to go");
                    portal(helper);
                    helper.assertTrue(ScrollOfAssignmentItem.workPlaceJob(level, block, portal).orElse(null) == ModJobs.NETHERMINER.get(),
                            "The scroll marks a portal for the Netherminer");
                    JobAssignments.cyclePoint(SettlementData.get(level), jobBlock, portal, true, false);
                    settler.getWork().tryAgain(jobBlock);
                })
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().isAway(), "Leaves through the marked portal"))
                .thenExecute(() -> finish(helper, forced, settler))
                .thenSucceed();
    }

    /** Two Netherminers of two Miner blocks go through one portal. */
    private static void sharesPortal(GameTestHelper helper) {
        List<long[]> forced = ground(helper, true);
        Settler first = netherminer(helper, FIRST_BLOCK, "One");
        Settler second = netherminer(helper, SECOND_BLOCK, "Two");
        helper.succeedWhen(() -> {
            helper.assertTrue(first.getWork().isAway() && second.getWork().isAway(), "Both behind the portal: "
                    + status(helper, first, FIRST_BLOCK) + " / " + status(helper, second, SECOND_BLOCK));
            finish(helper, forced, first, second);
        });
    }

    /** A portal that goes out brings the settler back at once with its finds; a new portal sends nobody off again that day. */
    private static void portalGone(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = ground(helper, true);
        Settler settler = netherminer(helper, FIRST_BLOCK, "Ember");
        helper.startSequence()
                .thenWaitUntil(() -> awayWithYield(helper, settler))
                .thenExecute(() -> {
                    Vec3 exit = settler.position();
                    int finds = buffered(helper, settler);
                    breakPortal(helper);
                    settler.getWork().decideNow(level);
                    helper.assertTrue(!settler.getWork().isAway() && !settler.isInvisible() && settler.position().distanceTo(exit) < 0.5,
                            "Back at once where it vanished");
                    helper.assertTrue(buffered(helper, settler) >= finds || !((Container) level.getBlockEntity(helper.absolutePos(FIRST_BLOCK))).isEmpty(),
                            "Keeps its finds");
                    portal(helper);
                })
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertFalse(settler.getWork().isAway(), "No second trip that day");
                    finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** A broken JobBlock brings the settler back at once; the finds drop where it reappears. */
    private static void blockBroken(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = ground(helper, true);
        Settler settler = netherminer(helper, FIRST_BLOCK, "Rubble");
        helper.startSequence()
                .thenWaitUntil(() -> awayWithYield(helper, settler))
                .thenExecute(() -> level.destroyBlock(helper.absolutePos(FIRST_BLOCK), false))
                .thenWaitUntil(() -> helper.assertTrue(!settler.getWork().isAway() && !settler.isInvisible(), "Back at once"))
                .thenExecute(() -> {
                    List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(settler.blockPosition()).inflate(3.0),
                            item -> NETHER_ITEMS.contains(item.getItem().getItem()));
                    helper.assertTrue(!drops.isEmpty(), "The finds lie where it reappeared");
                    drops.forEach(ItemEntity::discard);
                    finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** Losing the job brings the settler back at once. */
    private static void jobRemoved(GameTestHelper helper) {
        List<long[]> forced = ground(helper, true);
        Settler settler = netherminer(helper, FIRST_BLOCK, "Quit");
        helper.startSequence()
                .thenWaitUntil(() -> awayWithYield(helper, settler))
                .thenExecute(() -> {
                    Vec3 exit = settler.position();
                    settler.removeJob(helper.absolutePos(FIRST_BLOCK));
                    helper.assertTrue(!settler.getWork().isAway() && !settler.isInvisible() && settler.position().distanceTo(exit) < 0.5,
                            "Back at once where it vanished");
                    List<ItemEntity> dropped = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(settler.blockPosition()).inflate(3.0));
                    helper.assertFalse(dropped.isEmpty(), "The finds drop where it came back");
                    dropped.forEach(ItemEntity::discard);
                    finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** Behind the portal it gets hungry and eats from its pocket; starving, it brings nothing. */
    private static void eats(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = ground(helper, true);
        Settler settler = netherminer(helper, FIRST_BLOCK, "Crumb");
        int[] before = new int[1];
        helper.startSequence()
                .thenWaitUntil(() -> awayWithYield(helper, settler))
                .thenExecute(() -> {
                    settler.getFood().setSaturation(0.0F);
                    settler.getFood().setLevel(0);
                    before[0] = buffered(helper, settler);
                })
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertTrue(buffered(helper, settler) == before[0], "Starving: nothing more, " + buffered(helper, settler));
                    settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.BREAD, 3));
                })
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().isAway() && settler.getFood().level() > 0
                        && settler.getInventory().getItem(Settler.POCKETS_START).getCount() < 3, "Eats from its pocket behind the portal"))
                .thenExecute(() -> finish(helper, forced, settler))
                .thenSucceed();
    }

    /** At the end of the work day it comes back by itself. Runs in its own environment: it moves the clock. */
    private static void workDayEnds(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = ground(helper, true);
        Settler settler = netherminer(helper, FIRST_BLOCK, "Dusk");
        helper.startSequence()
                .thenWaitUntil(() -> awayWithYield(helper, settler))
                .thenExecute(() -> {
                    ServiceGameTests.setDayTime(level, 12000L);
                    settler.getWork().decideNow(level);
                    helper.assertTrue(!settler.getWork().isAway() && !settler.isInvisible(), "Home for the evening");
                    ServiceGameTests.setDayTime(level, 2000L);
                    finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** The default weights of the spec: together 100 at every skill, ancient debris only with a diamond pickaxe. */
    private static void weights(GameTestHelper helper) {
        MinerWeights weights = MinerWeights.nether();
        helper.assertTrue(weights.stones().size() == 7 && weights.ores().size() == 3, "The shipped table: " + weights);
        MineScan.Result all = new MineScan.Result(once(weights.stones()), once(weights.ores()));
        for (int skill : new int[] {1, 100}) {
            Map<Identifier, Double> chances = MinerOutput.chances(all, type -> true, skill, weights);
            chance(helper, chances, "netherrack", 0.50);
            chance(helper, chances, "blackstone", 0.08);
            chance(helper, chances, "basalt", 0.08);
            chance(helper, chances, "soul_sand", 0.08);
            chance(helper, chances, "soul_soil", 0.05);
            chance(helper, chances, "magma_block", 0.04);
            chance(helper, chances, "glowstone", 0.05);
            chance(helper, chances, "nether_quartz_ore", 0.09);
            chance(helper, chances, "nether_gold_ore", 0.027);
            chance(helper, chances, "ancient_debris", 0.003);
        }
        var profile = ModJobs.NETHERMINER.get().profile(com.gilfort.civmod.api.ResourceCollectionProfile.class).orElseThrow();
        Identifier debris = BuiltInRegistries.BLOCK.getKey(Blocks.ANCIENT_DEBRIS);
        helper.assertFalse(profile.canObtain(new ItemStack(Items.IRON_PICKAXE), debris), "Iron does not mine ancient debris");
        helper.assertTrue(profile.canObtain(new ItemStack(Items.DIAMOND_PICKAXE), debris), "Diamond does");
        helper.succeed();
    }

    private static Map<Identifier, Integer> once(Map<Identifier, Double> weights) {
        return weights.keySet().stream().collect(Collectors.toMap(type -> type, type -> 1));
    }

    private static void chance(GameTestHelper helper, Map<Identifier, Double> chances, String block, double expected) {
        double found = chances.getOrDefault(Identifier.withDefaultNamespace(block), 0.0);
        helper.assertTrue(Math.abs(found - expected) < 1.0e-9, block + ": " + found + " instead of " + expected);
    }
}
