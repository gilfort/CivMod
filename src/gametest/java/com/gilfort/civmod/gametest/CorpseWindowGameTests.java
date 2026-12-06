package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.npc.CorpseWindow;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the end of the revival window (vault {@code Jobs/Undertaker.md}, spec #393, ticket #397): the end day and the
 * days left, the length from the data pack, and an unfetched corpse that disappears on the morning after the last whole day,
 * drops its gear and tells the players who heard of the death; and (ticket #398) the name with the days left that a player
 * reads at the crosshair. The clock is moved by hand and each test puts it back; the tests that do so (and the one that
 * shortens the window) have an environment of their own ({@code civmod:corpse_window_*} and {@code civmod:corpse_name_*}, the
 * clock stands at 10:00 of day 1), because tests of one batch run side by side and share the clock.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CorpseWindowGameTests {

    private static final String EXPIRED_LINE = "civmod.settler.corpse_expired";
    private static final String REVIVED_LINE = "civmod.settler.revived";
    private static final String NAME_LINE = "civmod.corpse.name_days_left";
    private static final String NAME_LAST_DAY_LINE = "civmod.corpse.name_last_day";
    private static final int WINDOW_DAYS = 7;
    /** Time of day (ticks after 06:00) for the checks on the last day: well before the next morning, whatever the test costs. */
    private static final long EVENING = 12000L;
    /** A player this far away is neither near the corpse nor inside the border. */
    private static final double FAR_AWAY_BLOCKS = 300.0;
    /** The corpse checks the day at a low rate; a test waits this long for one check, plus a little. */
    private static final int ONE_CHECK_TICKS = Corpse.EXPIRY_CHECK_TICKS + 2;
    private static final double SEARCH_RANGE = 10.0;

    private CorpseWindowGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "corpse_window_days", CorpseWindowGameTests::days);
            TestFunctions.register(helper, "corpse_window_rules", CorpseWindowGameTests::rules);
            TestFunctions.register(helper, "corpse_window_ends_on_the_morning", CorpseWindowGameTests::endsOnTheMorning);
            TestFunctions.register(helper, "corpse_window_follows_the_rules", CorpseWindowGameTests::followsTheRules);
            TestFunctions.register(helper, "corpse_window_runs_over_a_reload", CorpseWindowGameTests::runsOverAReload);
            TestFunctions.register(helper, "corpse_window_ends_when_next_loaded", CorpseWindowGameTests::endsWhenNextLoaded);
            TestFunctions.register(helper, "corpse_name_follows_the_days", CorpseWindowGameTests::nameFollowsTheDays);
            TestFunctions.register(helper, "corpse_name_is_right_after_a_reload", CorpseWindowGameTests::nameIsRightAfterAReload);
            TestFunctions.register(helper, "corpse_window_no_revival_after_the_end", CorpseWindowGameTests::noRevivalAfterTheEnd);
            TestFunctions.register(helper, "corpse_name_says_no_zero_when_loaded_overdue", CorpseWindowGameTests::nameSaysNoZeroWhenLoadedOverdue);
        });
    }

    /** What a test needs of a settlement member that dies: the corpse, the day of death and the players who may hear of it. */
    private record Death(ServiceGameTests.Scene scene, Corpse corpse, long deathDay, long clockBefore, ServerPlayer near,
            List<Component> heardNear, ServerPlayer far, List<Component> heardFar) {

        ServerLevel level() {
            return (ServerLevel) corpse.level();
        }

        long endDay() {
            return CorpseWindow.endDay(deathDay, CorpseRules.get().windowDays());
        }

        void setClock(long clock) {
            CorpseWindowGameTests.setClock(level(), clock);
        }

        /** The clock at a time of day on a day of the window. */
        long at(long day, long dayTime) {
            return day * DayClock.DAY_TICKS + dayTime;
        }

        void cleanUp(GameTestHelper helper) {
            setClock(clockBefore);
            TestPlayers.remove(near);
            TestPlayers.remove(far);
            level().getEntitiesOfClass(ItemEntity.class, new AABB(corpse.blockPosition()).inflate(SEARCH_RANGE)).forEach(ItemEntity::discard);
            corpse.discard();
            ServiceGameTests.cleanUp(level(), scene);
            helper.succeed();
        }
    }

    private static Death die(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler settler = scene.performer();
        CorpseGameTests.giveAPastAndGear(settler);
        List<Component> heardNear = new ArrayList<>();
        List<Component> heardFar = new ArrayList<>();
        ServerPlayer near = TestPlayers.add(helper, settler.position().add(1.0, 0.0, 1.0), heardNear::add);
        ServerPlayer far = TestPlayers.add(helper, settler.position().add(FAR_AWAY_BLOCKS, 0.0, FAR_AWAY_BLOCKS), heardFar::add);
        long clockBefore = level.getOverworldClockTime();
        long deathDay = DayClock.day(level);
        BlockPos at = settler.blockPosition();

        settler.kill(level);

        Corpse corpse = CorpseGameTests.onlyCorpse(helper, at);
        heardNear.clear();
        heardFar.clear();
        return new Death(scene, corpse, deathDay, clockBefore, near, heardNear, far, heardFar);
    }

    private static void setClock(ServerLevel level, long clock) {
        level.getServer().clockManager().setTotalTicks(level.registryAccess().getOrThrow(WorldClocks.OVERWORLD), clock);
    }

    private static boolean says(List<Component> heard, String key) {
        return heard.stream().anyMatch(message -> message.getContents() instanceof TranslatableContents contents && contents.getKey().equals(key));
    }

    private static List<ItemEntity> drops(ServerLevel level, Corpse corpse) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(corpse.blockPosition()).inflate(SEARCH_RANGE));
    }

    private static void assertGearDropped(GameTestHelper helper, ServerLevel level, Corpse corpse) {
        List<ItemEntity> dropped = drops(level, corpse);
        for (Item item : List.of(Items.IRON_SWORD, Items.SHIELD, Items.IRON_CHESTPLATE)) {
            helper.assertTrue(dropped.stream().anyMatch(drop -> drop.getItem().is(item)), "The gear drops: " + item);
        }
    }

    /** The end day is the morning after the last whole day; the days left count down to 1 on that last day. */
    private static void days(GameTestHelper helper) {
        helper.assertTrue(CorpseWindow.endDay(10, 7) == 18, "Died on day 10, 7 whole days: the morning of day 18");
        helper.assertTrue(CorpseWindow.endDay(10, 1) == 12, "One whole day: the morning of day 12");
        helper.assertTrue(CorpseWindow.daysLeft(18, 10) == 8, "On the day of death: " + CorpseWindow.daysLeft(18, 10));
        helper.assertTrue(CorpseWindow.daysLeft(18, 11) == 7, "The next day: " + CorpseWindow.daysLeft(18, 11));
        helper.assertTrue(CorpseWindow.daysLeft(18, 17) == 1, "On the last day it reads 1: " + CorpseWindow.daysLeft(18, 17));
        helper.assertTrue(CorpseWindow.daysLeft(18, 18) == 0, "On the end day nothing is left");
        helper.assertTrue(CorpseWindow.daysLeft(18, 40) == 0, "Long after it never goes below 0");
        helper.assertTrue(CorpseWindow.isOver(18, 18) && CorpseWindow.isOver(18, 40) && !CorpseWindow.isOver(18, 17),
                "Over from the end day on, not before");
        helper.succeed();
    }

    /** The window is 7 days in the shipped data file; files merge, later values win, bad values are refused. */
    private static void rules(GameTestHelper helper) {
        helper.assertTrue(CorpseRules.get().windowDays() == WINDOW_DAYS, "The shipped file: " + CorpseRules.get());
        helper.assertTrue(CorpseRules.merge(List.of()).equals(CorpseRules.FALLBACK) && CorpseRules.FALLBACK.windowDays() == WINDOW_DAYS,
                "No file at all: 7 days");
        helper.assertTrue(CorpseRules.merge(List.of(JsonParser.parseString("{\"window_days\": 3}"))).windowDays() == 3, "A pack sets 3");
        helper.assertTrue(CorpseRules.merge(List.of(JsonParser.parseString("{\"window_days\": 3}"), JsonParser.parseString("{\"window_days\": 5}")))
                .windowDays() == 5, "The later file wins");
        helper.assertTrue(CorpseRules.merge(List.of(JsonParser.parseString("{}"))).windowDays() == WINDOW_DAYS, "A file without the value keeps 7");
        for (String bad : List.of("{\"window_days\": 0}", "{\"window_days\": -2}", "{\"window_days\": \"seven\"}")) {
            boolean refused = false;
            try {
                CorpseRules.merge(List.of(JsonParser.parseString(bad)));
            } catch (RuntimeException e) {
                refused = true;
            }
            helper.assertTrue(refused, "Refused: " + bad);
        }
        helper.succeed();
    }

    /**
     * A corpse lies through the 7 whole days after its death day and is gone on the morning after them. On the last evening
     * it is still there and nothing was said or dropped; the jump over the night (nothing ticks in between, as when the players
     * sleep) lands exactly on the morning. The gear drops and the players who heard of the death hear of the end, nobody else.
     */
    private static void endsOnTheMorning(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        helper.assertTrue(death.endDay() == death.deathDay() + WINDOW_DAYS + 1, "Ends on the morning of day " + death.endDay());

        death.setClock(death.at(death.endDay() - 1, EVENING));
        helper.startSequence().thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertFalse(death.corpse().isRemoved(), "Still there on the evening of the last day");
            helper.assertTrue(drops(level, death.corpse()).isEmpty(), "Nothing dropped yet");
            helper.assertTrue(death.heardNear().isEmpty() && death.heardFar().isEmpty(), "No warning: " + death.heardNear());
            death.setClock(death.at(death.endDay(), 0L));
        }).thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertTrue(death.corpse().isRemoved(), "Gone on the morning after the 7 whole days");
            assertGearDropped(helper, level, death.corpse());
            helper.assertTrue(says(death.heardNear(), EXPIRED_LINE) && death.heardNear().size() == 1,
                    "The player near it hears of the end, once: " + death.heardNear());
            helper.assertTrue(death.heardNear().stream().anyMatch(message -> message.getContents() instanceof TranslatableContents contents
                    && contents.getArgs().length == 1 && contents.getArgs()[0] instanceof Component name && name.getString().equals("Berta")),
                    "and whose it was: " + death.heardNear());
            helper.assertTrue(death.heardFar().isEmpty(), "A player far from the corpse and the border hears nothing");
            helper.assertFalse(says(death.heardNear(), REVIVED_LINE), "It was not a revival");
            death.cleanUp(helper);
        });
    }

    /** The length comes from the rules: a window of 2 days ends on the morning of the fourth day after the death day. */
    private static void followsTheRules(GameTestHelper helper) {
        CorpseRules.use(new CorpseRules(2));
        Death death = die(helper);
        helper.assertTrue(death.endDay() == death.deathDay() + 3, "Ends on the morning of day " + death.endDay());

        death.setClock(death.at(death.deathDay() + 2, EVENING));
        helper.startSequence().thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertFalse(death.corpse().isRemoved(), "Two whole days later it is still there");
            death.setClock(death.at(death.deathDay() + 3, 0L));
        }).thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertTrue(death.corpse().isRemoved(), "Gone on the morning of day 3 with a window of 2");
            CorpseRules.use(CorpseRules.FALLBACK);
            death.cleanUp(helper);
        });
    }

    /** Saving and loading changes neither the day of death nor the end: the loaded corpse ends on the same morning. */
    private static void runsOverAReload(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        death.setClock(death.at(death.deathDay() + 3, EVENING));
        Corpse loaded = CorpseGameTests.reload(level, death.corpse());
        death.corpse().discard();
        level.addFreshEntity(loaded);

        death.setClock(death.at(death.endDay() - 1, EVENING));
        helper.startSequence().thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertFalse(loaded.isRemoved(), "The loaded corpse is still there on the last evening");
            death.setClock(death.at(death.endDay(), 0L));
        }).thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertTrue(loaded.isRemoved(), "and gone on the same morning");
            assertGearDropped(helper, level, loaded);
            helper.assertTrue(says(death.heardNear(), EXPIRED_LINE), "and says so: " + death.heardNear());
            death.cleanUp(helper);
        });
    }

    /**
     * A corpse whose chunk was unloaded at the end of its window ends when it is loaded next, however many days later (a corpse
     * out of the world does not tick, so the copy that is put back stands for the chunk coming back).
     */
    private static void endsWhenNextLoaded(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        Corpse unloaded = CorpseGameTests.reload(level, death.corpse());
        death.corpse().discard();

        death.setClock(death.at(death.endDay() + 20, EVENING));
        helper.startSequence().thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertTrue(drops(level, unloaded).isEmpty() && death.heardNear().isEmpty(), "Nothing happens while it is out of the world");
            level.addFreshEntity(unloaded);
        }).thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertTrue(unloaded.isRemoved(), "Gone soon after it is loaded");
            assertGearDropped(helper, level, unloaded);
            helper.assertTrue(says(death.heardNear(), EXPIRED_LINE), "and says so: " + death.heardNear());
            death.cleanUp(helper);
        });
    }

    /**
     * Asserts that the name the corpse shows says whose it is and the days left: "name (N days left)", and "name (1 day left)"
     * on the last day.
     */
    private static void assertName(GameTestHelper helper, Corpse corpse, int daysLeft) {
        Component shown = corpse.getCustomName();
        helper.assertTrue(shown != null && shown.getContents() instanceof TranslatableContents, "The corpse has a name with the days left: " + shown);
        TranslatableContents contents = (TranslatableContents) shown.getContents();
        String expectedKey = daysLeft == 1 ? NAME_LAST_DAY_LINE : NAME_LINE;
        helper.assertTrue(contents.getKey().equals(expectedKey), "The line for " + daysLeft + " days left: " + contents.getKey());
        helper.assertTrue(contents.getArgs()[0] instanceof Component name && name.getString().equals("Berta"), "Whose it is: " + shown);
        if (daysLeft != 1) {
            helper.assertTrue(contents.getArgs()[1].equals(daysLeft), "The days left, " + daysLeft + ": " + shown);
        }
    }

    /**
     * What a player gets when the corpse comes into view: the name travels with the entity data of the corpse, so a copy that
     * only has that data reads the same.
     */
    private static void assertNameIsSynced(GameTestHelper helper, Corpse corpse) {
        Corpse seen = new Corpse(ModEntityTypes.CORPSE.get(), corpse.level());
        seen.getEntityData().assignValues(corpse.getEntityData().getNonDefaultValues());
        helper.assertTrue(corpse.getCustomName() != null && corpse.getCustomName().equals(seen.getCustomName()),
                "The name reaches the client: " + seen.getCustomName());
    }

    /**
     * The name reads 8 days left on the day of death, falls by one every morning and reads 1 on the last day. The corpse
     * writes it at the next check of the day, not at once, and the entity data carries it to the players.
     */
    private static void nameFollowsTheDays(GameTestHelper helper) {
        Death death = die(helper);
        assertName(helper, death.corpse(), WINDOW_DAYS + 1);
        assertNameIsSynced(helper, death.corpse());

        death.setClock(death.at(death.deathDay() + 3, EVENING));
        helper.startSequence().thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            assertName(helper, death.corpse(), WINDOW_DAYS + 1 - 3);
            assertNameIsSynced(helper, death.corpse());
            death.setClock(death.at(death.endDay() - 1, EVENING));
        }).thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            assertName(helper, death.corpse(), 1);
            assertNameIsSynced(helper, death.corpse());
            death.cleanUp(helper);
        });
    }

    /**
     * A corpse that was saved on one day and loaded on another says the days left of the day it is loaded on, before it ticks
     * once, so a player who comes along never reads the old number.
     */
    private static void nameIsRightAfterAReload(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        assertName(helper, death.corpse(), WINDOW_DAYS + 1);

        death.setClock(death.at(death.deathDay() + 4, EVENING));
        Corpse loaded = CorpseGameTests.reload(level, death.corpse());
        assertName(helper, loaded, WINDOW_DAYS + 1 - 4);
        assertNameIsSynced(helper, loaded);

        death.setClock(death.at(death.endDay() - 1, EVENING));
        Corpse lastDay = CorpseGameTests.reload(level, loaded);
        assertName(helper, lastDay, 1);
        death.cleanUp(helper);
    }

    /**
     * The window ends on the morning, whether or not the corpse has looked at the day yet: a Totem used between that morning and
     * the next check does not revive, the corpse ends right there, and the Totem stays with the player.
     */
    private static void noRevivalAfterTheEnd(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        ServerPlayer player = death.near();
        player.setGameMode(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));

        death.setClock(death.at(death.endDay(), 0L));
        player.interactOn(death.corpse(), InteractionHand.MAIN_HAND, death.corpse().position());

        helper.assertTrue(death.corpse().isRemoved(), "The corpse ends at the click");
        helper.assertTrue(level.getEntitiesOfClass(Settler.class, new AABB(death.corpse().blockPosition()).inflate(SEARCH_RANGE),
                settler -> settler.getUUID().equals(death.scene().performer().getUUID())).isEmpty(), "Nobody comes back");
        assertGearDropped(helper, level, death.corpse());
        helper.assertTrue(says(death.heardNear(), EXPIRED_LINE) && !says(death.heardNear(), REVIVED_LINE),
                "The players hear of the end, not of a revival: " + death.heardNear());
        helper.assertTrue(player.getItemInHand(InteractionHand.MAIN_HAND).getCount() == 1, "The Totem is not used up");
        death.cleanUp(helper);
    }

    /** A corpse that is loaded after its window is over never reads "0 days left"; it ends at its first check. */
    private static void nameSaysNoZeroWhenLoadedOverdue(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();

        death.setClock(death.at(death.endDay() + 2, EVENING));
        Corpse loaded = CorpseGameTests.reload(level, death.corpse());

        Component shown = loaded.getCustomName();
        helper.assertFalse(shown != null && shown.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(NAME_LINE) && contents.getArgs()[1].equals(0), "No 0 days left in the name: " + shown);
        death.cleanUp(helper);
    }
}
