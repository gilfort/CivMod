package com.gilfort.civmod.gametest;

import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.TestWaits;
import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.ChronicleTabData;
import com.gilfort.civmod.menu.RosterTabData;
import com.gilfort.civmod.menu.SettlementTabData;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.ownership.WindowAccess;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementColors;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Administrator window for members only (spec #490, ticket #495; vault {@code Jobs/Administrator.md}, decisions of
 * 2026-12-11): a stranger opens the window and reads all three tabs, and the server refuses rename, recolour and "Try again" from
 * a stranger. A member, an operator and anybody at a settlement without a founder keep every function. Players are server players
 * with their own names, put into vanilla scoreboard teams ({@link OwnershipPlayer}); the founder's team mate is the member.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class AdministratorOwnershipGameTests {

    private static final String REFUSED_KEY = "civmod.ownership.refused";
    private static final BlockPos LUMBERJACK_BLOCK = new BlockPos(2, 1, 2);

    private AdministratorOwnershipGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "administrator_ownership_window_names_the_founder", AdministratorOwnershipGameTests::windowNamesTheFounder);
            TestFunctions.register(helper, "administrator_ownership_access_reaches_the_client", AdministratorOwnershipGameTests::accessReachesTheClient);
            TestFunctions.register(helper, "administrator_ownership_rename", AdministratorOwnershipGameTests::rename);
            TestFunctions.register(helper, "administrator_ownership_recolour", AdministratorOwnershipGameTests::recolour);
            TestFunctions.register(helper, "administrator_ownership_try_again", AdministratorOwnershipGameTests::tryAgain);
            TestFunctions.register(helper, "administrator_ownership_every_payload_is_guarded", AdministratorOwnershipGameTests::everyPayloadIsGuarded);
            TestFunctions.register(helper, "administrator_ownership_stranger_reads_every_tab", AdministratorOwnershipGameTests::strangerReadsEveryTab);
            TestFunctions.register(helper, "administrator_ownership_open_settlement", AdministratorOwnershipGameTests::openSettlement);
            TestFunctions.register(helper, "administrator_ownership_operator", AdministratorOwnershipGameTests::operator);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** The settlement of the test, its Administrator, and the players around it. */
    private record Office(GameTestHelper helper, Settlement settlement, Settler administrator, OwnershipPlayer founder, OwnershipPlayer mate,
            OwnershipPlayer stranger) {

        /** A settlement with an Administrator, and a founder who has one team mate; the stranger is in no team. */
        static Office founded(GameTestHelper helper) {
            Office office = unfounded(helper);
            ServerLevel level = helper.getLevel();
            Ownership.appoint(level, office.settlement(), office.founder().getUUID(), office.founder().getName().getString());
            PlayerTeam team = level.getScoreboard().addPlayerTeam("adm_" + UUID.randomUUID().toString().substring(0, 8));
            level.getScoreboard().addPlayerToTeam(office.founder().getScoreboardName(), team);
            level.getScoreboard().addPlayerToTeam(office.mate().getScoreboardName(), team);
            return office;
        }

        /** The same, without a recorded founder. */
        static Office unfounded(GameTestHelper helper) {
            BlockPos block = helper.absolutePos(LUMBERJACK_BLOCK);
            TestSettlements.place(helper, block, ModJobs.LUMBERJACK.get(), 5);
            ServerLevel level = helper.getLevel();
            SettlementData data = SettlementData.get(level);
            Settlement settlement = data.settlementAt(block).orElseThrow();
            Settler administrator = settler(helper, settlement, new BlockPos(2, 1, 4));
            administrator.addJob(new SettlerJob(ModJobs.ADMINISTRATOR.get(), block));
            return new Office(helper, settlement, administrator, OwnershipPlayer.of(helper, "founder"), OwnershipPlayer.of(helper, "mate"),
                    OwnershipPlayer.of(helper, "stranger"));
        }

        /** Opens the window for a player the way the server does, with the player standing next to the Administrator. */
        AdministratorMenu open(OwnershipPlayer player) {
            Vec3 at = administrator.position();
            player.snapTo(at.x, at.y, at.z);
            helper.assertTrue(AdministratorMenu.open(player, administrator, Optional.empty()), "The window opens");
            return (AdministratorMenu) player.containerMenu;
        }
    }

    private static Settler settler(GameTestHelper helper, Settlement settlement, BlockPos at) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(at));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setNoAi(true);
        settler.setCustomName(Component.literal("Ada"));
        level.addFreshEntity(settler);
        settler.joinSettlement(SettlementData.get(level), settlement);
        return settler;
    }

    /** The refusals a player has received so far. */
    private static long refusals(OwnershipPlayer player) {
        return player.overlays().stream().filter(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY)).count();
    }

    /** A selectable colour that is not the settlement's own. */
    private static int otherColour(Settlement settlement) {
        return SettlementColors.selectable().stream().filter(color -> color != settlement.color()).findFirst().orElseThrow();
    }

    // ---------------------------------------------------------------- the window

    /** A stranger's window is read only and names the founder; a member's is not. */
    private static void windowNamesTheFounder(GameTestHelper helper) {
        Office office = Office.founded(helper);
        AdministratorMenu strangerWindow = office.open(office.stranger());
        AdministratorMenu mateWindow = office.open(office.mate());

        helper.assertTrue(strangerWindow.isReadOnly(), "The stranger's window is read only");
        helper.assertTrue(strangerWindow.access().managedBy().equals(Optional.of(office.founder().getName().getString())),
                "It names the founder: " + strangerWindow.access());
        helper.assertTrue(mateWindow.access().managedBy().isEmpty() && !mateWindow.isReadOnly(), "The member's window is not");
        helper.assertTrue(refusals(office.stranger()) == 0, "Opening and looking is not refused");
        helper.succeed();
    }

    /** The access travels with the window's opening data, so the client draws the greyed look from it. */
    private static void accessReachesTheClient(GameTestHelper helper) {
        Office office = Office.founded(helper);
        AdministratorMenu strangerWindow = office.open(office.stranger());
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(), ConnectionType.NEOFORGE);

        WindowAccess.STREAM_CODEC.encode(buffer, strangerWindow.access());
        AdministratorMenu client = new AdministratorMenu(strangerWindow.containerId, office.stranger().getInventory(), buffer);

        helper.assertTrue(client.isReadOnly() && client.access().equals(strangerWindow.access()), "The client window is read only and names the founder: " + client.access());
        helper.succeed();
    }

    // ---------------------------------------------------------------- rename, recolour, try again

    /** A member renames; a stranger is refused, told so, and the name stays. */
    private static void rename(GameTestHelper helper) {
        Office office = Office.founded(helper);
        SettlementData data = SettlementData.get(helper.getLevel());
        data.setName(office.settlement(), "Oldtown");
        AdministratorMenu strangerWindow = office.open(office.stranger());
        AdministratorMenu mateWindow = office.open(office.mate());

        new SettlementTabData.Rename(strangerWindow.containerId, "Mine").handle(office.stranger());
        helper.assertValueEqual(office.settlement().name(), Optional.of("Oldtown"), "A stranger does not rename");
        helper.assertTrue(refusals(office.stranger()) == 1, "The stranger is told once: " + office.stranger().overlays());
        helper.assertTrue(strangerWindow.rename(office.stranger(), "Mine").orElseThrow().name().equals("Oldtown"),
                "The answer to the stranger holds the name as it is");

        new SettlementTabData.Rename(mateWindow.containerId, "Newtown").handle(office.mate());
        helper.assertValueEqual(office.settlement().name(), Optional.of("Newtown"), "A member renames");
        helper.assertTrue(office.mate().overlays().isEmpty(), "A member is refused nothing: " + office.mate().overlays());

        office.administrator().discard();
        helper.succeed();
    }

    /** A member recolours; a stranger is refused, told so, and the colour stays. */
    private static void recolour(GameTestHelper helper) {
        Office office = Office.founded(helper);
        int before = office.settlement().color();
        int other = otherColour(office.settlement());
        AdministratorMenu strangerWindow = office.open(office.stranger());
        AdministratorMenu mateWindow = office.open(office.mate());

        new SettlementTabData.Recolor(strangerWindow.containerId, other).handle(office.stranger());
        helper.assertValueEqual(office.settlement().color(), before, "A stranger does not recolour");
        helper.assertTrue(refusals(office.stranger()) == 1, "The stranger is told once: " + office.stranger().overlays());
        helper.assertValueEqual(strangerWindow.recolor(office.stranger(), other).orElseThrow().color(), before, "The answer to the stranger holds the colour as it is");

        new SettlementTabData.Recolor(mateWindow.containerId, other).handle(office.mate());
        helper.assertValueEqual(office.settlement().color(), other, "A member recolours");
        helper.assertTrue(office.mate().overlays().isEmpty(), "A member is refused nothing: " + office.mate().overlays());

        office.administrator().discard();
        helper.succeed();
    }

    /** "Try again" reaches the waiting settlers when a member presses it and none when a stranger does. */
    private static void tryAgain(GameTestHelper helper) {
        Office office = Office.founded(helper);
        BlockPos block = helper.absolutePos(LUMBERJACK_BLOCK);
        Settler bob = settler(helper, office.settlement(), new BlockPos(4, 1, 4));
        bob.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), block));
        long now = helper.getLevel().getGameTime();
        TestWaits.waitOn(bob, block, JobStatus.NO_TOOL, now);
        AdministratorMenu strangerWindow = office.open(office.stranger());
        AdministratorMenu mateWindow = office.open(office.mate());

        new SettlementTabData.TryAgain(strangerWindow.containerId).handle(office.stranger());
        helper.assertTrue(TestWaits.waits(bob, block, now), "A stranger makes nobody try again");
        helper.assertTrue(refusals(office.stranger()) == 1, "The stranger is told once: " + office.stranger().overlays());
        helper.assertValueEqual(strangerWindow.tryAgainAll(office.stranger()).orElseThrow().retried(), SettlementTabData.NOT_ASKED,
                "The answer to the stranger tells about no click");

        new SettlementTabData.TryAgain(mateWindow.containerId).handle(office.mate());
        helper.assertFalse(TestWaits.waits(bob, block, now), "A member makes the settler try again");
        helper.assertTrue(office.mate().overlays().isEmpty(), "A member is refused nothing: " + office.mate().overlays());

        office.administrator().discard();
        bob.discard();
        helper.succeed();
    }

    /**
     * The window has three payloads that change something, rename, recolour and "Try again": each is refused for a stranger
     * with one message and none for a member. The three that only read (the Chronicle, the Settlement numbers and the Roster)
     * answer a stranger and refuse nothing.
     */
    private static void everyPayloadIsGuarded(GameTestHelper helper) {
        Office office = Office.founded(helper);
        AdministratorMenu strangerWindow = office.open(office.stranger());
        AdministratorMenu mateWindow = office.open(office.mate());
        int id = strangerWindow.containerId;

        new SettlementTabData.Rename(id, "Mine").handle(office.stranger());
        new SettlementTabData.Recolor(id, otherColour(office.settlement())).handle(office.stranger());
        new SettlementTabData.TryAgain(id).handle(office.stranger());
        helper.assertTrue(refusals(office.stranger()) == 3, "One refusal per changing payload: " + refusals(office.stranger()));

        new SettlementTabData.Request(id).handle(office.stranger());
        new ChronicleTabData.Request(id, ChronicleTabData.NEWEST).handle(office.stranger());
        new RosterTabData.Request(id).handle(office.stranger());
        helper.assertTrue(refusals(office.stranger()) == 3, "The three reading payloads refuse nothing: " + refusals(office.stranger()));

        int mateId = mateWindow.containerId;
        new SettlementTabData.Rename(mateId, "Ours").handle(office.mate());
        new SettlementTabData.Recolor(mateId, otherColour(office.settlement())).handle(office.mate());
        new SettlementTabData.TryAgain(mateId).handle(office.mate());
        helper.assertTrue(office.mate().overlays().isEmpty(), "A member is refused nothing: " + office.mate().overlays());

        office.administrator().discard();
        helper.succeed();
    }

    /** A stranger reads the Chronicle, the Settlement numbers and the Roster: no tab answers empty. */
    private static void strangerReadsEveryTab(GameTestHelper helper) {
        Office office = Office.founded(helper);
        AdministratorMenu window = office.open(office.stranger());

        helper.assertTrue(window.chroniclePage(office.stranger(), ChronicleTabData.NEWEST).isPresent(), "The Chronicle answers");
        helper.assertTrue(window.settlementReport(office.stranger()).isPresent(), "The Settlement numbers answer");
        helper.assertTrue(window.rosterReport(office.stranger()).isPresent(), "The Roster answers");
        helper.assertTrue(refusals(office.stranger()) == 0, "Reading is not refused: " + office.stranger().overlays());

        office.administrator().discard();
        helper.succeed();
    }

    /** A settlement without a founder lets anybody rename and recolour, as before. */
    private static void openSettlement(GameTestHelper helper) {
        Office office = Office.unfounded(helper);
        int other = otherColour(office.settlement());
        AdministratorMenu window = office.open(office.stranger());

        helper.assertFalse(window.isReadOnly(), "Without a founder the window is not read only");
        new SettlementTabData.Rename(window.containerId, "Anyone").handle(office.stranger());
        new SettlementTabData.Recolor(window.containerId, other).handle(office.stranger());
        helper.assertValueEqual(office.settlement().name(), Optional.of("Anyone"), "Anyone renames");
        helper.assertValueEqual(office.settlement().color(), other, "Anyone recolours");
        helper.assertTrue(office.stranger().overlays().isEmpty(), "Nobody is refused: " + office.stranger().overlays());
        office.administrator().discard();
        helper.succeed();
    }

    /** An operator manages the settlement of somebody else. */
    private static void operator(GameTestHelper helper) {
        Office office = Office.founded(helper);
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", GameType.SURVIVAL, true);
        int other = otherColour(office.settlement());
        AdministratorMenu window = office.open(operator);

        helper.assertFalse(window.isReadOnly(), "An operator's window is not read only");
        new SettlementTabData.Rename(window.containerId, "Boss").handle(operator);
        new SettlementTabData.Recolor(window.containerId, other).handle(operator);
        helper.assertValueEqual(office.settlement().name(), Optional.of("Boss"), "An operator renames");
        helper.assertValueEqual(office.settlement().color(), other, "An operator recolours");
        helper.assertTrue(operator.overlays().isEmpty(), "An operator is refused nothing: " + operator.overlays());
        office.administrator().discard();
        helper.succeed();
    }
}
