package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.NeedTally;
import com.gilfort.civmod.job.NeedsReport;
import com.gilfort.civmod.luxury.HomePart;
import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.luxury.LuxuryLife;
import com.gilfort.civmod.luxury.LuxuryRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the luxury need, the home part (vault {@code Systems/Needs.md}, decisions of 2026-12-28). The seam is the morning
 * need check of a settler with a bed and the blocks and pictures around it: the score its Needs tab shows and the tier it works at.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class LuxuryGameTests {

    /** The foot of the bed of {@link ClothingNeedGameTests#comfortable}, the centre of the home frame. */
    private static final BlockPos FOOT = new BlockPos(5, 1, 6);

    private LuxuryGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "luxury_home_score", LuxuryGameTests::homeScore);
            register(helper, "luxury_frame_bounds", LuxuryGameTests::frameBounds);
            register(helper, "luxury_bed_spacing", LuxuryGameTests::bedSpacing);
            register(helper, "luxury_light_picture_flower", LuxuryGameTests::lightPictureFlower);
            register(helper, "luxury_daily_look", LuxuryGameTests::dailyLook);
            register(helper, "luxury_no_bed", LuxuryGameTests::noBed);
            register(helper, "luxury_tier_drops_and_climbs", LuxuryGameTests::tierDropsAndClimbs);
            register(helper, "luxury_catch_up", LuxuryGameTests::catchUp);
            register(helper, "luxury_possessions", LuxuryGameTests::possessions);
            register(helper, "luxury_reputation", LuxuryGameTests::reputation);
            register(helper, "luxury_guard_and_child", LuxuryGameTests::guardAndChild);
            register(helper, "luxury_saved", LuxuryGameTests::saved);
            register(helper, "luxury_rules_merge", LuxuryGameTests::rulesMerge);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static String key(Component text) {
        return text.getContents() instanceof TranslatableContents contents ? contents.getKey() : text.getString();
    }

    private static NeedsReport.Row row(Settler settler, ServerLevel level, int tier) {
        return settler.getWork().needsReport(level).rows().stream()
                .filter(row -> row.tier() == tier && key(row.name()).equals("civmod.need.luxury")).findFirst().orElseThrow();
    }

    /** The score of the row of tier 3, after the morning check of a day. */
    private static int score(Settler settler, ServerLevel level, long day) {
        settler.getWork().checkNeedsNow(level, day);
        return (Integer) ((TranslatableContents) row(settler, level, 3).detail().getContents()).getArgs()[0];
    }

    /**
     * Meets the luxury need of every tier, for tests about other things. The settler's bed has its foot at {@code FOOT}: a
     * carpet, a light and the quiet bed give 4 points, one possession of each group the other 6. None of them runs out in a test.
     */
    static void satisfy(GameTestHelper helper, Settler settler) {
        put(helper, FOOT.west(), Blocks.CARPET.pick(DyeColor.RED).defaultBlockState());
        put(helper, FOOT.east(), Blocks.TORCH.defaultBlockState());
        satisfied(settler, -1);
    }

    /**
     * {@link #satisfy} without the blocks, for a settler without a bed: the home of 4 points counts as looked at for good, so
     * the settler meets every tier and its luxury supply fetches nothing.
     */
    static void satisfy(Settler settler) {
        satisfied(settler, Long.MAX_VALUE);
    }

    private static void satisfied(Settler settler, long homeSeen) {
        settler.getWork().setLuxury(new Luxury(homeSeen, Set.of(HomePart.CARPET, HomePart.LIGHT, HomePart.BED_SPACING), 0, -1));
        own(settler, Items.GOLD_INGOT, Items.BOOK, Items.CAKE);
    }

    /** Fills the first luxury slots with items that do not run out in a test. */
    private static void own(Settler settler, Item... items) {
        for (int i = 0; i < items.length; i++) {
            ItemStack stack = new ItemStack(items[i]);
            if (!stack.is(Items.GOLD_INGOT)) {
                stack.set(ModDataComponents.LUXURY_LIFE.get(), new LuxuryLife(1000, 0));
            }
            settler.getInventory().setItem(Settler.LUXURY_START + i, stack);
        }
    }

    /** A block on a stone support, at a position relative to the test. */
    static void put(GameTestHelper helper, BlockPos pos, BlockState state) {
        helper.setBlock(pos.below(), Blocks.STONE);
        helper.setBlock(pos, state);
    }

    /** A bare bed with room around gives the spacing points; each kind of furnishing adds one, only once. */
    private static void homeScore(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = NeedTierGameTests.place(helper, new BlockPos(1, 1, 1), ModJobs.LUMBERJACK.get(), 3);
        Settler settler = ClothingNeedGameTests.bedded(helper, jobBlock, 45);
        long day = DayClock.day(level.getOverworldClockTime());

        helper.assertTrue(score(settler, level, day) == 2, "A quiet bed alone: 2");
        helper.assertFalse(row(settler, level, 3).met(), "2 of 3");
        put(helper, FOOT.east(), Blocks.CARPET.pick(DyeColor.RED).defaultBlockState());
        put(helper, FOOT.east(2), Blocks.CARPET.pick(DyeColor.BLUE).defaultBlockState());
        helper.assertTrue(score(settler, level, day + 1) == 3, "Two carpets count once");
        helper.assertTrue(row(settler, level, 3).met() && !row(settler, level, 4).met(), "3 meets tier 3, not tier 4");
        put(helper, FOOT.west(), Blocks.TORCH.defaultBlockState());
        put(helper, FOOT.west(2), Blocks.POTTED_POPPY.defaultBlockState());
        helper.assertTrue(score(settler, level, day + 2) == 5, "Carpet, light, flower and spacing");
        helper.spawn(EntityTypes.ITEM_FRAME, FOOT.south()).setItem(new ItemStack(Items.APPLE), false);
        helper.assertTrue(score(settler, level, day + 3) == 6, "A picture makes the home full");
        helper.assertTrue(row(settler, level, 4).met() && !row(settler, level, 5).met(), "6 meets tier 4, not tier 5");
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    // ---------------------------------------------------------------- the frame and the parts

    /** The settler of the tests: tier 3 with a bare bed, its JobBlock registered. */
    private record Home(Settler settler, BlockPos jobBlock, long day) {
    }

    private static Home home(GameTestHelper helper) {
        BlockPos jobBlock = NeedTierGameTests.place(helper, new BlockPos(1, 1, 1), ModJobs.LUMBERJACK.get(), 3);
        return new Home(ClothingNeedGameTests.bedded(helper, jobBlock, 45), jobBlock, DayClock.day(helper.getLevel().getOverworldClockTime()));
    }

    private static boolean found(Settler settler, HomePart part) {
        return settler.getWork().luxury().home().contains(part);
    }

    /** Looks at the home on the next morning after {@code state} was placed at {@code pos}, then takes the block away. */
    private static boolean counts(GameTestHelper helper, Home home, BlockPos pos, BlockState state, HomePart part, long day) {
        helper.setBlock(pos, state);
        score(home.settler(), helper.getLevel(), home.day() + day);
        helper.setBlock(pos, Blocks.AIR);
        return found(home.settler(), part);
    }

    /** 7 by 7 around the foot of the bed, from one block below it to two above. */
    private static void frameBounds(GameTestHelper helper) {
        Home home = home(helper);
        BlockState light = Blocks.GLOWSTONE.defaultBlockState();
        BlockPos[] inside = {FOOT.east(3), FOOT.west(3), FOOT.north(3).west(3), FOOT.south(3).east(3), FOOT.below().east(), FOOT.above(2)};
        BlockPos[] outside = {FOOT.east(4), FOOT.west(4), FOOT.north(4), FOOT.south(4), FOOT.below(2).east(), FOOT.above(3)};
        long day = 0;
        for (BlockPos pos : inside) {
            helper.assertTrue(counts(helper, home, pos, light, HomePart.LIGHT, day++), "Inside the frame: " + pos);
        }
        for (BlockPos pos : outside) {
            helper.assertFalse(counts(helper, home, pos, light, HomePart.LIGHT, day++), "Outside the frame: " + pos);
        }
        NeedTierGameTests.end(helper, home.settler(), home.jobBlock());
    }

    private static void bed(GameTestHelper helper, BlockPos foot, Direction facing) {
        BlockState bed = Blocks.BED.pick(DyeColor.BLUE).defaultBlockState().setValue(BedBlock.FACING, facing);
        helper.getLevel().setBlock(helper.absolutePos(foot), bed.setValue(BedBlock.PART, BedPart.FOOT), Block.UPDATE_CLIENTS);
        helper.getLevel().setBlock(helper.absolutePos(foot.relative(facing)), bed.setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_CLIENTS);
    }

    /** One other bed in the frame still leaves a quiet place, two do not; half a bed inside is a bed, a whole one outside is none. */
    private static void bedSpacing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        // Wholly outside: foot and head 4 and 5 blocks east of the own bed's foot.
        bed(helper, FOOT.east(5), Direction.WEST);
        bed(helper, FOOT.west(2), Direction.NORTH);
        score(home.settler(), level, home.day());
        helper.assertTrue(found(home.settler(), HomePart.BED_SPACING), "One other bed in the frame");
        // Only its head lies in the frame.
        bed(helper, FOOT.north(3).east(4), Direction.WEST);
        helper.assertTrue(score(home.settler(), level, home.day() + 1) == 0, "Two other beds in the frame: " + home.settler().getWork().luxury());
        NeedTierGameTests.end(helper, home.settler(), home.jobBlock());
    }

    /** An unlit candle, an empty frame and an empty pot do not count; a lit candle, a painting and a flower do. */
    private static void lightPictureFlower(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        put(helper, FOOT.east(), Blocks.CANDLE.defaultBlockState());
        put(helper, FOOT.east(2), Blocks.FLOWER_POT.defaultBlockState());
        ItemFrame frame = helper.spawn(EntityTypes.ITEM_FRAME, FOOT.south());
        score(home.settler(), level, home.day());
        helper.assertTrue(home.settler().getWork().luxury().home().equals(Set.of(HomePart.BED_SPACING)), "Nothing counts: " + home.settler().getWork().luxury());
        frame.discard();
        helper.setBlock(FOOT.east(), Blocks.CANDLE.defaultBlockState().setValue(CandleBlock.LIT, true));
        helper.setBlock(FOOT.east(2), Blocks.POPPY.defaultBlockState());
        helper.spawn(EntityTypes.PAINTING, FOOT.south());
        score(home.settler(), level, home.day() + 1);
        helper.assertTrue(home.settler().getWork().luxury().home().equals(Set.of(HomePart.BED_SPACING, HomePart.LIGHT, HomePart.FLOWER, HomePart.PICTURE)),
                "Lit candle, flower and painting: " + home.settler().getWork().luxury());
        NeedTierGameTests.end(helper, home.settler(), home.jobBlock());
    }

    // ---------------------------------------------------------------- the day

    /** The home is looked at once a day: what is placed later counts from the next morning. */
    private static void dailyLook(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        helper.assertTrue(score(home.settler(), level, home.day()) == 2, "The bare bed");
        put(helper, FOOT.east(), Blocks.TORCH.defaultBlockState());
        helper.assertTrue(score(home.settler(), level, home.day()) == 2, "The same day: as it was at wake-up");
        helper.assertTrue(score(home.settler(), level, home.day() + 1) == 3, "The next morning");
        NeedTierGameTests.end(helper, home.settler(), home.jobBlock());
    }

    /** Without an own bed there is no home, whatever stands around. */
    private static void noBed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = NeedTierGameTests.place(helper, new BlockPos(1, 1, 1), ModJobs.LUMBERJACK.get(), 3);
        Settler settler = NeedTierGameTests.hungry(helper, jobBlock, ModJobs.LUMBERJACK.get(), 45);
        put(helper, FOOT, Blocks.TORCH.defaultBlockState());
        helper.assertTrue(score(settler, level, DayClock.day(level.getOverworldClockTime())) == 0, "No bed: 0");
        helper.assertTrue(row(settler, level, 3).tooltip().getString().contains("No bed of its own"), "The tooltip says why: " + row(settler, level, 3).tooltip().getString());
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    // ---------------------------------------------------------------- the need

    /** The morning check with every other need met. */
    private static void morning(Settler settler, ServerLevel level, long day) {
        settler.getWork().setEntertainment(Entertainment.of(EntertainmentRules.MAX));
        settler.getWork().checkNeedsNow(level, day);
    }

    private static int workLevel(Settler settler) {
        return settler.getWork().effectiveLevel(settler.getJobs().get(0));
    }

    /** Unmet luxury: a grace day, one tier lower, and back once a morning finds enough. */
    private static void tierDropsAndClimbs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        Settler settler = home.settler();
        ClothingNeedGameTests.dressInHighest(settler);
        morning(settler, level, home.day());
        helper.assertTrue(workLevel(settler) == 45 && settler.getWork().needState().inGrace(), "Grace day: " + settler.getWork().needState());
        morning(settler, level, home.day() + 1);
        helper.assertTrue(workLevel(settler) == 40, "Next morning tier 2: " + settler.getWork().needState());
        put(helper, FOOT.east(), Blocks.TORCH.defaultBlockState());
        morning(settler, level, home.day() + 1);
        helper.assertTrue(workLevel(settler) == 40, "The home is looked at in the morning only");
        morning(settler, level, home.day() + 2);
        helper.assertTrue(workLevel(settler) == 45 && !settler.getWork().needState().inGrace(), "Back at once: " + settler.getWork().needState());
        NeedTierGameTests.end(helper, settler, home.jobBlock());
    }

    /** Catch-up looks at the home of each missed day like live play. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        Settler settler = home.settler();
        ClothingNeedGameTests.dressInHighest(settler);
        settler.getWork().setEntertainment(Entertainment.of(EntertainmentRules.MAX));
        put(helper, FOOT.east(), Blocks.TORCH.defaultBlockState());
        long dayStart = Math.floorDiv(level.getOverworldClockTime(), DayClock.DAY_TICKS) * DayClock.DAY_TICKS;
        settler.getWork().setCatchUp(dayStart - 2 * DayClock.DAY_TICKS, dayStart);
        CatchUp.runNow(level, List.of(settler));
        helper.assertTrue(found(settler, HomePart.LIGHT) && settler.getWork().luxury().day() == home.day() - 1,
                "The last missed day was looked at: " + settler.getWork().luxury());
        NeedTierGameTests.end(helper, settler, home.jobBlock());
    }

    /** Possessions count at once, both parts have their cap, and tier 5 needs both. */
    private static void possessions(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        Settler settler = home.settler();
        score(settler, level, home.day());
        own(settler, Items.GOLD_INGOT, Items.BOOK, Items.CAKE);
        helper.assertTrue(row(settler, level, 4).met() && !row(settler, level, 5).met(), "2 from home, at most 6 from possessions");
        settler.getInventory().setItem(Settler.LUXURY_START + 2, ItemStack.EMPTY);
        Luxury luxury = settler.getWork().luxury();
        settler.getWork().setLuxury(new Luxury(luxury.day(), Set.of(HomePart.values()), luxury.possessions(), luxury.aged()));
        helper.assertTrue(row(settler, level, 5).met(), "6 from home and 4 from possessions");
        NeedTierGameTests.end(helper, settler, home.jobBlock());
    }

    /** Luxury counts for the reputation of an inn from tier 3 on. */
    private static void reputation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        Settler settler = home.settler();
        NeedTally bare = settler.getWork().needTally(level);
        settler.getWork().setLuxury(new Luxury(home.day(), Set.of(HomePart.values()), 0, -1));
        NeedTally furnished = settler.getWork().needTally(level);
        helper.assertTrue(furnished.met() == bare.met() + 1 && furnished.total() == bare.total(), "One more need met: " + bare + " then " + furnished);
        NeedTierGameTests.end(helper, settler, home.jobBlock());
    }

    /** A Guard has the need like everyone; a child does not. */
    private static void guardAndChild(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        Settler settler = home.settler();
        settler.addJob(new SettlerJob(ModJobs.GUARD.get(), home.jobBlock().above()));
        morning(settler, level, home.day());
        helper.assertTrue(!row(settler, level, 3).met() && row(settler, level, 3).detail().getString().endsWith("2/3"), "A Guard is asked: " + row(settler, level, 3).detail());
        Settlement settlement = SettlementData.get(level).settlementAt(home.jobBlock()).orElseThrow();
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, new BlockPos(2, 1, 2));
        helper.assertTrue(child.getWork().needsReport(level).rows().stream().noneMatch(row -> key(row.name()).equals("civmod.need.luxury")),
                "No row for a child");
        child.discard();
        NeedTierGameTests.end(helper, settler, home.jobBlock());
    }

    /** The luxury is saved with the settler. */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Home home = home(helper);
        Settler settler = home.settler();
        settler.getWork().setLuxury(new Luxury(7, Set.of(HomePart.CARPET, HomePart.BED_SPACING), 4, 9));
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        settler.saveWithoutId(output);
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        helper.assertTrue(loaded.getWork().luxury().equals(settler.getWork().luxury()), "Loaded: " + loaded.getWork().luxury());
        loaded.discard();
        NeedTierGameTests.end(helper, settler, home.jobBlock());
    }

    /** A data pack changes single values; the rest stays. */
    private static void rulesMerge(GameTestHelper helper) {
        LuxuryRules merged = LuxuryRules.merge(List.of(JsonParser.parseString("{\"home_points\": {\"carpet\": 3}, \"frame_above\": 4}"),
                JsonParser.parseString("{\"tier_3_threshold\": 5}")));
        helper.assertTrue(merged.points(HomePart.CARPET) == 3 && merged.points(HomePart.BED_SPACING) == 2, "Points part by part: " + merged);
        helper.assertTrue(merged.threshold(3) == 5 && merged.threshold(4) == 6 && merged.threshold(2) == 0, "Thresholds: " + merged);
        helper.assertTrue(merged.frame().equals(new LuxuryRules.Frame(3, 1, 4)), "Frame: " + merged);
        LuxuryRules grouped = LuxuryRules.merge(List.of(JsonParser.parseString(
                "{\"possessions\": {\"book\": {\"days\": 0}, \"jewellery\": {\"items\": \"civmod:luxury_jewellery\", \"points\": 1}}}")));
        helper.assertTrue(grouped.possessions().get("book").days() == 0 && grouped.possessions().get("book").points() == 2
                && grouped.possessions().get("jewellery").points() == 1 && grouped.possessions().size() == 4, "Groups: " + grouped.possessions());
        helper.assertTrue(LuxuryRules.merge(List.of()).equals(LuxuryRules.FALLBACK), "No file: the fallback");
        helper.succeed();
    }
}
