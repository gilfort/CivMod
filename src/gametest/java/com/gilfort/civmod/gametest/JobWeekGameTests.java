package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobWeek;
import com.gilfort.civmod.settlement.JobWeeks;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementEntry;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.WeekRules;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.util.RandomSource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for good and bad weeks (vault {@code Systems/Resource Collection Jobs.md}): the schedule of a settlement and the yield.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class JobWeekGameTests {

    private static final BlockPos ANCHOR = new BlockPos(2, 1, 2);
    private static final long FOUNDING_DAY = 100L;
    private static final long OBSERVED_DAYS = 2000L;

    private JobWeekGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "job_week_schedule", JobWeekGameTests::schedule);
            register(helper, "job_week_skipped_days", JobWeekGameTests::skippedDays);
            register(helper, "job_week_morning", JobWeekGameTests::morning);
            register(helper, "job_week_rules", JobWeekGameTests::rules);
            register(helper, "job_week_catch_up", JobWeekGameTests::catchUp);
            register(helper, "job_week_live", JobWeekGameTests::live);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static List<Job> weekJobs() {
        return List.of(ModJobs.LUMBERJACK.get(), ModJobs.GATHERER.get(), ModJobs.PLANTATION_FARMER.get(), ModJobs.VEGGY_FARMER.get(),
                ModJobs.BEEKEEPER.get(), ModJobs.FISHERMAN.get(), ModJobs.ANIMAL_FARMER.get());
    }

    private static Settlement founded(GameTestHelper helper, SettlementData data) {
        Settlement settlement = SettlementManager.placeCenter(data, helper.absolutePos(ANCHOR), ModJobs.ADMINISTRATOR.get(), 1, Races.HUMAN,
                helper.getLevel().getGameTime(), RandomSource.create(0L), SettlementManager.Listener.NONE).settlement().orElseThrow();
        data.foundingDay(settlement, FOUNDING_DAY);
        return settlement;
    }

    /** The weeks of every Job, read day by day as they run. */
    private static Map<Job, List<JobWeek>> observed(SettlementData data, Settlement settlement, RandomSource random) {
        Map<Job, List<JobWeek>> weeks = new LinkedHashMap<>();
        for (Job job : weekJobs()) {
            weeks.put(job, new ArrayList<>());
        }
        for (long day = FOUNDING_DAY; day < FOUNDING_DAY + OBSERVED_DAYS; day++) {
            for (Job job : weekJobs()) {
                List<JobWeek> own = weeks.get(job);
                JobWeeks.running(data, settlement, job, day, random)
                        .filter(week -> !own.contains(week))
                        .ifPresent(own::add);
            }
        }
        return weeks;
    }

    private static void schedule(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = founded(helper, data);
        RandomSource random = RandomSource.create(1L);
        int good = 0;
        int all = 0;
        List<List<Long>> starts = new ArrayList<>();
        for (Map.Entry<Job, List<JobWeek>> entry : observed(data, settlement, random).entrySet()) {
            Job job = entry.getKey();
            List<JobWeek> weeks = entry.getValue();
            helper.assertTrue(weeks.size() > 40, "Weeks of " + job.id() + ": " + weeks.size());
            long first = weeks.getFirst().startDay() - FOUNDING_DAY;
            helper.assertTrue(first >= 20 && first <= 30, "First week after the founding: " + first);
            for (int i = 0; i < weeks.size(); i++) {
                JobWeek week = weeks.get(i);
                long length = week.endDay() - week.startDay();
                helper.assertTrue(length >= 5 && length <= 10, "Length: " + length);
                helper.assertTrue(Math.abs(week.chance()) == 0.25 && week.chance() > 0 == week.good(), "Chance: " + week);
                if (i > 0) {
                    long gap = week.startDay() - weeks.get(i - 1).endDay();
                    helper.assertTrue(gap >= 20 && gap <= 30, "Gap: " + gap);
                }
                good += week.good() ? 1 : 0;
                all++;
            }
            starts.add(weeks.stream().map(JobWeek::startDay).toList());
        }
        helper.assertTrue(starts.stream().distinct().count() == starts.size(), "Every Job draws on its own");
        double share = (double) good / all;
        helper.assertTrue(share > 0.57 && share < 0.77, "Two of three are good: " + share);
        helper.assertTrue(JobWeeks.running(data, settlement, ModJobs.MINER.get(), FOUNDING_DAY + 25, random).isEmpty(), "No weeks for the Miner");
        helper.succeed();
    }

    /** Skipped days get their Chronicle lines; a clock set back and a save do not repeat them. */
    private static void skippedDays(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = founded(helper, data);
        RandomSource random = RandomSource.create(2L);
        JobWeeks.advance(data, settlement, FOUNDING_DAY, random);
        helper.assertTrue(lines(settlement).isEmpty(), "No week yet: " + lines(settlement));

        JobWeeks.advance(data, settlement, FOUNDING_DAY + 100, random);
        List<SettlementEntry> written = lines(settlement);
        helper.assertTrue(written.size() >= 2 * weekJobs().size(), "Every week passed has its line: " + written);
        helper.assertTrue(written.stream().allMatch(line -> line.params().size() == 2), "Job and length: " + written);

        var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        SettlementData loaded = SettlementData.CODEC.parse(ops, SettlementData.CODEC.encodeStart(ops, data).getOrThrow()).getOrThrow();
        Settlement reloaded = loaded.settlement(settlement.id()).orElseThrow();
        JobWeeks.advance(loaded, reloaded, FOUNDING_DAY + 50, random);
        JobWeeks.advance(loaded, reloaded, FOUNDING_DAY + 100, random);
        helper.assertTrue(lines(reloaded).equals(written), "Nothing twice: " + lines(reloaded));
        for (long day = FOUNDING_DAY + 90; day <= FOUNDING_DAY + 100; day++) {
            List<JobWeek> before = JobWeeks.running(data, settlement, day, random);
            helper.assertTrue(JobWeeks.running(loaded, reloaded, day, random).equals(before), "Saved weeks of day " + day + ": " + before);
        }
        helper.succeed();
    }

    /** The morning of a settlement writes the weeks that started. */
    private static void morning(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        long today = DayClock.day(level);
        TestSettlements.foundedOn(settlement, today);
        SettlementWorld.morning(level, today);
        helper.assertTrue(lines(settlement).isEmpty(), "No week yet: " + lines(settlement));
        SettlementWorld.morning(level, today + 40);
        helper.assertTrue(lines(settlement).size() >= weekJobs().size(), "Every Job had its first week: " + lines(settlement));
        helper.succeed();
    }

    /** Numbers are replaced by a later file, Jobs add up, and a minimum above its maximum is refused. */
    private static void rules(GameTestHelper helper) {
        WeekRules merged = WeekRules.merge(List.of(JsonParser.parseString("{\"max_days\": 7, \"jobs\": {\"addon:herbalist\": true}}"),
                JsonParser.parseString("{\"jobs\": {\"civmod:fisherman\": false}}")));
        helper.assertTrue(merged.maxDays() == 7 && merged.minDays() == 5, "A missing value keeps the default: " + merged);
        helper.assertTrue(merged.jobs().get(Identifier.parse("addon:herbalist")) && !merged.jobs().get(ModJobs.FISHERMAN.getId())
                && merged.jobs().get(ModJobs.LUMBERJACK.getId()), "Jobs add up: " + merged.jobs());
        try {
            WeekRules.merge(List.of(JsonParser.parseString("{\"min_days\": 11}")));
            helper.fail("A minimum above its maximum is refused");
        } catch (IllegalArgumentException expected) {
            helper.succeed();
        }
    }

    // ---------------------------------------------------------------- yield

    /** A forced week of the Lumberjack: with a chance of 1 every stack is doubled, with -1 every stack is lost. */
    private static JobWeek week(long startDay, boolean good) {
        return new JobWeek(ModJobs.LUMBERJACK.getId(), startDay, startDay + 1, good, good ? 1.0 : -1.0);
    }

    /** A missed day has the week of that day, not the one of today. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        BlockPos jobBlock = settler.getJobs().getFirst().jobBlock();
        Settlement settlement = SettlementData.get(level).settlementAt(jobBlock).orElseThrow();
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0] || LumberjackGameTests.foundNothing(settler, settler.getJobs().getFirst())) {
                return;
            }
            done[0] = true;
            long today = DayClock.day(level);
            long missed = today - 1;
            Container container = (Container) level.getBlockEntity(jobBlock);

            TestSettlements.weeks(settlement, week(missed, true), week(today, false));
            simulate(level, settler, missed);
            Map<Item, Integer> yield = contents(container);
            helper.assertFalse(yield.isEmpty(), "Wood of the missed day");
            helper.assertTrue(yield.values().stream().allMatch(count -> count % 2 == 0), "Every stack doubled: " + yield);
            helper.assertTrue(settler.getWork().buffer(jobBlock).count() == 0, "All delivered");

            TestSettlements.weeks(settlement, week(missed, false), week(today, true));
            long exp = exp(settler);
            simulate(level, settler, missed);
            helper.assertTrue(contents(container).equals(yield), "Every stack lost: " + contents(container));
            helper.assertTrue(exp(settler) > exp, "The work still gives EXP");

            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
            helper.succeed();
        });
    }

    /** Live play reads the week of today. */
    private static void live(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        BlockPos jobBlock = settler.getJobs().getFirst().jobBlock();
        Settlement settlement = SettlementData.get(level).settlementAt(jobBlock).orElseThrow();
        TestSettlements.weeks(settlement, week(DayClock.day(level), false));
        long exp = exp(settler);
        helper.succeedWhen(() -> {
            helper.assertTrue(exp(settler) > exp, "Rolls made");
            Container container = (Container) level.getBlockEntity(jobBlock);
            helper.assertTrue(contents(container).isEmpty() && settler.getWork().buffer(jobBlock).count() == 0, "Nothing gained");
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    /** Catches the settler up on one whole day. */
    private static void simulate(ServerLevel level, Settler settler, long day) {
        settler.getWork().setCatchUp(day * DayClock.DAY_TICKS, (day + 1) * DayClock.DAY_TICKS);
        CatchUp.runNow(level, List.of(settler));
    }

    private static Map<Item, Integer> contents(Container container) {
        Map<Item, Integer> contents = new HashMap<>();
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty()) {
                contents.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        }
        return contents;
    }

    private static long exp(Settler settler) {
        var skill = settler.getSkills().get(ModJobs.LUMBERJACK.get());
        return 1000L * skill.level() + skill.exp();
    }

    private static List<SettlementEntry> lines(Settlement settlement) {
        return settlement.chronicle().stream().filter(line -> line.type().getPath().endsWith("_week")).toList();
    }
}
