package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.StudyMaterial;
import com.gilfort.civmod.job.StudyMaterials;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WritableBookContent;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Researcher (vault {@code Jobs/Researcher.md}, ticket #540): studying at the desk, live and caught up.
 * The test data adds two study materials whose keep chance is certain: a nether brick (3 EXP, always used up) and a brick
 * (7 EXP, always kept).
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ResearcherGameTests {

    private static final BlockPos DESK = new BlockPos(1, 1, 1);
    private static final BlockPos TEACHERS_DESK = new BlockPos(5, 1, 1);
    private static final long DAY = 24_000L;
    /** Ticks after which a study action that takes 20 s cannot be over yet. */
    private static final int BEFORE_FIRST_ITEM = 300;

    private ResearcherGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "researcher_materials", ResearcherGameTests::materials);
            register(helper, "researcher_best_first", ResearcherGameTests::bestFirst);
            register(helper, "researcher_leaves_written_book", ResearcherGameTests::leavesWrittenBook);
            register(helper, "researcher_flat_exp_beside_research", ResearcherGameTests::flatExpBesideResearch);
            register(helper, "researcher_next_job", ResearcherGameTests::nextJob);
            register(helper, "researcher_catch_up", ResearcherGameTests::catchUp);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** The shipped materials: their order, EXP and keep chance over the skill. */
    private static void materials(GameTestHelper helper) {
        List<StudyMaterial> shipped = StudyMaterials.all().subList(0, 3);
        check(helper, shipped.get(0), Items.WRITABLE_BOOK, 15, 0.25, 0.50);
        check(helper, shipped.get(1), Items.BOOK, 5, 0.10, 0.20);
        check(helper, shipped.get(2), Items.PAPER, 1, 0.05, 0.10);
        helper.succeed();
    }

    private static void check(GameTestHelper helper, StudyMaterial material, Item item, int exp, double atSkill1, double atSkill100) {
        helper.assertTrue(material.item() == item && material.exp() == exp, "Order and EXP: " + material);
        helper.assertTrue(Math.abs(material.keepChance(1) - atSkill1) < 1.0E-9, "Keep chance at skill 1: " + material);
        helper.assertTrue(Math.abs(material.keepChance(100) - atSkill100) < 1.0E-9, "Keep chance at skill 100: " + material);
        double middle = atSkill1 + (atSkill100 - atSkill1) * 33 / 99;
        helper.assertTrue(Math.abs(material.keepChance(34) - middle) < 1.0E-9, "Keep chance rises linearly: " + material);
    }

    /** After 20 s, one book and quill is studied first, for 15 EXP on a level 5 desk. */
    private static void bestFirst(GameTestHelper helper) {
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = researcher(helper, new ItemStack(Items.PAPER), new ItemStack(Items.BOOK), new ItemStack(Items.WRITABLE_BOOK));
        setDeskLevel(helper, 5);
        settler.getWork().decideNow(helper.getLevel());
        helper.runAfterDelay(BEFORE_FIRST_ITEM, () -> helper.assertTrue(skill(settler).equals(SettlerSkills.Skill.START),
                "Nothing studied yet: " + skill(settler)));
        helper.succeedWhen(() -> {
            helper.assertTrue(skill(settler).exp() == 15, "Researcher EXP: " + skill(settler));
            ShownJobGameTests.assertShows(helper, settler, ModJobs.RESEARCHER.get());
            helper.assertTrue(held(helper, Items.PAPER) == 1 && held(helper, Items.BOOK) == 1, "Only the best material is studied");
            done(helper, settler, forced);
        });
    }

    /** A book and quill someone wrote in is no material. */
    private static void leavesWrittenBook(GameTestHelper helper) {
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        ItemStack written = new ItemStack(Items.WRITABLE_BOOK);
        written.set(DataComponents.WRITABLE_BOOK_CONTENT, new WritableBookContent(List.of(Filterable.passThrough("My notes"))));
        Settler settler = researcher(helper, written, new ItemStack(Items.PAPER));
        settler.getWork().decideNow(helper.getLevel());
        helper.succeedWhen(() -> {
            helper.assertTrue(skill(settler).exp() == 1, "The paper is studied: " + skill(settler));
            helper.assertTrue(held(helper, Items.WRITABLE_BOOK) == 1, "The written book stays");
            done(helper, settler, forced);
        });
    }

    /** A chosen improvement of the Researcher job takes none of the study EXP, only the share on top (ticket #542). */
    private static void flatExpBesideResearch(GameTestHelper helper) {
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = researcher(helper, new ItemStack(Items.NETHER_BRICK));
        helper.assertTrue(settler.getImprovements().choose(ModJobs.RESEARCHER.get(), Optional.of(Improvements.HEARTY_WORKER)), "Researched");
        settler.getWork().decideNow(helper.getLevel());
        helper.succeedWhen(() -> {
            helper.assertTrue(skill(settler).exp() == 3, "Researcher EXP: " + skill(settler));
            SettlerImprovements.Progress progress = settler.getImprovements()
                    .progress(ModJobs.RESEARCHER.get(), Improvements.HEARTY_WORKER);
            helper.assertTrue(progress.exp() == 1 && progress.carry() == 50, "The share of 1.5: " + progress);
            done(helper, settler, forced);
        });
    }

    /** Without material the settler goes to its next job. */
    private static void nextJob(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = researcher(helper);
        TestSettlements.setBlock(helper, TEACHERS_DESK, ModBlocks.TEACHERS_DESK.get());
        BlockPos teachersDesk = helper.absolutePos(TEACHERS_DESK);
        helper.assertTrue(SettlementWorld.assign(level, teachersDesk, settler, ModJobs.TEACHER.get()) == JobAssignments.AssignResult.OK,
                "Teacher assigned");
        settler.getWork().decideNow(level);
        JobStatus researcher = settler.getWork().status(helper.absolutePos(DESK));
        helper.assertTrue(researcher == JobStatus.MISSING_INPUTS, "Researcher status: " + researcher);
        helper.assertTrue(settler.getWork().recentThoughts()
                            .contains(new ThoughtBubble.Show(settler.getId(), ThoughtBubble.MISSING_INPUTS, Items.PAPER, true)),
                "Paper in the bubble: " + settler.getWork().recentThoughts());
        helper.assertTrue(settler.getWork().status(teachersDesk) == JobStatus.TEACHING, "Teaches instead");
        done(helper, settler, forced);
        helper.succeed();
    }

    /** A missed day studies as live work does: used material is gone, kept material is studied again and again. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = researcher(helper, new ItemStack(Items.NETHER_BRICK, 3), new ItemStack(Items.BRICK));
        long clock = level.getOverworldClockTime();
        settler.getWork().setCatchUp(clock - DAY, clock);
        CatchUp.runNow(level, List.of(settler));
        helper.assertTrue(held(helper, Items.NETHER_BRICK) == 0, "Used up: " + held(helper, Items.NETHER_BRICK));
        helper.assertTrue(held(helper, Items.BRICK) == 1, "Kept");
        // 3 x 3 EXP alone would not reach level 2: the kept brick was studied many times.
        helper.assertTrue(skill(settler).level() > 3, "Skill after a day: " + skill(settler));
        helper.assertFalse(settler.getWork().hasPendingCatchUp(), "Nothing pending afterwards");
        done(helper, settler, forced);
        helper.succeed();
    }

    /** A fed Researcher next to its desk on a stone floor, the desk holding these stacks. */
    static Settler researcher(GameTestHelper helper, ItemStack... material) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        TestSettlements.setBlock(helper, DESK, ModBlocks.RESEARCHER_BLOCK.get());
        BlockPos desk = helper.absolutePos(DESK);
        Settler settler = GathererGameTests.settler(helper, desk, new BlockPos(2, 1, 2), "Scholar");
        settler.getFood().setLevel(20);
        settler.getFood().setMorningDay(Math.floorDiv(level.getOverworldClockTime(), DAY));
        helper.assertTrue(SettlementWorld.assign(level, desk, settler, ModJobs.RESEARCHER.get()) == JobAssignments.AssignResult.OK,
                "Researcher assigned");
        Container container = (Container) level.getBlockEntity(desk);
        for (int slot = 0; slot < material.length; slot++) {
            container.setItem(slot, material[slot]);
        }
        return settler;
    }

    /** Sets the desk level on the block as well, which otherwise puts its own level back into the settlement. */
    static void setDeskLevel(GameTestHelper helper, int level) {
        helper.getBlockEntity(DESK, JobBlockEntity.class).setJobLevel(level);
        SettlementManager.setLevel(SettlementData.get(helper.getLevel()), helper.absolutePos(DESK), level, SettlementManager.Listener.NONE);
    }

    static SettlerSkills.Skill skill(Settler settler) {
        return settler.getSkills().get(ModJobs.RESEARCHER.get());
    }

    static int held(GameTestHelper helper, Item item) {
        Container container = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(DESK));
        return container.countItem(item);
    }

    static void done(GameTestHelper helper, Settler settler, List<long[]> forced) {
        settler.discard();
        forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
    }
}
