package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.TestWaits;
import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.SettlementTabData;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementChronicle;
import com.gilfort.civmod.settlement.SettlementColors;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementEntry;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestSettlements;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Settlement tab of the Administrator window (vault {@code Jobs/Administrator.md}): the numbers, the name, the
 * colour and "Try again" for every waiting settler. The seams are the window's server actions and the payload codecs.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SettlementTabGameTests {

    private static final BlockPos LUMBERJACK_BLOCK = new BlockPos(2, 1, 2);
    private static final BlockPos SECOND_BLOCK = new BlockPos(6, 1, 2);
    private static final int RED = DyeColor.RED.getTextureDiffuseColor() & 0xFFFFFF;
    private static final int BLACK = DyeColor.BLACK.getTextureDiffuseColor() & 0xFFFFFF;
    private static final int BLUE_DYE = DyeColor.BLUE.getTextureDiffuseColor() & 0xFFFFFF;

    private SettlementTabGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "settlement_tab_numbers", SettlementTabGameTests::numbers);
            register(helper, "settlement_tab_rename", SettlementTabGameTests::rename);
            register(helper, "settlement_tab_colour", SettlementTabGameTests::colour);
            register(helper, "settlement_tab_try_again", SettlementTabGameTests::tryAgain);
            register(helper, "settlement_tab_window_closed", SettlementTabGameTests::windowClosed);
            register(helper, "settlement_tab_payloads", SettlementTabGameTests::payloads);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A settlement of the level with a Lumberjack JobBlock at level 5 and one more at level 1. */
    private static Settlement settlement(GameTestHelper helper) {
        TestSettlements.place(helper, helper.absolutePos(LUMBERJACK_BLOCK), ModJobs.LUMBERJACK.get(), 5);
        TestSettlements.place(helper, helper.absolutePos(SECOND_BLOCK), ModJobs.MINER.get(), 1);
        return SettlementData.get(helper.getLevel()).settlementAt(helper.absolutePos(LUMBERJACK_BLOCK)).orElseThrow();
    }

    /** A settler that does not think, member of the settlement. */
    private static Settler member(GameTestHelper helper, Settlement settlement, String name, BlockPos at) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(at));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setNoAi(true);
        settler.setCustomName(Component.literal(name));
        level.addFreshEntity(settler);
        settler.joinSettlement(SettlementData.get(level), settlement);
        return settler;
    }

    /** The Administrator of the settlement, with a player next to it. */
    private record Office(Settler administrator, ServerPlayer player, SettlerJob desk) {

        static Office of(GameTestHelper helper, Settlement settlement) {
            Settler administrator = member(helper, settlement, "Ada", new BlockPos(2, 1, 4));
            SettlerJob desk = new SettlerJob(ModJobs.ADMINISTRATOR.get(), helper.absolutePos(LUMBERJACK_BLOCK));
            administrator.addJob(desk);
            return new Office(administrator, TestPlayers.addDeaf(helper, administrator.position()), desk);
        }

        AdministratorMenu window(GameTestHelper helper) {
            helper.assertTrue(AdministratorMenu.open(player, administrator, Optional.empty()), "The window opens");
            return (AdministratorMenu) player.containerMenu;
        }

        void leave() {
            TestPlayers.remove(player);
            administrator.discard();
        }
    }

    private static SettlementTabData.Report report(GameTestHelper helper, AdministratorMenu menu, Office office) {
        return menu.settlementReport(office.player()).orElseThrow();
    }

    private static List<SettlementEntry> chronicle(Settlement settlement) {
        return List.copyOf(settlement.chronicle());
    }

    // ---------------------------------------------------------------- the numbers

    /**
     * Settlers and children are counted as they are today, births and deaths as the chronicle holds them since the founding. A
     * line of another type does not count.
     */
    private static void numbers(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        SettlementData data = SettlementData.get(helper.getLevel());
        Office office = Office.of(helper, settlement);
        Settler bob = member(helper, settlement, "Bob", new BlockPos(4, 1, 4));
        Settler kim = member(helper, settlement, "Kim", new BlockPos(5, 1, 4));
        try {
            data.births().add(kim.getUUID(), bob.getUUID(), office.administrator().getUUID(), 3, 0L);
            for (int i = 0; i < 2; i++) {
                SettlementChronicle.write(data, settlement, ModSettlementEntryTypes.BIRTH.get(), List.of("Kim", "Berta", "Adam"), 1L + i);
            }
            SettlementChronicle.write(data, settlement, ModSettlementEntryTypes.DEATH.get(), List.of("Old Tom"), 3L);
            SettlementChronicle.write(data, settlement, ModSettlementEntryTypes.ARRIVAL.get(), List.of("Bob"), 3L);
            AdministratorMenu menu = office.window(helper);

            SettlementTabData.Report report = report(helper, menu, office);

            helper.assertValueEqual(report.settlers(), 3, "Ada, Bob and Kim live here");
            helper.assertValueEqual(report.children(), 1, "Kim is a child");
            helper.assertValueEqual(report.births(), 2, "Two births since the founding");
            helper.assertValueEqual(report.deaths(), 1, "One death");

            helper.succeed();
        } finally {
            office.leave();
            bob.discard();
            kim.discard();
        }
    }

    // ---------------------------------------------------------------- the name

    /**
     * Every player may rename. The name is cleaned and has 1 to 24 characters; anything else keeps the old name. The old lines
     * of the chronicle keep the name they were written with, and the new name is saved.
     */
    private static void rename(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        SettlementData data = SettlementData.get(helper.getLevel());
        Office office = Office.of(helper, settlement);
        try {
            data.setName(settlement, "Oldtown");
            SettlementChronicle.write(data, settlement, ModSettlementEntryTypes.ARRIVAL.get(), List.of("Ada", "Oldtown"), 1L);
            List<SettlementEntry> before = chronicle(settlement);
            AdministratorMenu menu = office.window(helper);
            int revision = data.revision();

            helper.assertValueEqual(menu.rename(office.player(), "  Newtown ").orElseThrow().name(), "Newtown", "Stripped and taken");
            helper.assertValueEqual(settlement.name(), Optional.of("Newtown"), "Kept by the settlement");
            helper.assertTrue(data.revision() != revision, "Everything that shows the settlement is asked again");
            helper.assertValueEqual(chronicle(settlement), before, "Old lines keep the old name");
            helper.assertValueEqual(settlement.displayName().getString(), "Newtown", "The name shown to players");

            String longest = "A".repeat(24);
            helper.assertValueEqual(menu.rename(office.player(), longest).orElseThrow().name(), longest, "24 characters are fine");
            for (String refused : new String[] { "", "   ", "A".repeat(25), "\u0007\u0001" }) {
                helper.assertValueEqual(menu.rename(office.player(), refused).orElseThrow().name(), longest,
                        "Refused, the name stays: '" + refused + "'");
            }
            helper.assertValueEqual(menu.rename(office.player(), "Bad\u0007Name").orElseThrow().name(), "BadName", "Control characters are dropped");

            Settlement loaded = SchoolGameTests.savedAndLoaded(helper).settlement(settlement.id()).orElseThrow();
            helper.assertValueEqual(loaded.name(), Optional.of("BadName"), "Saved");
            helper.succeed();
        } finally {
            office.leave();
        }
    }

    // ---------------------------------------------------------------- the colour

    /**
     * The 6 palette colours and the dye colours without red and black can be chosen, nothing else. The outline and the coloured
     * name follow at once. A new settlement still gets a colour from the palette.
     */
    private static void colour(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        SettlementData data = SettlementData.get(helper.getLevel());
        Office office = Office.of(helper, settlement);
        try {
            List<Integer> choices = SettlementColors.selectable();
            helper.assertValueEqual(choices.size(), 6 + DyeColor.values().length - 2, "The palette and the dyes without red and black");
            helper.assertTrue(choices.containsAll(SettlementColors.PALETTE), "The whole palette");
            helper.assertFalse(choices.contains(RED) || choices.contains(BLACK), "No red and no black");
            helper.assertTrue(choices.contains(BLUE_DYE), "The dye colours");
            helper.assertValueEqual(choices.stream().distinct().count(), (long) choices.size(), "Each once");

            AdministratorMenu menu = office.window(helper);
            BlockPos around = helper.absolutePos(LUMBERJACK_BLOCK);
            int revision = data.revision();
            helper.assertValueEqual(menu.recolor(office.player(), BLUE_DYE).orElseThrow().color(), BLUE_DYE, "A dye colour");
            helper.assertValueEqual(settlement.color(), BLUE_DYE, "Kept by the settlement");
            helper.assertTrue(data.revision() != revision, "The outline is sent again at once");
            // Other tests of the shared level may have a settlement in reach of the same point, so check only that this colour is drawn.
            helper.assertTrue(TestSettlements.outlineColors(helper.getLevel(), around).contains(BLUE_DYE), "The outline has the new colour");
            helper.assertValueEqual(settlement.displayName().getStyle().getColor(), TextColor.fromRgb(BLUE_DYE), "The coloured name follows");

            for (int refused : new int[] { RED, BLACK, 0x123456, -1, 0xFF0000 | 0x1000000 }) {
                helper.assertValueEqual(menu.recolor(office.player(), refused).orElseThrow().color(), BLUE_DYE, "Refused: " + refused);
            }
            int orange = SettlementColors.PALETTE.get(1);
            helper.assertValueEqual(menu.recolor(office.player(), orange).orElseThrow().color(), orange, "A palette colour");

            Settlement loaded = SchoolGameTests.savedAndLoaded(helper).settlement(settlement.id()).orElseThrow();
            helper.assertValueEqual(loaded.color(), orange, "Saved");

            Settlement founded = SettlementManager.placeCenter(new SettlementData(), helper.absolutePos(new BlockPos(1, 1, 7)),
                    ModJobs.ADMINISTRATOR.get(), 1, Races.HUMAN, helper.getLevel().getGameTime(), RandomSource.create(7L),
                    SettlementManager.Listener.NONE).settlement().orElseThrow();
            helper.assertTrue(SettlementColors.PALETTE.contains(founded.color()), "A founding picks from the palette");
            helper.succeed();
        } finally {
            office.leave();
        }
    }

    // ---------------------------------------------------------------- try again

    /**
     * "Try again" reaches every loaded settler of the settlement and clears what its jobs wait on; a settler that does not wait, a
     * member that is not loaded and a settler of nobody are left alone.
     */
    private static void tryAgain(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        Office office = Office.of(helper, settlement);
        Settler bob = member(helper, settlement, "Bob", new BlockPos(4, 1, 4));
        Settler carl = member(helper, settlement, "Carl", new BlockPos(5, 1, 4));
        Settler outsider = member(helper, settlement, "Dora", new BlockPos(6, 1, 4));
        try {
            BlockPos lumberjack = helper.absolutePos(LUMBERJACK_BLOCK);
            BlockPos miner = helper.absolutePos(SECOND_BLOCK);
            long now = helper.getLevel().getGameTime();
            bob.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), lumberjack));
            bob.addJob(new SettlerJob(ModJobs.MINER.get(), miner));
            carl.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), lumberjack));
            outsider.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), lumberjack));
            SettlementData.get(helper.getLevel()).removeMember(settlement, outsider.getUUID());
            TestWaits.waitOn(bob, lumberjack, JobStatus.NO_TOOL, now);
            TestWaits.waitOn(bob, miner, JobStatus.NO_FREE_WORK_PLACE, now);
            TestWaits.waitOn(outsider, lumberjack, JobStatus.NO_TOOL, now);
            helper.assertTrue(TestWaits.waits(bob, lumberjack, now) && TestWaits.waits(bob, miner, now), "Bob waits on both jobs");
            AdministratorMenu menu = office.window(helper);

            SettlementTabData.Report report = menu.tryAgainAll(office.player()).orElseThrow();

            helper.assertFalse(TestWaits.waits(bob, lumberjack, now) || TestWaits.waits(bob, miner, now), "Every job of Bob checks again");
            helper.assertTrue(TestWaits.waits(outsider, lumberjack, now), "A settler of nobody stays as it is");
            helper.assertValueEqual(report.retried(), 1, "Only Bob was waiting");
            helper.assertValueEqual(menu.settlementReport(office.player()).orElseThrow().retried(), SettlementTabData.NOT_ASKED,
                    "A plain report does not tell about a click");
            helper.succeed();
        } finally {
            office.leave();
            bob.discard();
            carl.discard();
            outsider.discard();
        }
    }

    // ---------------------------------------------------------------- the window closes

    /** Once the Administrator loses the job, no action of the tab changes anything. */
    private static void windowClosed(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        SettlementData data = SettlementData.get(helper.getLevel());
        Office office = Office.of(helper, settlement);
        try {
            data.setName(settlement, "Oldtown");
            int color = settlement.color();
            AdministratorMenu menu = office.window(helper);
            office.administrator().removeJob(office.desk().jobBlock());

            helper.assertTrue(menu.settlementReport(office.player()).isEmpty(), "Nothing is read");
            helper.assertTrue(menu.rename(office.player(), "Newtown").isEmpty(), "Nothing is renamed");
            helper.assertTrue(menu.recolor(office.player(), SettlementColors.PALETTE.get(1)).isEmpty(), "Nothing is recoloured");
            helper.assertTrue(menu.tryAgainAll(office.player()).isEmpty(), "Nobody tries again");
            helper.assertValueEqual(settlement.name(), Optional.of("Oldtown"), "The name stays");
            helper.assertValueEqual(settlement.color(), color, "The colour stays");
            helper.succeed();
        } finally {
            office.leave();
        }
    }

    // ---------------------------------------------------------------- the payloads

    /** Every payload of the tab arrives whole. */
    private static void payloads(GameTestHelper helper) {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(),
                ConnectionType.NEOFORGE);
        SettlementTabData.Report report = new SettlementTabData.Report(4, "Newtown", BLUE_DYE, 12, 3, 5, 2, List.of(), 7, 4);
        SettlementTabData.Report.STREAM_CODEC.encode(buffer, report);
        helper.assertValueEqual(SettlementTabData.Report.STREAM_CODEC.decode(buffer), report, "The report");
        SettlementTabData.Rename rename = new SettlementTabData.Rename(4, "Newtown");
        SettlementTabData.Rename.STREAM_CODEC.encode(buffer, rename);
        helper.assertValueEqual(SettlementTabData.Rename.STREAM_CODEC.decode(buffer), rename, "The new name");
        SettlementTabData.Recolor recolor = new SettlementTabData.Recolor(4, BLUE_DYE);
        SettlementTabData.Recolor.STREAM_CODEC.encode(buffer, recolor);
        helper.assertValueEqual(SettlementTabData.Recolor.STREAM_CODEC.decode(buffer), recolor, "The new colour");
        SettlementTabData.Request request = new SettlementTabData.Request(4);
        SettlementTabData.Request.STREAM_CODEC.encode(buffer, request);
        helper.assertValueEqual(SettlementTabData.Request.STREAM_CODEC.decode(buffer), request, "The request");
        SettlementTabData.TryAgain tryAgain = new SettlementTabData.TryAgain(4);
        SettlementTabData.TryAgain.STREAM_CODEC.encode(buffer, tryAgain);
        helper.assertValueEqual(SettlementTabData.TryAgain.STREAM_CODEC.decode(buffer), tryAgain, "The click");
        helper.succeed();
    }
}
