package com.gilfort.civmod.gametest;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.guard.GuardEffectRules;
import com.gilfort.civmod.guard.GuardEffectRules.GuardedRules;
import com.gilfort.civmod.job.NeedTally;
import com.gilfort.civmod.job.NeedsReport;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModClothing;
import com.gilfort.civmod.registry.ModClothing.ClothSet;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Guarded need (vault {@code Systems/Needs.md}, "Guards"; spec #415, ticket #418): what the Guard Posts around
 * a settler's bed or work place give, the tiers that ask for it, its row in the Needs tab and its rules file.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardedGameTests {

    private static final int SKILL_TIER_2 = 30;
    private static final int SKILL_TIER_5 = 90;
    private static final BlockPos WORK_PLACE = new BlockPos(1, 1, 1);

    private GuardedGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "guarded_post_changes", GuardedGameTests::postChanges);
            TestFunctions.register(helper, "guarded_bed_or_work_place", GuardedGameTests::bedOrWorkPlace);
            TestFunctions.register(helper, "guarded_tier", GuardedGameTests::tier);
            TestFunctions.register(helper, "guarded_row", GuardedGameTests::row);
            TestFunctions.register(helper, "guarded_rules_table", GuardedGameTests::rulesTable);
            TestFunctions.register(helper, "guarded_rules_datapack", GuardedGameTests::rulesDatapack);
        });
    }

    // ---------------------------------------------------------------- setup

    private static BlockPos workPlace(GameTestHelper helper) {
        return NeedTierGameTests.place(helper, WORK_PLACE, ModJobs.LUMBERJACK.get(), SettlementRules.MAX_LEVEL);
    }

    private static Settler lumberjack(GameTestHelper helper, BlockPos jobBlock, int skill) {
        return NeedTierGameTests.hungry(helper, jobBlock, ModJobs.LUMBERJACK.get(), skill);
    }

    /** A bed in the world, bound to the settler. */
    private static void bed(GameTestHelper helper, Settler settler, BlockPos head) {
        ServerLevel level = helper.getLevel();
        SettlementData data = SettlementData.get(level);
        BlockState bed = Blocks.BED.pick(DyeColor.RED).defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH);
        level.setBlock(head.south(), bed.setValue(BedBlock.PART, BedPart.FOOT), Block.UPDATE_ALL);
        level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_ALL);
        SettlerBeds.assign(level, data, data.settlement(settler.getSettlementId()), settler.getUUID(), head);
    }

    private static String key(Component text) {
        return text.getContents() instanceof TranslatableContents contents ? contents.getKey() : text.getString();
    }

    private static List<String> args(Component text) {
        return Arrays.stream(((TranslatableContents) text.getContents()).getArgs()).map(String::valueOf).toList();
    }

    private static List<NeedsReport.Row> guardedRows(Settler settler, ServerLevel level) {
        return settler.getWork().needsReport(level).rows().stream().filter(row -> key(row.name()).equals("civmod.need.guarded")).toList();
    }

    private static void assertValue(GameTestHelper helper, Settler settler, int value, String message) {
        Component detail = guardedRows(settler, helper.getLevel()).getFirst().detail();
        helper.assertTrue(args(detail).equals(List.of(String.valueOf(value), "10")), message + ": " + args(detail));
    }

    private static void remove(GameTestHelper helper, BlockPos post) {
        SettlementManager.remove(SettlementData.get(helper.getLevel()), post, 0L, SettlementManager.Listener.NONE);
    }

    // ---------------------------------------------------------------- the value in the world

    /** A Post that is built, manned, upgraded, left without a Guard or broken changes the value at the next check. */
    private static void postChanges(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SettlementData data = SettlementData.get(level);
        BlockPos jobBlock = workPlace(helper);
        Settler settler = lumberjack(helper, jobBlock, SKILL_TIER_2);
        assertValue(helper, settler, 0, "No Post");

        BlockPos post = jobBlock.east(24);
        TestSettlements.place(helper, post, ModJobs.GUARD.get(), 1);
        assertValue(helper, settler, 0, "A Post without a Guard");
        remove(helper, post);
        TestSettlements.guardPost(level, post, 1);
        assertValue(helper, settler, 0, "A level 1 Post reaches 20 blocks, not 24");
        SettlementManager.setLevel(data, post, 2, SettlementManager.Listener.NONE);
        assertValue(helper, settler, 2, "A level 2 Post reaches 30 blocks");

        BlockPos near = jobBlock.east(8);
        TestSettlements.guardPost(level, near, 1);
        assertValue(helper, settler, 7, "A Post within 10 blocks adds 5");
        TestAssignments.unassign(data, near);
        assertValue(helper, settler, 2, "Left without its Guard it counts no more");
        remove(helper, post);
        assertValue(helper, settler, 0, "A broken Post gives nothing");
        remove(helper, near);
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    /** The better of the bed and the work place counts; without a bed the work place alone, without a Job the bed alone. */
    private static void bedOrWorkPlace(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = workPlace(helper);
        Settler settler = lumberjack(helper, jobBlock, SKILL_TIER_2);
        BlockPos head = helper.absolutePos(new BlockPos(1, 1, 29));
        // 8 blocks past the bed, 36 from the work place: only the bed is covered.
        BlockPos bedPost = head.south(8);
        TestSettlements.guardPost(level, bedPost, 1);
        assertValue(helper, settler, 0, "No bed yet: only the work place counts");
        bed(helper, settler, head);
        assertValue(helper, settler, 5, "The bed is covered");

        BlockPos workPost = jobBlock.east(15);
        TestSettlements.guardPost(level, workPost, 1);
        assertValue(helper, settler, 5, "The better of the two places, not their sum");
        remove(helper, bedPost);
        assertValue(helper, settler, 2, "The work place counts when the bed has less");
        TestSettlements.guardPost(level, bedPost, 1);
        settler.removeJob(jobBlock);
        assertValue(helper, settler, 5, "Without a work place the bed alone counts");
        remove(helper, bedPost);
        assertValue(helper, settler, 0, "The Post at the old work place is of no use without the Job");
        remove(helper, workPost);
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    /** A tier 2 settler with every other need met loses its tier without a Post and climbs back as soon as one covers it. */
    private static void tier(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = workPlace(helper);
        helper.setBlock(new BlockPos(3, 1, 3), Blocks.CAMPFIRE);
        Settler settler = lumberjack(helper, jobBlock, SKILL_TIER_2);
        SettlerJob job = settler.getJobs().getFirst();
        long today = DayClock.day(level);
        bed(helper, settler, helper.absolutePos(new BlockPos(5, 1, 5)));
        settler.getFood().setLevel(15);
        for (Item food : List.of(Items.BREAD, Items.CARROT, Items.APPLE)) {
            settler.getFood().variety().record(BuiltInRegistries.ITEM.getKey(food), today);
        }
        settler.getWork().setEntertainment(Entertainment.of(EntertainmentRules.MAX));
        List<ArmorType> pieces = List.of(ArmorType.HELMET, ArmorType.CHESTPLATE, ArmorType.LEGGINGS, ArmorType.BOOTS);
        for (int i = 0; i < pieces.size(); i++) {
            settler.getInventory().setItem(Settler.ARMOR_START + i, new ItemStack(ModClothing.piece(ClothSet.SIMPLE, pieces.get(i)).get()));
        }

        settler.getWork().checkNeedsNow(level, today - 1);
        helper.assertTrue(settler.getWork().needState().inGrace(), "Without a Post a need is unmet: " + settler.getWork().needState());
        settler.getWork().checkNeedsNow(level, today);
        helper.assertTrue(settler.getWork().effectiveLevel(job) == 20, "It falls back to tier 1: " + settler.getWork().effectiveLevel(job));

        BlockPos post = jobBlock.east(15);
        TestSettlements.guardPost(level, post, 1);
        settler.getWork().decideNow(level);
        helper.assertTrue(settler.getWork().effectiveLevel(job) == SKILL_TIER_2,
                "2 points meet tier 2 at once: " + settler.getWork().effectiveLevel(job) + " " + settler.getWork().needsReport(level).rows());
        remove(helper, post);
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    /** A row per tier from 2 on that shows the value and the Posts behind it, and that the reputation counts. */
    private static void row(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = workPlace(helper);
        Settler settler = lumberjack(helper, jobBlock, SKILL_TIER_5);
        List<NeedsReport.Row> rows = guardedRows(settler, level);
        helper.assertTrue(rows.stream().map(NeedsReport.Row::tier).toList().equals(List.of(2, 3, 4, 5)), "A row from tier 2 on: " + rows);
        helper.assertTrue(rows.stream().noneMatch(NeedsReport.Row::met), "Nothing covers it: " + rows);
        helper.assertTrue(key(rows.getFirst().tooltip()).equals("civmod.need.guarded.tooltip.none"), "The tooltip says so: " + rows.getFirst().tooltip());
        NeedTally unguarded = settler.getWork().needTally(level);

        BlockPos near = jobBlock.east(8);
        TestSettlements.guardPost(level, near, 1);
        BlockPos far = jobBlock.east(15);
        TestSettlements.guardPost(level, far, 3);
        rows = guardedRows(settler, level);
        helper.assertTrue(rows.stream().map(NeedsReport.Row::met).toList().equals(List.of(true, true, true, false)), "7 meets tiers 2 to 4: " + rows);
        Component tooltip = rows.getFirst().tooltip();
        helper.assertTrue(key(tooltip).equals("civmod.need.guarded.tooltip.work"), "Measured at the work place: " + tooltip);
        List<List<String>> posts = tooltip.getSiblings().stream().filter(line -> line.getContents() instanceof TranslatableContents)
                .map(GuardedGameTests::args).toList();
        helper.assertTrue(posts.equals(List.of(postArgs(5, 1, near, 8), postArgs(2, 3, far, 15))), "It names the Posts, the strongest first: " + posts);
        NeedTally guarded = settler.getWork().needTally(level);
        helper.assertTrue(guarded.total() == unguarded.total() && guarded.met() == unguarded.met() + 3,
                "Guarded counts for the reputation in the tiers up to the settler's: " + unguarded + " then " + guarded);
        remove(helper, near);
        remove(helper, far);
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    private static List<String> postArgs(int points, int postLevel, BlockPos post, int distance) {
        return Stream.of(points, postLevel, post.getX(), post.getY(), post.getZ(), distance).map(String::valueOf).toList();
    }

    // ---------------------------------------------------------------- the rules

    /** One Guard Post as the table sees it: its level and how far it stands from the place. */
    private record At(int level, double distance) {
    }

    private static At at(int level, double distance) {
        return new At(level, distance);
    }

    private static int sum(At... posts) {
        GuardedRules rules = GuardEffectRules.FALLBACK.guarded();
        return rules.capped(Arrays.stream(posts).mapToInt(post -> rules.pointsOf(post.level(), post.distance())).sum());
    }

    /** The radius per level, the near distance, the sum, the cap and the threshold of every tier, from literal numbers. */
    private static void rulesTable(GameTestHelper helper) {
        // The examples of the grilling: a level 1 Post at 15 blocks, at 8 blocks, two Posts at 8 blocks.
        helper.assertTrue(sum(at(1, 15)) == 2, "A level 1 Post at 15 blocks gives 2: " + sum(at(1, 15)));
        helper.assertTrue(sum(at(1, 8)) == 5, "At 8 blocks it gives 5: " + sum(at(1, 8)));
        helper.assertTrue(sum(at(1, 8), at(1, 8)) == 10, "Two Posts at 8 blocks give 10: " + sum(at(1, 8), at(1, 8)));
        // The radius per level: on the edge counts, past it nothing.
        int[] radii = {20, 30, 40, 50, 60};
        for (int level = 1; level <= radii.length; level++) {
            helper.assertTrue(sum(at(level, radii[level - 1])) == 2, "Level " + level + " reaches " + radii[level - 1]);
            helper.assertTrue(sum(at(level, radii[level - 1] + 0.5)) == 0, "Level " + level + " ends there");
        }
        // Near is 10 blocks, the same for every level, and counts instead of the 2.
        helper.assertTrue(sum(at(1, 10)) == 5 && sum(at(5, 10)) == 5, "Within 10 blocks: 5");
        helper.assertTrue(sum(at(1, 10.5)) == 2 && sum(at(5, 10.5)) == 2, "Past 10 blocks: 2");
        helper.assertTrue(sum() == 0, "No Post: 0");
        helper.assertTrue(sum(at(1, 15), at(2, 25), at(1, 8)) == 9, "The Posts add up: " + sum(at(1, 15), at(2, 25), at(1, 8)));
        helper.assertTrue(sum(at(1, 8), at(1, 8), at(1, 8)) == 10, "The sum ends at 10");
        // At least 0 / 2 / 5 / 5 / 10 for tier 1 to 5.
        int[] thresholds = {0, 2, 5, 5, 10};
        GuardedRules rules = GuardEffectRules.FALLBACK.guarded();
        for (int tier = 1; tier <= thresholds.length; tier++) {
            int needed = thresholds[tier - 1];
            helper.assertTrue(rules.met(needed, tier), "Tier " + tier + " is met at " + needed);
            helper.assertTrue(needed == 0 || !rules.met(needed - 1, tier), "Tier " + tier + " is not met below " + needed);
        }
        helper.succeed();
    }

    private static GuardEffectRules merged(String... files) {
        List<JsonElement> parsed = Arrays.stream(files).map(JsonParser::parseString).toList();
        return GuardEffectRules.merge(parsed);
    }

    private static boolean refused(String file) {
        try {
            merged(file);
            return false;
        } catch (IllegalStateException e) {
            return true;
        }
    }

    /** The shipped file holds the agreed numbers, a later pack overrides single values and a value out of range is refused. */
    private static void rulesDatapack(GameTestHelper helper) {
        GuardedRules agreed = new GuardedRules(List.of(20, 30, 40, 50, 60), 2, 5, 10, 10, List.of(0, 2, 5, 5, 10));
        helper.assertTrue(GuardEffectRules.get().guarded().equals(agreed), "The loaded file: " + GuardEffectRules.get());
        helper.assertTrue(merged().guarded().equals(agreed), "Without a file: " + merged());
        GuardedRules both = merged("{\"guarded\": {\"contribution\": 3, \"cap\": 12}}", "{\"guarded\": {\"cap\": 20}}", "{}").guarded();
        helper.assertTrue(both.equals(new GuardedRules(List.of(20, 30, 40, 50, 60), 3, 5, 10, 20, List.of(0, 2, 5, 5, 10))),
                "Packs merge, later values override, missing ones stay: " + both);
        helper.assertTrue(refused("{\"guarded\": {\"radii\": [20, 30]}}"), "A radius for every level");
        helper.assertTrue(refused("{\"guarded\": {\"radii\": [0, 30, 40, 50, 60]}}"), "A radius below 1");
        helper.assertTrue(refused("{\"guarded\": {\"contribution\": -1}}"), "A negative contribution");
        helper.assertTrue(refused("{\"guarded\": {\"near_contribution\": 101}}"), "A contribution out of range");
        helper.assertTrue(refused("{\"guarded\": {\"near_distance\": 300}}"), "A near distance out of range");
        helper.assertTrue(refused("{\"guarded\": {\"cap\": 0}}"), "A cap of 0");
        helper.assertTrue(refused("{\"guarded\": {\"thresholds\": [0, 2, 5, 5]}}"), "A threshold for every tier");
        helper.assertTrue(refused("{\"guarded\": {\"thresholds\": [1, 2, 5, 5, 10]}}"), "Tier 1 asks for nothing");
        helper.assertTrue(refused("{\"guarded\": {\"cap\": 8}}"), "A tier that asks for more than the cap can never be met");
        helper.succeed();
    }
}
