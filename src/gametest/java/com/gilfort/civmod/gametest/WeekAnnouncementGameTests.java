package com.gilfort.civmod.gametest;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.gametest.AdministratorOwnershipGameTests.Office;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.SettlementTabData;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobWeek;
import com.gilfort.civmod.settlement.JobWeeks;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRoster;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.WeekAnnouncements;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for what a player hears and sees of the good and bad weeks (vault {@code Systems/Resource Collection Jobs.md}): the
 * chat message of a settler at the start and the list in the Settlement tab.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class WeekAnnouncementGameTests {

    private WeekAnnouncementGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "week_announcement_recipients", WeekAnnouncementGameTests::recipients);
            TestFunctions.register(helper, "week_announcement_silent", WeekAnnouncementGameTests::silent);
            TestFunctions.register(helper, "week_announcement_window", WeekAnnouncementGameTests::window);
        });
    }

    /** The settler of the Job with the highest level tells the members, once; a stranger hears nothing. */
    private static void recipients(GameTestHelper helper) {
        Office office = Office.founded(helper);
        ServerLevel level = helper.getLevel();
        long today = DayClock.day(level);
        lumberjack(helper, office, new BlockPos(4, 1, 4), "Bo", 2);
        lumberjack(helper, office, new BlockPos(5, 1, 4), "Cy", 20);
        TestSettlements.weeks(office.settlement(), week(today, today + 7, true));
        List<ServerPlayer> online = List.of(office.founder(), office.mate(), office.stranger());

        WeekAnnouncements.announce(level, office.settlement(), today, online);
        for (OwnershipPlayer member : List.of(office.founder(), office.mate())) {
            helper.assertValueEqual(member.chat().size(), 1, "Lines of a member");
            TranslatableContents line = translatable(helper, member.chat().getFirst());
            helper.assertValueEqual(line.getKey(), "civmod.talk.line", "A settler speaks");
            helper.assertValueEqual(((Component) line.getArgs()[0]).getString(), "Cy", "The highest level speaks");
            helper.assertValueEqual(translatable(helper, (Component) line.getArgs()[1]).getKey(), "civmod.week.announce.good", "What it says");
        }
        helper.assertTrue(office.stranger().chat().isEmpty(), "A stranger hears nothing: " + office.stranger().chat());

        WeekAnnouncements.announce(level, office.settlement(), today, online);
        helper.assertValueEqual(office.mate().chat().size(), 1, "Not repeated");
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        SettlementData data = SettlementData.get(level);
        SettlementData loaded = SettlementData.CODEC.parse(ops, SettlementData.CODEC.encodeStart(ops, data).getOrThrow()).getOrThrow();
        helper.assertTrue(JobWeeks.running(loaded, loaded.settlement(office.settlement().id()).orElseThrow(), ModJobs.LUMBERJACK.get(), today,
                level.getRandom()).orElseThrow().announced(), "The mark is saved");
        helper.succeed();
    }

    /** No line without a settler in the Job, for a week that began earlier, or at the end. */
    private static void silent(GameTestHelper helper) {
        Office office = Office.founded(helper);
        ServerLevel level = helper.getLevel();
        long today = DayClock.day(level);
        List<ServerPlayer> online = List.of(office.mate());

        TestSettlements.weeks(office.settlement(), week(today, today + 7, false));
        WeekAnnouncements.announce(level, office.settlement(), today, online);
        helper.assertTrue(office.mate().chat().isEmpty(), "Nobody has the Job: " + office.mate().chat());

        lumberjack(helper, office, new BlockPos(4, 1, 4), "Bo", 2);
        TestSettlements.weeks(office.settlement(), week(today - 1, today + 7, false));
        WeekAnnouncements.announce(level, office.settlement(), today, online);
        helper.assertTrue(office.mate().chat().isEmpty(), "A missed start is not told later: " + office.mate().chat());

        TestSettlements.weeks(office.settlement(), week(today - 7, today, false));
        WeekAnnouncements.announce(level, office.settlement(), today, online);
        helper.assertTrue(office.mate().chat().isEmpty(), "Nothing at the end: " + office.mate().chat());

        // The morning of the start day works the announcement off.
        TestSettlements.weeks(office.settlement(), week(today, today + 7, false));
        SettlementWorld.morning(level, today);
        helper.assertTrue(JobWeeks.running(SettlementData.get(level), office.settlement(), ModJobs.LUMBERJACK.get(), today,
                level.getRandom()).orElseThrow().announced(), "The morning announces");
        helper.succeed();
    }

    /** The Settlement tab lists the running weeks with the days left, today included. */
    private static void window(GameTestHelper helper) {
        Office office = Office.founded(helper);
        ServerLevel level = helper.getLevel();
        long today = DayClock.day(level);
        TestSettlements.weeks(office.settlement(), week(today - 2, today + 3, false), week(today + 30, today + 37, true));
        AdministratorMenu menu = office.open(office.mate());

        SettlementTabData.Report report = menu.settlementReport(office.mate()).orElseThrow();
        List<SettlementTabData.Week> expected = List.of(new SettlementTabData.Week(ModJobs.LUMBERJACK.getId(), false, 3));
        helper.assertValueEqual(report.weeks(), expected, "Running weeks");

        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
        SettlementTabData.Report.STREAM_CODEC.encode(buffer, report);
        helper.assertValueEqual(SettlementTabData.Report.STREAM_CODEC.decode(buffer), report, "Sent to the client");
        helper.succeed();
    }

    private static JobWeek week(long startDay, long endDay, boolean good) {
        return new JobWeek(ModJobs.LUMBERJACK.getId(), startDay, endDay, good, good ? 0.25 : -0.25);
    }

    private static void lumberjack(GameTestHelper helper, Office office, BlockPos at, String name, int level) {
        Settler settler = AdministratorOwnershipGameTests.settler(helper, office.settlement(), at);
        settler.setCustomName(Component.literal(name));
        // A block of its own each: the low block levels have one place.
        BlockPos jobBlock = helper.absolutePos(AdministratorOwnershipGameTests.LUMBERJACK_BLOCK.east(at.getX()));
        TestSettlements.place(helper, jobBlock, ModJobs.LUMBERJACK.get(), 1);
        SettlementWorld.assign(helper.getLevel(), jobBlock, settler, ModJobs.LUMBERJACK.get());
        helper.assertTrue(settler.getJobs().size() == 1, "A Lumberjack: " + name);
        settler.getSkills().set(ModJobs.LUMBERJACK.get(), new SettlerSkills.Skill(level, 0));
        SettlementRoster.record(settler);
    }

    private static TranslatableContents translatable(GameTestHelper helper, Component component) {
        if (component.getContents() instanceof TranslatableContents contents) {
            return contents;
        }
        throw helper.assertionException("Not translatable: " + component);
    }
}
