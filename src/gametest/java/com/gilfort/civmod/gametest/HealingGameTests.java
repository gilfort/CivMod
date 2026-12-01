package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of natural healing (vault {@code Systems/Health.md}, spec #357, ticket #359): one health per in-game hour while the
 * settler is not hungry, twice as much asleep in the own bed, none below 30 % health, and the same for the hours of a catch-up.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class HealingGameTests {

    private static final BlockPos SPOT = new BlockPos(2, 1, 2);
    private static final long HOUR = DayClock.HOUR_TICKS;
    private static final long MORNING = 8 * HOUR;
    /** 06:00, where the awake day of a catch-up starts. */
    private static final long DAY_START = 6 * HOUR;

    private HealingGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "settler_healing_one_health_per_hour_when_fed", HealingGameTests::healsPerHour);
            register(helper, "settler_healing_none_while_hungry", HealingGameTests::noHealingWhileHungry);
            register(helper, "settler_healing_none_for_severe_injury", HealingGameTests::severeDoesNotHeal);
            register(helper, "settler_healing_doubles_in_own_bed", HealingGameTests::bedDoublesHealing);
            register(helper, "settler_healing_catches_up_missed_hours", HealingGameTests::catchUpHeals);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A fed, homeless settler that stands still, with the given health. */
    private static Settler settler(GameTestHelper helper, float health) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 at = Vec3.atBottomCenterOf(helper.absolutePos(SPOT));
        settler.snapTo(at.x, at.y, at.z, 0.0F, 0.0F);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.getFood().setLevel(20);
        settler.setHealth(health);
        return settler;
    }

    /** The clock stands at this time of the day and the settler decides once. */
    private static void decideAt(ServerLevel level, Settler settler, long dayTime) {
        ServiceGameTests.setDayTime(level, dayTime);
        settler.getWork().decideNow(level);
    }

    // ---------------------------------------------------------------- live healing

    /** One health per in-game hour, once per hour however often the settler decides. */
    private static void healsPerHour(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper, 10.0F);
        decideAt(level, settler, MORNING);
        helper.assertTrue(settler.getHealth() == 10.0F, "The first look sets the hour, nothing heals yet: " + settler.getHealth());
        decideAt(level, settler, MORNING + HOUR);
        helper.assertTrue(settler.getHealth() == 11.0F, "One hour later: 11 health, got " + settler.getHealth());
        decideAt(level, settler, MORNING + HOUR + HOUR / 2);
        helper.assertTrue(settler.getHealth() == 11.0F, "Within the same hour nothing more: " + settler.getHealth());
        decideAt(level, settler, MORNING + 2 * HOUR);
        helper.assertTrue(settler.getHealth() == 12.0F, "The next hour: 12 health, got " + settler.getHealth());
        settler.discard();
        helper.succeed();
    }

    /** A hungry settler (no food level, no meal, no food point) does not heal; it heals again once fed. */
    private static void noHealingWhileHungry(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper, 10.0F);
        decideAt(level, settler, MORNING);
        settler.getFood().setLevel(0);
        decideAt(level, settler, MORNING + HOUR);
        helper.assertTrue(settler.getHealth() == 10.0F, "Hungry: no healing, got " + settler.getHealth());
        settler.getFood().setLevel(20);
        decideAt(level, settler, MORNING + 2 * HOUR);
        helper.assertTrue(settler.getHealth() == 11.0F, "Fed again: it heals, got " + settler.getHealth());
        settler.discard();
        helper.succeed();
    }

    /** Below 30 % nothing heals; the edge is strict: 6 of 20 heals, 5 does not. */
    private static void severeDoesNotHeal(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler five = settler(helper, 5.0F);
        Settler six = settler(helper, 6.0F);
        decideAt(level, five, MORNING);
        decideAt(level, six, MORNING);
        decideAt(level, five, MORNING + HOUR);
        decideAt(level, six, MORNING + HOUR);
        helper.assertTrue(five.getHealth() == 5.0F, "5 of 20 is a severe injury and stays: " + five.getHealth());
        helper.assertTrue(six.getHealth() == 7.0F, "6 of 20 heals: " + six.getHealth());
        five.discard();
        six.discard();
        helper.succeed();
    }

    /** Asleep in its own bed a settler heals two health an hour. */
    private static void bedDoublesHealing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = WakeUpGameTests.sleeper(helper, true);
        settler.getFood().setLevel(20);
        long night = level.getOverworldClockTime();
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.isSleeping() && !settler.isSleepingWithoutBed(), "Sleeps in its bed"))
                .thenExecute(() -> {
                    settler.setHealth(10.0F);
                    ServiceGameTests.setDayTime(level, DayClock.dayTime(night) + HOUR);
                    settler.getWork().decideNow(level);
                    helper.assertTrue(settler.getHealth() == 12.0F, "Two health in one hour asleep: " + settler.getHealth());
                    WakeUpGameTests.cleanUp(helper, settler);
                })
                .thenSucceed();
    }

    // ---------------------------------------------------------------- catch-up

    /** 8 health and 6 missed hours of the awake day give 14. */
    private static void catchUpHeals(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.LUMBERJACK_BLOCK.get());
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(helper.absolutePos(new BlockPos(1, 1, 1))).orElseThrow();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 at = Vec3.atBottomCenterOf(helper.absolutePos(SPOT));
        settler.snapTo(at.x, at.y, at.z, 0.0F, 0.0F);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.joinSettlement(data, settlement);
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
        settler.setHealth(8.0F);
        long dayStart = DayClock.day(level) * DayClock.DAY_TICKS;
        ServiceGameTests.setDayTime(level, 12 * HOUR);
        settler.getWork().setCatchUp(dayStart + DAY_START, dayStart + 12 * HOUR);
        CatchUp.runNow(level, List.of(settler));
        helper.assertTrue(settler.getHealth() == 14.0F, "8 health and 6 missed hours give 14: " + settler.getHealth());
        settler.discard();
        forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        helper.succeed();
    }
}
