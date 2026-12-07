package com.gilfort.civmod.gametest;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.guard.Control;
import com.gilfort.civmod.guard.GuardEffectRules;
import com.gilfort.civmod.guard.GuardEffectRules.ControlRules;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.NeedsReport;
import com.gilfort.civmod.job.SettlerSpeed;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for Control (vault {@code Systems/Needs.md}, "Guards"; spec #415, ticket #419): the work speed it gives, its end at
 * the day change, the catch-up, saving, the line in the Entertainment tooltip and its rules.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ControlGameTests {

    private static final BlockPos JOB_BLOCK = new BlockPos(1, 1, 1);
    /** +200 %. */
    private static final int CONTROL_TRIPLING_THE_SPEED = 100;

    private ControlGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "control_speed", ControlGameTests::speed);
            TestFunctions.register(helper, "control_catch_up", ControlGameTests::catchUp);
            TestFunctions.register(helper, "control_needs_row", ControlGameTests::needsRow);
            TestFunctions.register(helper, "control_saved", ControlGameTests::saved);
            TestFunctions.register(helper, "control_rules_datapack", ControlGameTests::rulesDatapack);
        });
    }

    private static Settler lumberjack(GameTestHelper helper, BlockPos jobBlock) {
        return NeedTierGameTests.hungry(helper, jobBlock, ModJobs.LUMBERJACK.get(), 10);
    }

    /** 2 % per point, added to the Entertainment bonus, until the calendar day changes at 06:00. */
    private static void speed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = NeedTierGameTests.place(helper, JOB_BLOCK, ModJobs.LUMBERJACK.get(), 1);
        Settler settler = lumberjack(helper, jobBlock);
        settler.getWork().setEntertainment(Entertainment.of(10));
        assertSpeed(helper, settler, 1.2, "A new settler has no Control");

        // The last tick of the calendar day.
        ServiceGameTests.setDayTime(level, DayClock.DAY_TICKS - 1);
        settler.getWork().setControl(Control.NONE.add(20, DayClock.day(level)));
        assertSpeed(helper, settler, 1.6, "Entertainment 10 and Control 20 add to +60 %");
        settler.getWork().setControl(settler.getWork().control().add(40, DayClock.day(level)));
        assertSpeed(helper, settler, 2.4, "No cap: 60 points are +120 %");

        // 06:00.
        ServiceGameTests.setDayTime(level, DayClock.DAY_TICKS);
        helper.assertTrue(settler.getWork().control().pointsOn(DayClock.day(level)) == 0, "0 after the day change: " + settler.getWork().control());
        assertSpeed(helper, settler, 1.2, "Only Entertainment is left");
        helper.assertTrue(settler.getWork().control().add(1, DayClock.day(level)).pointsOn(DayClock.day(level)) == 1,
                "Yesterday's points do not come back with a new one");
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    /** A catch-up works faster only on the day the Control is from: a missed day after it counts none. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = CatchUpGameTests.lumberjack(helper, LumberjackGameTests.forceChunks(helper));
        SettlerJob job = settler.getJobs().getFirst();
        // An axe that outlasts the three days.
        ItemStack axe = new ItemStack(Items.STONE_AXE);
        axe.set(DataComponents.MAX_DAMAGE, 100000);
        settler.getInventory().setItem(Settler.BELT_START, axe);
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            // The catch-up needs the scan of the live work.
            if (done[0] || LumberjackGameTests.foundNothing(settler, job)) {
                return;
            }
            done[0] = true;
            long missed = DayClock.day(level) - 1;
            int plain = produced(level, settler, missed);
            settler.getWork().setControl(Control.NONE.add(CONTROL_TRIPLING_THE_SPEED, missed - 1));
            int earlier = produced(level, settler, missed);
            settler.getWork().setControl(Control.NONE.add(CONTROL_TRIPLING_THE_SPEED, missed));
            int controlled = produced(level, settler, missed);
            helper.assertTrue(plain > 0 && earlier < plain * 3 / 2, "Control of the day before counts nothing: " + plain + " then " + earlier);
            helper.assertTrue(controlled > plain * 2, "Control of the simulated day speeds up its work: " + plain + " without, " + controlled + " with");
            settler.discard();
            helper.succeed();
        });
    }

    /** @return what a catch-up of that whole day produces; the drop-off is emptied again */
    private static int produced(ServerLevel level, Settler settler, long day) {
        BlockPos jobBlock = settler.getJobs().getFirst().jobBlock();
        Container dropOff = (Container) level.getBlockEntity(jobBlock);
        int before = count(dropOff) + settler.getWork().buffer(jobBlock).count();
        settler.getWork().setCatchUp(day * DayClock.DAY_TICKS, (day + 1) * DayClock.DAY_TICKS);
        CatchUp.runNow(level, List.of(settler));
        int produced = count(dropOff) + settler.getWork().buffer(jobBlock).count() - before;
        dropOff.clearContent();
        return produced;
    }

    private static int count(Container container) {
        return IntStream.range(0, container.getContainerSize()).map(slot -> container.getItem(slot).getCount()).sum();
    }

    /** The Entertainment row's tooltip has a line with the Control of today and the work speed it gives; Control has no row. */
    private static void needsRow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = NeedTierGameTests.place(helper, JOB_BLOCK, ModJobs.LUMBERJACK.get(), 3);
        Settler settler = NeedTierGameTests.hungry(helper, jobBlock, ModJobs.LUMBERJACK.get(), 45);
        long today = DayClock.day(level);
        int rowsBefore = settler.getWork().needsReport(level).rows().size();
        assertControlLine(helper, settler, "0", "0");
        settler.getWork().setControl(Control.NONE.add(7, today));
        assertControlLine(helper, settler, "7", "14");
        helper.assertTrue(settler.getWork().needsReport(level).rows().size() == rowsBefore, "No row of its own");
        settler.getWork().setControl(Control.NONE.add(7, today - 1));
        assertControlLine(helper, settler, "0", "0");
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    private static void assertControlLine(GameTestHelper helper, Settler settler, String points, String percent) {
        List<NeedsReport.Row> rows = settler.getWork().needsReport(helper.getLevel()).rows().stream()
                .filter(row -> row.name().getContents() instanceof TranslatableContents name && name.getKey().equals("civmod.need.entertainment"))
                .toList();
        helper.assertTrue(rows.size() == 2, "The rows of tiers 2 and 3: " + rows);
        for (NeedsReport.Row row : rows) {
            List<List<String>> lines = row.tooltip().getSiblings().stream()
                    .map(Component::getContents)
                    .filter(contents -> contents instanceof TranslatableContents line && line.getKey().equals("civmod.need.entertainment.tooltip.control"))
                    .map(contents -> Arrays.stream(((TranslatableContents) contents).getArgs()).map(String::valueOf).toList())
                    .toList();
            helper.assertTrue(lines.equals(List.of(List.of(points, percent))), "Control " + points + " gives +" + percent + " %: " + row.tooltip());
        }
    }

    /** The points and their day are saved with the settler; a save without them starts at 0. */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Control control = new Control(23, 12L);
        settler.getWork().setControl(control);

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        settler.saveWithoutId(output);
        CompoundTag tag = output.buildResult();
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        helper.assertTrue(loaded.getWork().control().equals(control), "Saved with the settler: " + loaded.getWork().control());

        tag.remove("control");
        Settler without = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        without.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        helper.assertTrue(without.getWork().control().equals(Control.NONE), "A save without it starts at 0: " + without.getWork().control());
        settler.discard();
        loaded.discard();
        without.discard();
        helper.succeed();
    }

    /** The numbers of Control come from the {@code control} part of the rules file, merged and checked like the Guarded part. */
    private static void rulesDatapack(GameTestHelper helper) {
        ControlRules agreed = new ControlRules(0.02, 0.5, 3.0, 0.1, 5.0, 0.1, 1000, 2);
        helper.assertTrue(GuardEffectRules.get().control().equals(agreed), "The loaded file: " + GuardEffectRules.get());
        helper.assertTrue(merged().control().equals(agreed), "Without a file: " + merged());
        GuardEffectRules rules = merged("{\"control\": {\"speed_per_point\": 0.05, \"trade_size\": 1.0, \"budget_base\": 1, \"budget_per_level\": 0.5}}",
                "{\"guarded\": {\"cap\": 20}}",
                "{\"control\": {\"reach_base\": 8, \"reach_per_level\": 0.2, \"search_interval_ticks\": 200, \"limit_per_settler\": 4}}");
        helper.assertTrue(rules.control().equals(new ControlRules(0.05, 1.0, 1.0, 0.5, 8.0, 0.2, 200, 4)) && rules.guarded().cap() == 20,
                "Packs merge, later values override, missing ones stay: " + rules);
        for (String value : List.of("\"speed_per_point\": -0.01", "\"speed_per_point\": 1.5", "\"trade_size\": -0.5", "\"trade_size\": 11",
                "\"budget_base\": -1", "\"budget_per_level\": -0.1", "\"reach_base\": 65", "\"reach_per_level\": 2",
                "\"search_interval_ticks\": 19", "\"limit_per_settler\": -1")) {
            try {
                merged("{\"control\": {" + value + "}}");
                helper.fail("Out of range: " + value);
            } catch (IllegalStateException expected) {
                // Refused: the loader keeps the fallback.
            }
        }
        helper.succeed();
    }

    private static GuardEffectRules merged(String... files) {
        return GuardEffectRules.merge(Arrays.stream(files).map(JsonParser::parseString).toList());
    }

    private static void assertSpeed(GameTestHelper helper, Settler settler, double expected, String message) {
        double factor = SettlerSpeed.speedFactor(settler.getWork(), helper.getLevel());
        helper.assertTrue(ServiceGameTests.near(factor, expected), message + ": expected " + expected + ", got " + factor);
    }
}
