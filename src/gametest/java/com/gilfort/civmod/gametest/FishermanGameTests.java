package com.gilfort.civmod.gametest;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.job.FishTable;
import com.gilfort.civmod.job.FishermanProfile;
import com.gilfort.civmod.job.TreasureOption;
import com.gilfort.civmod.job.WaterScan;
import com.gilfort.civmod.menu.FoundTabData;
import com.gilfort.civmod.npc.FishingCast;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Fisherman story.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class FishermanGameTests {

    private static final int SIZE = 10;
    private static final int POOL_MIN = 4;
    private static final int POOL_MAX = 8;

    private FishermanGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "fisherman_formulas", FishermanGameTests::formulas);
            register(helper, "fisherman_rod_tier", FishermanGameTests::rodTier);
            register(helper, "fisherman_fish_table", FishermanGameTests::fishTable);
            register(helper, "fisherman_enabled_fish", FishermanGameTests::enabledFish);
            register(helper, "fisherman_water_scan", FishermanGameTests::waterScan);
            register(helper, "fisherman_open_water_and_shore", FishermanGameTests::openWaterAndShore);
            register(helper, "fisherman_works_in_world", FishermanGameTests::worksInWorld);
            register(helper, "fisherman_treasure_toggle", FishermanGameTests::treasureToggle);
            register(helper, "fisherman_cast_timeline", FishermanGameTests::castTimeline);
            register(helper, "fisherman_cast_expires", FishermanGameTests::castExpires);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /**
     * Ground of stone (y 0–2) with a 5×5 pool, 2 deep (y 1–2), its surface level with the ground: settlers stand at
     * y 3. A rim at the water's height keeps the pool in place; with the ground one block lower the water flowed out
     * over the whole shore, shaped by the world's blocks around the test, and at some test positions left no dry
     * spot within the fishing reach.
     */
    static void pond(GameTestHelper helper) {
        for (int x = 0; x <= SIZE; x++) {
            for (int z = 0; z <= SIZE; z++) {
                boolean pool = x >= POOL_MIN && x <= POOL_MAX && z >= POOL_MIN && z <= POOL_MAX;
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, 1, z), pool ? Blocks.WATER : Blocks.STONE);
                helper.setBlock(new BlockPos(x, 2, z), pool ? Blocks.WATER : Blocks.STONE);
                helper.setBlock(new BlockPos(x, 3, z), Blocks.AIR);
                helper.setBlock(new BlockPos(x, 4, z), Blocks.AIR);
            }
        }
    }

    /** Speed with Lure, treasure share with Luck of the Sea, water productivity. */
    private static void formulas(GameTestHelper helper) {
        helper.assertTrue(Math.abs(FishermanProfile.speed(1, 0) - 0.05) < 1.0E-9 && Math.abs(FishermanProfile.speed(100, 0) - 0.2) < 1.0E-9,
                "One catch per 20 s at level 1, per 5 s at level 100");
        helper.assertTrue(Math.abs(FishermanProfile.speed(1, 3) - 0.05 * 1.45) < 1.0E-9, "Lure III: +45 %");
        helper.assertTrue(FishermanProfile.treasureChance(1, 0) == 0.0 && Math.abs(FishermanProfile.treasureChance(100, 0) - 0.25) < 1.0E-9,
                "Treasure 0 % at level 1, 25 % at level 100");
        helper.assertTrue(Math.abs(FishermanProfile.treasureChance(1, 3) - 0.06) < 1.0E-9, "Luck of the Sea III: +6 points");
        helper.assertTrue(Math.abs(FishermanProfile.waterProductivity(35) - 0.85) < 1.0E-9 && FishermanProfile.waterProductivity(80) == 1.0,
                "−1 % per missing water block below 50");
        helper.succeed();
    }

    /** A better rod is faster by its tool tier, on top of Lure; the vanilla rod stays at ×1.0. */
    private static void rodTier(GameTestHelper helper) {
        ResourceCollectionProfile profile = ModJobs.FISHERMAN.get().profile(ResourceCollectionProfile.class).orElseThrow();
        ItemStack vanilla = new ItemStack(Items.FISHING_ROD);
        ItemStack netherite = GearTierGameTests.repairedWith(Items.FISHING_ROD, Items.NETHERITE_INGOT);
        helper.assertTrue(Math.abs(profile.speed(1, vanilla) - 0.05) < 1.0E-9, "Vanilla rod: " + profile.speed(1, vanilla));
        helper.assertTrue(Math.abs(profile.speed(1, netherite) - 0.1) < 1.0E-9, "Netherite-repaired rod, T4: " + profile.speed(1, netherite));
        netherite.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.LURE), 3);
        helper.assertTrue(Math.abs(profile.speed(1, netherite) - 0.145) < 1.0E-9, "T4 with Lure III: " + profile.speed(1, netherite));
        helper.succeed();
    }

    /**
     * The fish list comes from the server's resolved fishing fish loot table: vanilla weights; composite children count
     * with weight 1, unknown items are skipped; tag entries list each item of the tag, nested tables share the entry's
     * weight by their own weights; the picked entry's modifier applies to the caught item.
     */
    private static void fishTable(GameTestHelper helper) {
        Map<Item, Double> loaded = FishTable.get().fish().stream().collect(Collectors.toMap(FishTable.Fish::item, FishTable.Fish::weight));
        helper.assertTrue(loaded.equals(Map.of(Items.COD, 60.0, Items.SALMON, 25.0, Items.TROPICAL_FISH, 2.0, Items.PUFFERFISH, 13.0)),
                "Vanilla fish table with its weights: " + loaded);
        ServerLevel level = helper.getLevel();
        HolderLookup.Provider lookup = level.getServer().reloadableRegistries().lookup();
        FishTable parsed = FishTable.resolve(lookup, JsonParser.parseString("{\"pools\":[{\"rolls\":1,\"entries\":["
                + "{\"type\":\"minecraft:item\",\"name\":\"minecraft:cod\",\"weight\":5},"
                + "{\"type\":\"minecraft:alternatives\",\"children\":[{\"type\":\"minecraft:item\",\"name\":\"minecraft:salmon\"}]},"
                + "{\"type\":\"minecraft:item\",\"name\":\"othermod:unknown_fish\",\"weight\":3}]}]}"));
        helper.assertTrue(parsed.fish().equals(List.of(new FishTable.Fish(Items.COD, 5), new FishTable.Fish(Items.SALMON, 1))),
                "Composite children count with weight 1; unknown items are skipped: " + parsed.fish());

        // A tag entry: every item of minecraft:fishes with the entry's weight, the entry's modifier on the catch.
        FishTable tagged = FishTable.resolve(lookup, JsonParser.parseString("{\"pools\":[{\"rolls\":1,\"entries\":["
                + "{\"type\":\"minecraft:tag\",\"items\":\"#minecraft:fishes\",\"expand\":true,\"weight\":2,"
                + "\"modifier\":{\"type\":\"minecraft:set_count\",\"count\":3}}]}]}"));
        Map<Item, Double> fromTag = tagged.fish().stream().collect(Collectors.toMap(FishTable.Fish::item, FishTable.Fish::weight));
        helper.assertTrue(fromTag.equals(Map.of(Items.COD, 2.0, Items.COOKED_COD, 2.0, Items.SALMON, 2.0, Items.COOKED_SALMON, 2.0,
                Items.PUFFERFISH, 2.0, Items.TROPICAL_FISH, 2.0)), "Every fish of the tag: " + fromTag);
        FishTable.Fish cookedCod = tagged.fish().stream().filter(fish -> fish.item() == Items.COOKED_COD).findFirst().orElseThrow();
        ItemStack caught = cookedCod.caught(level, Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)), new ItemStack(Items.FISHING_ROD), null);
        helper.assertTrue(caught.is(Items.COOKED_COD) && caught.getCount() == 3, "The entry's modifier applies: " + caught);

        // A nested table by reference: its fish share the entry's weight 10 by their own weights (60 / 25 / 2 / 13 of 100).
        FishTable nested = FishTable.resolve(lookup, JsonParser.parseString("{\"pools\":[{\"rolls\":1,\"entries\":["
                + "{\"type\":\"minecraft:item\",\"name\":\"minecraft:cooked_cod\",\"weight\":5},"
                + "{\"type\":\"minecraft:loot_table\",\"value\":\"minecraft:gameplay/fishing/fish\",\"weight\":10}]}]}"));
        Map<Item, Double> fromNested = nested.fish().stream().collect(Collectors.toMap(FishTable.Fish::item, FishTable.Fish::weight));
        helper.assertTrue(fromNested.keySet().equals(Set.of(Items.COOKED_COD, Items.COD, Items.SALMON, Items.TROPICAL_FISH, Items.PUFFERFISH))
                && Math.abs(fromNested.get(Items.COOKED_COD) - 5.0) < 1.0E-9 && Math.abs(fromNested.get(Items.COD) - 6.0) < 1.0E-9
                && Math.abs(fromNested.get(Items.SALMON) - 2.5) < 1.0E-9 && Math.abs(fromNested.get(Items.TROPICAL_FISH) - 0.2) < 1.0E-9
                && Math.abs(fromNested.get(Items.PUFFERFISH) - 1.3) < 1.0E-9, "Nested table weights: " + fromNested);
        helper.succeed();
    }

    /** Fish are picked by weight among the enabled ones: only salmon enabled → only salmon; none → no catch. */
    private static void enabledFish(GameTestHelper helper) {
        FishTable table = FishTable.get();
        RandomSource random = RandomSource.create(3L);
        Set<Identifier> allButSalmon = Set.of(Identifier.withDefaultNamespace("cod"), Identifier.withDefaultNamespace("tropical_fish"),
                Identifier.withDefaultNamespace("pufferfish"));
        for (int i = 0; i < 2000; i++) {
            helper.assertTrue(table.pick(allButSalmon, random).map(FishTable.Fish::item).equals(Optional.of(Items.SALMON)), "Only salmon is enabled");
        }
        int cod = 0;
        int samples = 20000;
        for (int i = 0; i < samples; i++) {
            if (table.pick(Set.of(Identifier.withDefaultNamespace("salmon")), random).orElseThrow().item() == Items.COD) {
                cod++;
            }
        }
        helper.assertTrue(Math.abs(cod / (double) samples - 60.0 / 75.0) < 0.015, "Weights renormalised without salmon: cod " + cod);
        Set<Identifier> all = Set.of(Identifier.withDefaultNamespace("salmon"), Identifier.withDefaultNamespace("cod"),
                Identifier.withDefaultNamespace("tropical_fish"), Identifier.withDefaultNamespace("pufferfish"));
        helper.assertTrue(table.pick(all, random).isEmpty(), "All fish excluded: no catch");
        helper.succeed();
    }

    /** The water scan counts the pool. */
    private static void waterScan(GameTestHelper helper) {
        pond(helper);
        WaterScan.Result result = new WaterScan(helper.absolutePos(new BlockPos(6, 2, 6)), 10).runAll(helper.getLevel());
        helper.assertTrue(result.water() >= 30, "Pool water should be counted: " + result.water());
        helper.succeed();
    }

    /** Open water needs water around and depth; the shore must be within the fishing reach. */
    private static void openWaterAndShore(GameTestHelper helper) {
        pond(helper);
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(6, 2, 6));
        helper.assertTrue(FishermanProfile.isOpenWater(level, center), "Pool centre is open water");
        helper.assertTrue(FishermanProfile.hasShore(level, center), "Shore within 6 blocks");
        helper.assertFalse(FishermanProfile.isOpenWater(level, helper.absolutePos(new BlockPos(POOL_MIN, 2, 6))), "Pool edge touches ground");
        helper.assertFalse(FishermanProfile.isOpenWater(level, helper.absolutePos(new BlockPos(6, 1, 6))), "Below the surface is not open");
        helper.succeed();
    }

    /** A Fisherman with a rod catches fish from the pool, standing on the shore. */
    private static void worksInWorld(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        pond(helper);
        BlockPos jobBlockRelative = new BlockPos(1, 3, 1);
        TestSettlements.setBlock(helper, jobBlockRelative, ModBlocks.FISHERMAN_BLOCK.get());
        BlockPos jobBlock = helper.absolutePos(jobBlockRelative);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(jobBlock).orElseThrow();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 3, 2)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setCustomName(net.minecraft.network.chat.Component.literal("Angler"));
        level.addFreshEntity(settler);
        settler.joinSettlement(data, settlement);
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.FISHING_ROD));
        helper.assertTrue(JobAssignments.cyclePoint(data, jobBlock, helper.absolutePos(new BlockPos(6, 2, 6)), true, false)
                == JobAssignments.PointResult.WORK, "Work point set");
        helper.assertTrue(TestAssignments.assign(data, jobBlock, settler.getUUID(), "Angler", settlement.id(), List.of())
                == JobAssignments.AssignResult.OK, "Assignment failed");
        settler.addJob(new SettlerJob(ModJobs.FISHERMAN.get(), jobBlock));
        helper.succeedWhen(() -> {
            helper.assertTrue(settler.getWork().buffer(jobBlock).count() > 0,
                    "Nothing caught yet (status " + settler.getWork().status(jobBlock) + ")");
            helper.assertFalse(settler.isInWater(), "The Fisherman stands on the shore");
            helper.assertValueEqual(settler.castTarget(), Optional.of(helper.absolutePos(new BlockPos(6, 2, 6))), "The line is out at the work point");
            FoundTabData tab = FoundTabData.of(level, jobBlock);
            helper.assertTrue(tab.entries().stream().map(FoundTabData.Entry::type).toList().equals(FishTable.get().ids()),
                    "The Found tab lists the fish of the loot table: " + tab);
            helper.assertTrue(tab.lines().size() >= 2, "Water and treasure lines: " + tab.lines());
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    /**
     * With the treasure option off the treasure chance is not rolled: even at a 100 % chance every catch is a fish, and
     * a roll with every fish excluded stays empty. With it on the same chance gives treasure only.
     */
    private static void treasureToggle(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        BlockPos poi = helper.absolutePos(new BlockPos(1, 1, 1));
        settler.snapTo(poi.getX() + 0.5, poi.getY(), poi.getZ() + 0.5, 0.0F, 0.0F);
        FishermanProfile profile = ModJobs.FISHERMAN.get().profile(FishermanProfile.class).orElseThrow();
        ItemStack rod = new ItemStack(Items.FISHING_ROD);
        Set<Item> fish = new HashSet<>();
        FishTable.get().fish().forEach(entry -> fish.add(entry.item()));
        ResourceCollectionProfile.Context sure = new ResourceCollectionProfile.Context(level, settler, null, poi, rod, Set.of(), 100, Set.of(),
                type -> profile.droppedItems(level, poi, type, rod), 100.0, 1);
        for (int i = 0; i < 100; i++) {
            var treasure = profile.produce(sure, TreasureOption.ALLOWED).orElseThrow().stacks();
            helper.assertTrue(!treasure.isEmpty() && treasure.stream().noneMatch(stack -> fish.contains(stack.getItem())), "Treasure on: " + treasure);
            var food = profile.produce(sure, TreasureOption.FORBIDDEN).orElseThrow().stacks();
            helper.assertTrue(!food.isEmpty() && food.stream().allMatch(stack -> fish.contains(stack.getItem())), "Treasure off: " + food);
        }
        ResourceCollectionProfile.Context noFish = new ResourceCollectionProfile.Context(level, settler, null, poi, rod, new HashSet<>(FishTable.get().ids()),
                100, Set.of(), type -> profile.droppedItems(level, poi, type, rod), 100.0, 1);
        helper.assertTrue(profile.produce(noFish, TreasureOption.FORBIDDEN).orElseThrow().stacks().isEmpty(), "Treasure off and every fish excluded: an empty roll");
        helper.assertTrue(!profile.produce(noFish).orElseThrow().stacks().isEmpty(), "Treasure is on by default");
        settler.discard();
        helper.succeed();
    }

    /** The cast cycle as the client plays it: flight, floating bobber, dip at the catch, reel-in, a pause, the next cast. */
    private static void castTimeline(GameTestHelper helper) {
        FishingCast cast = new FishingCast();
        helper.assertTrue(cast.pose(100.0F).phase() == FishingCast.Phase.HIDDEN, "No line before the first cast");
        cast.start(100);
        helper.assertTrue(cast.pose(100.0F).phase() == FishingCast.Phase.FLYING && cast.pose(100.0F).progress() == 0.0F, "The cast starts in the hand");
        helper.assertTrue(cast.pose(100.0F + FishingCast.FLIGHT_TICKS / 2.0F).phase() == FishingCast.Phase.FLYING, "Mid-flight");
        helper.assertTrue(cast.pose(100.0F + FishingCast.FLIGHT_TICKS + 30.0F).phase() == FishingCast.Phase.FLOATING, "The bobber floats until the catch");
        cast.caught(300);
        helper.assertTrue(cast.pose(299.0F).phase() == FishingCast.Phase.FLOATING, "Floating until the catch");
        helper.assertTrue(cast.pose(300.0F + FishingCast.DIP_TICKS / 2.0F).phase() == FishingCast.Phase.DIPPING, "The bobber dips at the catch");
        helper.assertTrue(cast.pose(300.0F + FishingCast.DIP_TICKS + FishingCast.REEL_TICKS / 2.0F).phase() == FishingCast.Phase.REELING,
                "Then the line is reeled in");
        float reeled = 300.0F + FishingCast.DIP_TICKS + FishingCast.REEL_TICKS;
        helper.assertTrue(cast.pose(reeled + 1.0F).phase() == FishingCast.Phase.HIDDEN, "A pause without line");
        helper.assertTrue(cast.pose(reeled + FishingCast.PAUSE_TICKS).phase() == FishingCast.Phase.FLYING, "The next cast follows the pause");

        Vec3 hand = new Vec3(0.0, 1.0, 0.0);
        Vec3 water = new Vec3(4.0, 0.0, 0.0);
        helper.assertTrue(FishingCast.bobber(new FishingCast.Pose(FishingCast.Phase.HIDDEN, 0.0F), hand, water).isEmpty(), "Hidden: no bobber");
        helper.assertTrue(FishingCast.bobber(new FishingCast.Pose(FishingCast.Phase.FLYING, 0.0F), hand, water).orElseThrow().distanceTo(hand) < 1.0E-6,
                "Flight starts at the hand");
        helper.assertTrue(FishingCast.bobber(new FishingCast.Pose(FishingCast.Phase.FLYING, 1.0F), hand, water).orElseThrow().distanceTo(water) < 1.0E-6,
                "Flight ends on the water");
        helper.assertTrue(FishingCast.bobber(new FishingCast.Pose(FishingCast.Phase.FLYING, 0.5F), hand, water).orElseThrow().y > 0.5,
                "The flight arcs above the straight line");
        Vec3 dipped = FishingCast.bobber(new FishingCast.Pose(FishingCast.Phase.DIPPING, 0.5F), hand, water).orElseThrow();
        helper.assertTrue(dipped.y < water.y && Math.abs(dipped.x - water.x) < 1.0E-6, "The dip sinks the bobber at the same spot: " + dipped);
        helper.assertTrue(FishingCast.bobber(new FishingCast.Pose(FishingCast.Phase.REELING, 1.0F), hand, water).orElseThrow().distanceTo(hand) < 1.0E-6,
                "The reel-in ends at the hand");
        helper.succeed();
    }

    /** A cast line stays out while the work refreshes it and is taken in a few ticks after the last refresh. */
    private static void castExpires(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // The line is taken in on the settler's own tick, and the test has only 60 ticks: without forced, generated
        // chunks the settler may not tick at all in that time.
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(4, 0, 4));
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 2, 2)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        level.addFreshEntity(settler);
        BlockPos water = helper.absolutePos(new BlockPos(4, 1, 4));
        helper.assertTrue(settler.castTarget().isEmpty(), "No line at the start");
        settler.cast(water);
        helper.assertValueEqual(settler.castTarget(), Optional.of(water), "The line goes to the water");
        helper.runAfterDelay(2, () -> {
            settler.cast(water);
            helper.assertValueEqual(settler.castTarget(), Optional.of(water), "A refresh keeps the line out");
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(settler.castTarget().isEmpty(), "The line is taken in without refresh");
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }
}
