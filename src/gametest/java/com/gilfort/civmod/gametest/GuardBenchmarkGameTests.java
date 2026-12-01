package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.debug.CivProfiler;
import com.gilfort.civmod.debug.GuardBenchmark;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * The Guard benchmark (vault {@code Jobs/Guard.md}, "Benchmark (G5)"): Guards, civilians and monsters on an arena, in which the
 * monsters go for the settlers, the civilians flee and the help call runs (spec #357). {@code benchmark_guards} is the long run
 * and only runs on the user's request, like {@code benchmark_smoke}. It logs what it measured: the profiler sections and how many
 * monsters were killed and how many Guards and civilians died and were replaced, so the arena kept its scale the whole time.
 * <p>
 * {@code guard_benchmark_builds} runs the same builder at a tiny scale, so the builder stays working. It waits for the state it
 * checks, not for a fixed time: a monster went for a settler and the Guards killed {@value #KILLS_NEEDED}. Its test environment
 * ({@code civmod:guard_benchmark}) is its own clock batch, so that no test that moves the world clock moves it under the Clerks.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardBenchmarkGameTests {

    /** The long run, in ticks: the report is written just before the test ends (2 minutes). */
    private static final int RUN_TICKS = 2380;
    /** The tiny run gives up after this many ticks (a minute) if the state it waits for does not come; the test's max_ticks is a little more. */
    private static final int SMALL_RUN_LIMIT_TICKS = 1180;
    /** The kills the tiny run waits for. */
    private static final int KILLS_NEEDED = 2;
    /** The monsters and the replacements are topped up this often (ticks). */
    private static final int TOP_UP_TICKS = 20;
    /** The tiny run looks at the arena this often (ticks). */
    private static final int WATCH_TICKS = 5;
    /** Blocks between the test origin and the corner of the arena: its margin, and a little more. */
    private static final int OFFSET = 16;
    private static final int GROUND_Y = 4;

    /** The tiny scale: two Guards, two civilians, four monsters. */
    private static final GuardBenchmark.Scale SMALL = new GuardBenchmark.Scale(2, 2, 4);

    private GuardBenchmarkGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("benchmark_guards")),
                    (Consumer<GameTestHelper>) GuardBenchmarkGameTests::longRun);
            helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("guard_benchmark_builds")),
                    (Consumer<GameTestHelper>) GuardBenchmarkGameTests::smallRun);
        });
    }

    /**
     * Builds the arena and the settlement and checks that everything joined. The chunks of the arena stay forced until the
     * returned list is released, because settlers only work in entity-ticking chunks.
     */
    private static Arena build(GameTestHelper helper, GuardBenchmark.Scale scale) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(OFFSET, GROUND_Y, OFFSET));
        GuardBenchmark benchmark = new GuardBenchmark(level, origin, scale);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(OFFSET + benchmark.edge(), 0, OFFSET + benchmark.edge()));
        int spawned = benchmark.build();
        helper.assertTrue(spawned == scale.guards(), scale.guards() + " Guards expected, got " + spawned);
        helper.assertTrue(benchmark.civilians().size() == scale.civilians(), scale.civilians() + " civilians expected, got " + benchmark.civilians().size());
        Settlement settlement = SettlementData.get(level).settlementAt(origin).orElseThrow();
        helper.assertTrue(settlement.connectedCount() == settlement.blocks().size(), "Everything joined the settlement: " + settlement.connectedCount() + " of "
                + settlement.blocks().size());
        return new Arena(benchmark, forced);
    }

    /** The arena of a test and the chunks it forced. */
    private record Arena(GuardBenchmark benchmark, List<long[]> forced) {

        /** Removes everything of the arena and lets the chunks go. */
        void close(ServerLevel level) {
            benchmark.finish();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        }
    }

    /**
     * The long run: lets the arena run for two minutes and logs the profiler report ("[benchmark]" lines, which
     * {@code scripts/gametest.sh} prints) and the counts of kills and losses.
     */
    private static void longRun(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Arena arena = build(helper, GuardBenchmark.Scale.BASELINE);
        GuardBenchmark benchmark = arena.benchmark();
        helper.onEachTick(() -> {
            if (level.getGameTime() % TOP_UP_TICKS == 0) {
                benchmark.topUp();
            }
        });
        helper.runAtTickTime(RUN_TICKS, () -> {
            GuardBenchmark.Scale scale = benchmark.scale();
            long killed = benchmark.monstersSpawned() - benchmark.monstersAlive();
            CivProfiler.report().forEach(line -> CivMod.LOGGER.info("[benchmark] {}", line));
            CivMod.LOGGER.info("[benchmark] Monsters attack settlers: {} Guards, {} civilians, {} monsters at a time, {} monsters spawned, {} killed, "
                    + "{} Guards and {} civilians died and were replaced, in {} s", scale.guards(), scale.civilians(), scale.monsters(),
                    benchmark.monstersSpawned(), killed, benchmark.guardsLost(), benchmark.civiliansLost(), RUN_TICKS / 20);
            arena.close(level);
            helper.succeed();
        });
    }

    /**
     * The quick check of the builder: the Guards, the Clerks and the posts joined the settlement, a monster went for a settler
     * and the Guards killed monsters although the settlers lose Guards now. A Guard or a civilian that dies is replaced, so the
     * arena keeps running until the state is there; it ends as soon as it is.
     */
    private static void smallRun(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Arena arena = build(helper, SMALL);
        GuardBenchmark benchmark = arena.benchmark();
        boolean[] seenAttack = {false};
        boolean[] done = {false};
        helper.onEachTick(() -> {
            long now = level.getGameTime();
            if (done[0]) {
                return;
            }
            if (now % TOP_UP_TICKS == 0) {
                benchmark.topUp();
            }
            if (now % WATCH_TICKS == 0) {
                seenAttack[0] |= benchmark.monsterGoesForSettler();
                if (seenAttack[0] && killed(benchmark) >= KILLS_NEEDED) {
                    done[0] = true;
                    arena.close(level);
                    helper.succeed();
                }
            }
        });
        helper.runAtTickTime(SMALL_RUN_LIMIT_TICKS, () -> {
            if (!done[0]) {
                done[0] = true;
                String state = "Monsters went for a settler: " + seenAttack[0] + ", killed: " + killed(benchmark) + " of " + benchmark.monstersSpawned()
                        + ", Guards lost: " + benchmark.guardsLost() + ", civilians lost: " + benchmark.civiliansLost();
                arena.close(level);
                helper.fail("The arena did not come to the state in time. " + state);
            }
        });
    }

    private static long killed(GuardBenchmark benchmark) {
        return benchmark.monstersSpawned() - benchmark.monstersAlive();
    }
}
