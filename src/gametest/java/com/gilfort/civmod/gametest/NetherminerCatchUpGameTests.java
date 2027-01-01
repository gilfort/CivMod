package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for the Netherminer in missed time and across saving. */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class NetherminerCatchUpGameTests {

    private NetherminerCatchUpGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "netherminer_catch_up", NetherminerCatchUpGameTests::offlineDays);
            register(helper, "netherminer_catch_up_severe", NetherminerCatchUpGameTests::severe);
            register(helper, "netherminer_catch_up_mid_day", NetherminerCatchUpGameTests::midDay);
            register(helper, "netherminer_trip_saved", NetherminerCatchUpGameTests::saved);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A Netherminer with food enough for some days. */
    private static Settler netherminer(GameTestHelper helper, String name) {
        Settler settler = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, name);
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
        // A day of work wears out a stone pickaxe: a second one for the second day.
        settler.getInventory().setItem(Settler.BELT_START + 1, new ItemStack(Items.STONE_PICKAXE));
        return settler;
    }

    private static void potions(Settler settler, int count) {
        for (int i = 1; i <= count; i++) {
            settler.getInventory().setItem(Settler.POCKETS_START + i, PotionContents.createItemStack(Items.POTION, Potions.LONG_FIRE_RESISTANCE));
        }
    }

    /** The start (06:00) of the day that is {@code days} after today. */
    private static long morning(ServerLevel level, int days) {
        return (DayClock.day(level.getOverworldClockTime()) + days) * DayClock.DAY_TICKS;
    }

    private static Container dropOff(GameTestHelper helper) {
        BlockPos jobBlock = helper.absolutePos(NetherminerGameTests.FIRST_BLOCK);
        return (Container) helper.getLevel().getBlockEntity(jobBlock);
    }

    /** @return how many things of the Nether lie in the drop-off */
    private static int delivered(GameTestHelper helper) {
        Container dropOff = dropOff(helper);
        return NetherminerGameTests.NETHER_ITEMS.stream().mapToInt(dropOff::countItem).sum();
    }

    /**
     * Each missed day is a trip: its finds lie in the drop-off, each hour rolls for damage, potions are drunk as live (two
     * long ones for the more than eight hits of each day) and the pickaxe wears. Nobody is left behind the portal, and today's trip is used up.
     */
    private static void offlineDays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = netherminer(helper, "Absent");
        potions(settler, 5);
        settler.getWork().forceNetherDamage(1);
        settler.getWork().setCatchUp(morning(level, 0), morning(level, 1) + 14_000L);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertFalse(settler.getWork().hasPendingCatchUp(), "Caught up"))
                .thenExecute(() -> {
                    Container dropOff = dropOff(helper);
                    int bottles = dropOff.countItem(Items.GLASS_BOTTLE);
                    int finds = delivered(helper);
                    helper.assertTrue(finds >= 20, "Finds of two days: " + finds);
                    helper.assertTrue(bottles == 4 && settler.getInventory().countItem(Items.POTION) == 1,
                            "Two long potions a day: " + bottles + " bottle(s), " + settler.getInventory().countItem(Items.POTION) + " left");
                    helper.assertTrue(settler.getHealth() < settler.getMaxHealth(), "Hurt: " + settler.getHealth());
                    ItemStack first = settler.getInventory().getItem(Settler.BELT_START);
                    helper.assertTrue(first.isEmpty() || first.getDamageValue() > 0, "The pickaxe wears");
                    helper.assertTrue(!settler.getWork().isInNether() && !settler.isInvisible(), "At home");
                })
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertFalse(settler.getWork().isInNether(), "No second trip today");
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** Severely injured in missed time it comes back with its finds and stays home that day. */
    private static void severe(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = netherminer(helper, "Mauled");
        settler.getWork().forceNetherDamage(4);
        settler.getWork().setCatchUp(morning(level, 0), morning(level, 0) + 14_000L);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertFalse(settler.getWork().hasPendingCatchUp(), "Caught up"))
                .thenExecute(() -> {
                    helper.assertTrue(settler.getHealth() == settler.getMaxHealth() - 16, "Four hits, then home: " + settler.getHealth());
                    helper.assertTrue(!settler.getWork().isInNether() && !settler.isInvisible(), "At home");
                    helper.assertTrue(delivered(helper) > 0 && NetherminerGameTests.buffered(helper, settler) == 0,
                            "Its finds are delivered");
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /**
     * Missed time that ends during the working day leaves it behind the portal, where it will reappear. The next missed
     * time ends that trip, delivers and starts the next day's.
     */
    private static void midDay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = netherminer(helper, "Halfway");
        Vec3 far = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(10, 1, 0)));
        settler.snapTo(far.x, far.y, far.z, 0.0F, 0.0F);
        settler.getWork().forceNetherDamage(0);
        settler.getWork().setCatchUp(morning(level, 0), morning(level, 0) + 6_000L);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertFalse(settler.getWork().hasPendingCatchUp(), "Caught up"))
                .thenExecute(() -> {
                    helper.assertTrue(settler.getWork().isInNether() && settler.isInvisible(), "Still behind the portal");
                    helper.assertTrue(settler.position().distanceTo(Vec3.atBottomCenterOf(helper.absolutePos(NetherminerGameTests.PORTAL))) < 3.0,
                            "At its portal: " + settler.position());
                    int finds = NetherminerGameTests.buffered(helper, settler);
                    helper.assertTrue(finds > 0 && delivered(helper) == 0, "Carries its finds: " + finds);
                    settler.getWork().setCatchUp(morning(level, 0) + 6_000L, morning(level, 1) + 6_000L);
                    CatchUp.runNow(level, List.of(settler));
                    helper.assertTrue(delivered(helper) >= finds, "Yesterday's finds are delivered");
                    helper.assertTrue(settler.getWork().isInNether(), "Out again the next day");
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** A save during a trip keeps the trip, the finds, what is left of the potion and that today's trip is used up. */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = netherminer(helper, "Keeper");
        potions(settler, 1);
        settler.getWork().forceNetherDamage(2);
        Settler[] loaded = new Settler[1];
        float[] health = new float[1];
        int[] finds = new int[1];
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.getHealth() < settler.getMaxHealth(), "Hit behind the portal"))
                .thenExecute(() -> {
                    health[0] = settler.getHealth();
                    finds[0] = NetherminerGameTests.buffered(helper, settler);
                    TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
                    settler.saveWithoutId(output);
                    settler.discard();
                    Settler again = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
                    again.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
                    level.addFreshEntity(again);
                    again.getWork().forceNetherDamage(2);
                    loaded[0] = again;
                    helper.assertTrue(again.getWork().isInNether() && again.isInvisible(), "Still behind the portal");
                    helper.assertTrue(finds[0] > 0 && NetherminerGameTests.buffered(helper, again) == finds[0], "Keeps its finds");
                })
                .thenWaitUntil(() -> helper.assertTrue(loaded[0].getHealth() < health[0], "Hit again after the next hour"))
                .thenExecute(() -> {
                    Settler again = loaded[0];
                    helper.assertTrue(again.getHealth() == health[0] - 1, "Still halved by the potion drunk before: " + again.getHealth());
                    BlockPos jobBlock = helper.absolutePos(NetherminerGameTests.FIRST_BLOCK);
                    again.setJobWindow(jobBlock, Optional.of(new TimeWindow(16, 17)));
                    again.getWork().decideNow(level);
                    helper.assertFalse(again.getWork().isInNether(), "Back when its hours are over");
                    again.setJobWindow(jobBlock, Optional.empty());
                })
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertFalse(loaded[0].getWork().isInNether(), "No second trip today");
                    NetherminerGameTests.finish(helper, forced, loaded[0]);
                })
                .thenSucceed();
    }
}
