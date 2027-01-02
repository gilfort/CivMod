package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.GravestoneBlockEntity;
import com.gilfort.civmod.compat.ftbteams.FtbTeamsCompat;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.origin.Rescuer;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.ownership.TeamSource;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the ownership rule (spec #490, ticket #491; vault {@code Systems/Settlement.md}, decisions of 2026-12-11): who
 * manages a settlement, and the blocks a stranger cannot break. Players are server players with their own names, put into vanilla
 * scoreboard teams.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class OwnershipGameTests {

    private static final String REFUSED_KEY = "civmod.ownership.refused";

    private OwnershipGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "ownership_team_mate_manages", OwnershipGameTests::teamMateManages);
            TestFunctions.register(helper, "ownership_founder_without_team_manages_alone", OwnershipGameTests::foundersAlone);
            TestFunctions.register(helper, "ownership_follows_the_founder_to_a_new_team", OwnershipGameTests::followsTheFounder);
            TestFunctions.register(helper, "ownership_without_founder_is_open", OwnershipGameTests::withoutFounderIsOpen);
            TestFunctions.register(helper, "ownership_operator_manages_every_settlement", OwnershipGameTests::operatorManages);
            TestFunctions.register(helper, "ownership_renamed_founder_keeps_the_team", OwnershipGameTests::renamedFounder);
            TestFunctions.register(helper, "ownership_fake_player_is_exempt", OwnershipGameTests::fakePlayerIsExempt);
            TestFunctions.register(helper, "ownership_team_source_plugs_in", OwnershipGameTests::teamSourcePlugsIn);
            TestFunctions.register(helper, "ownership_ftb_teams_stay_optional", OwnershipGameTests::ftbTeamsStayOptional);
            TestFunctions.register(helper, "ownership_refusal_names_the_founder", OwnershipGameTests::refusalNamesTheFounder);
            TestFunctions.register(helper, "ownership_stranger_cannot_break_protected_blocks", OwnershipGameTests::strangerCannotBreak);
            TestFunctions.register(helper, "ownership_other_blocks_stay_breakable", OwnershipGameTests::otherBlocksStayBreakable);
            TestFunctions.register(helper, "ownership_member_breaks_protected_blocks", OwnershipGameTests::memberBreaks);
            TestFunctions.register(helper, "ownership_open_settlement_breaks_protected_blocks", OwnershipGameTests::openBreaks);
            TestFunctions.register(helper, "ownership_creative_gives_no_right_to_break", OwnershipGameTests::creativeGivesNoRight);
            TestFunctions.register(helper, "ownership_operator_and_fake_player_break", OwnershipGameTests::operatorAndFakePlayerBreak);
            TestFunctions.register(helper, "ownership_grave_is_protected_with_its_settlement", OwnershipGameTests::graveFollowsItsSettlement);
            TestFunctions.register(helper, "ownership_command_sets_the_founder", OwnershipGameTests::commandSetsTheFounder);
            TestFunctions.register(helper, "ownership_command_needs_a_settlement", OwnershipGameTests::commandNeedsASettlement);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** A settlement with a Center Block and one block of every kind a stranger may not break, and a plain one. */
    private record Site(ServerLevel level, Settlement settlement, BlockPos center, BlockPos jobBlock, BlockPos lantern, BlockPos plain) {

        BlockPos grave() {
            return center.offset(-3, 0, 0);
        }

        /** Makes a player the founder of the settlement. */
        void foundedBy(ServerPlayer founder) {
            appoint(level, settlement, founder.getUUID(), founder.getName().getString());
        }

        void foundedBy(UUID id, String name) {
            appoint(level, settlement, id, name);
        }
    }

    private static void appoint(ServerLevel level, Settlement settlement, UUID id, String name) {
        SettlementData.get(level).updateOrigins(settlement, origins -> origins.withFounder(new Rescuer(id, name, 0L)));
    }

    private static Site site(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(2, 6, 2));
        TestSettlements.centerAt(level, center);
        BlockPos jobBlock = center.offset(3, 0, 0);
        BlockPos lantern = center.offset(0, 0, 3);
        BlockPos plain = center.offset(0, 0, -3);
        level.setBlock(jobBlock, ModBlocks.LUMBERJACK_BLOCK.get().defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(lantern, ModBlocks.SETTLEMENT_LANTERN.get().defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(plain, Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
        Settlement settlement = SettlementData.get(level).settlementAt(center).orElseThrow();
        Site site = new Site(level, settlement, center, jobBlock, lantern, plain);
        level.setBlock(site.grave(), ModBlocks.GRAVESTONE.get().defaultBlockState(), Block.UPDATE_ALL);
        graveOf(level, site.grave(), settlement.id(), center);
        return site;
    }

    private static void graveOf(ServerLevel level, BlockPos at, int settlementId, BlockPos mortuary) {
        CompoundTag saved = new CompoundTag();
        saved.store(Entity.TAG_UUID, UUIDUtil.CODEC, UUID.randomUUID());
        FallenSettler dead = new FallenSettler(saved, settlementId, List.of(), Optional.empty(), 0L,
                new FallenSettler.Look(CivMod.id("plains"), List.of()), Optional.empty());
        ((GravestoneBlockEntity) level.getBlockEntity(at)).hold(dead, mortuary);
    }

    private static PlayerTeam team(GameTestHelper helper, Player... members) {
        Scoreboard scoreboard = helper.getLevel().getScoreboard();
        PlayerTeam team = scoreboard.addPlayerTeam("own_" + UUID.randomUUID().toString().substring(0, 8));
        for (Player member : members) {
            scoreboard.addPlayerToTeam(member.getScoreboardName(), team);
        }
        return team;
    }

    private static void dropTeams(GameTestHelper helper, PlayerTeam... teams) {
        for (PlayerTeam team : teams) {
            helper.getLevel().getScoreboard().removePlayerTeam(team);
        }
    }

    private static boolean manages(Site site, Player player) {
        return Ownership.mayManage(site.level(), site.settlement(), player);
    }

    private static boolean breaks(ServerPlayer player, BlockPos pos) {
        return player.gameMode.destroyBlock(pos);
    }

    private static void assertRefused(GameTestHelper helper, OwnershipPlayer player, int times, String founderName) {
        helper.assertTrue(player.overlays().size() == times, times + " action bar messages: " + player.overlays());
        helper.assertTrue(player.overlays().stream().allMatch(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY) && contents.getArgs()[0].equals(founderName)),
                "It says whose settlement it is: " + player.overlays());
    }

    // ---------------------------------------------------------------- who manages

    /** The founder and everyone in the founder's team manage the settlement; everyone else is a stranger. */
    private static void teamMateManages(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer mate = OwnershipPlayer.of(helper, "mate");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        OwnershipPlayer otherTeam = OwnershipPlayer.of(helper, "other");
        site.foundedBy(founder);
        PlayerTeam ours = team(helper, founder, mate);
        PlayerTeam theirs = team(helper, otherTeam);

        helper.assertTrue(manages(site, founder), "The founder manages");
        helper.assertTrue(manages(site, mate), "A player in the founder's team manages");
        helper.assertTrue(!manages(site, stranger), "A player without a team is a stranger");
        helper.assertTrue(!manages(site, otherTeam), "A player in another team is a stranger");
        dropTeams(helper, ours, theirs);
        helper.succeed();
    }

    /** Without a team the founder manages alone, also when another player has no team either. */
    private static void foundersAlone(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer other = OwnershipPlayer.of(helper, "other");
        site.foundedBy(founder);

        helper.assertTrue(manages(site, founder), "The founder manages alone");
        helper.assertTrue(!manages(site, other), "Two players without a team are no team");
        helper.succeed();
    }

    /** The settlement follows its founder: after a change of team the new team manages and the old one is out. */
    private static void followsTheFounder(GameTestHelper helper) {
        Site site = site(helper);
        Scoreboard scoreboard = helper.getLevel().getScoreboard();
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer oldMate = OwnershipPlayer.of(helper, "old");
        OwnershipPlayer newMate = OwnershipPlayer.of(helper, "new");
        site.foundedBy(founder);
        PlayerTeam red = team(helper, founder, oldMate);
        PlayerTeam blue = team(helper, newMate);
        helper.assertTrue(manages(site, oldMate) && !manages(site, newMate), "In the old team: the old mate manages");

        scoreboard.addPlayerToTeam(founder.getScoreboardName(), blue);

        helper.assertTrue(manages(site, newMate), "The new team manages");
        helper.assertTrue(!manages(site, oldMate), "The old team is out");
        helper.assertTrue(manages(site, founder), "The founder still manages");
        dropTeams(helper, red, blue);
        helper.succeed();
    }

    /** A settlement without a recorded founder is open to everyone. */
    private static void withoutFounderIsOpen(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer anyone = OwnershipPlayer.of(helper, "anyone");

        helper.assertTrue(site.settlement().origins().founder().isEmpty(), "Nobody founded it");
        helper.assertTrue(manages(site, anyone), "Open to everyone");
        helper.succeed();
    }

    /** An operator (permission level game masters) manages every settlement. */
    private static void operatorManages(GameTestHelper helper) {
        Site site = site(helper);
        site.foundedBy(OwnershipPlayer.of(helper, "founder"));
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", GameType.SURVIVAL, true);

        helper.assertTrue(manages(site, operator), "An operator manages a settlement of somebody else");
        helper.succeed();
    }

    /**
     * Vanilla teams list players by name: the founder's team is found by the founder's current name, with the stored name as the
     * fallback. A founder who got a new name keeps the team they are in now, and the team that lists the old name is out.
     */
    private static void renamedFounder(GameTestHelper helper) {
        Site site = site(helper);
        MinecraftServer server = helper.getLevel().getServer();
        OwnershipPlayer mate = OwnershipPlayer.of(helper, "mate");
        OwnershipPlayer oldTeamMember = OwnershipPlayer.of(helper, "oldmember");
        OwnershipPlayer unknownMate = OwnershipPlayer.of(helper, "unknownmate");
        UUID founderId = UUID.randomUUID();
        String oldName = "oldname" + founderId.toString().substring(0, 4);
        String newName = "newname" + founderId.toString().substring(0, 4);
        server.services().nameToIdCache().add(new NameAndId(founderId, newName));
        Scoreboard scoreboard = helper.getLevel().getScoreboard();
        PlayerTeam current = team(helper, mate);
        scoreboard.addPlayerToTeam(newName, current);
        PlayerTeam former = team(helper, oldTeamMember);
        scoreboard.addPlayerToTeam(oldName, former);

        site.foundedBy(founderId, oldName);
        helper.assertTrue(manages(site, mate), "The team of the current name manages");
        helper.assertTrue(!manages(site, oldTeamMember), "The team that lists the old name is out");

        UUID unknownId = UUID.randomUUID();
        String storedName = "stored" + unknownId.toString().substring(0, 4);
        PlayerTeam stored = team(helper, unknownMate);
        scoreboard.addPlayerToTeam(storedName, stored);
        site.foundedBy(unknownId, storedName);
        helper.assertTrue(manages(site, unknownMate), "A founder the server cannot name is found by the stored name");
        dropTeams(helper, current, former, stored);
        helper.succeed();
    }

    /** Fake players, such as the machines of other mods, are not affected. */
    private static void fakePlayerIsExempt(GameTestHelper helper) {
        Site site = site(helper);
        site.foundedBy(OwnershipPlayer.of(helper, "founder"));

        helper.assertTrue(manages(site, FakePlayerFactory.getMinecraft(helper.getLevel())), "A fake player manages");
        helper.succeed();
    }

    /** A team source another mod adds counts like the vanilla teams, and the callers do not change. */
    private static void teamSourcePlugsIn(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer friend = OwnershipPlayer.of(helper, "friend");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        site.foundedBy(founder);
        helper.assertTrue(!manages(site, friend), "No source knows the friend yet");

        Ownership.addTeamSource(new TeamSource() {
            @Override
            public boolean inFoundersTeam(MinecraftServer server, UUID founderId, String founderName, Player other) {
                return founderId.equals(founder.getUUID()) && other.getUUID().equals(friend.getUUID());
            }
        });

        helper.assertTrue(manages(site, friend), "The friend is in the founder's team of the added source");
        helper.assertTrue(!manages(site, stranger), "Everybody else is still a stranger");
        helper.succeed();
    }

    /**
     * FTB Teams is an optional mod: without it nothing registers, nothing loads, and the vanilla teams still decide. The test run
     * has no FTB Teams, so this is the case every player without the mod gets.
     */
    private static void ftbTeamsStayOptional(GameTestHelper helper) {
        helper.assertTrue(!ModList.get().isLoaded(FtbTeamsCompat.MOD_ID), "The test run has no FTB Teams");
        helper.assertTrue(!FtbTeamsCompat.registerIfLoaded(), "Nothing is registered without FTB Teams");

        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer mate = OwnershipPlayer.of(helper, "mate");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        site.foundedBy(founder);
        PlayerTeam team = team(helper, founder, mate);
        helper.assertTrue(manages(site, mate), "The vanilla team still makes a member");
        helper.assertTrue(!manages(site, stranger), "Everybody else is a stranger");
        dropTeams(helper, team);
        helper.succeed();
    }

    /** A refusal is an action bar message that names the founder, and no message goes to somebody who may. */
    private static void refusalNamesTheFounder(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        site.foundedBy(founder);

        helper.assertTrue(Ownership.mayManageOrTell(site.level(), site.settlement(), founder), "The founder may");
        helper.assertTrue(founder.overlays().isEmpty(), "and is told nothing");
        helper.assertTrue(!Ownership.mayManageOrTell(site.level(), site.settlement(), stranger), "A stranger may not");
        assertRefused(helper, stranger, 1, founder.getName().getString());
        helper.assertTrue(Ownership.founderName(site.level(), site.settlement()).equals(Optional.of(founder.getName().getString())),
                "The founder's name is there for the window header");
        helper.succeed();
    }

    // ---------------------------------------------------------------- the blocks

    /** A stranger cannot break the Center Block, a JobBlock, a Settlement Lantern or a grave of the settlement, and is told so. */
    private static void strangerCannotBreak(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        site.foundedBy(founder);

        for (BlockPos protectedBlock : List.of(site.center(), site.jobBlock(), site.lantern(), site.grave())) {
            BlockState before = site.level().getBlockState(protectedBlock);
            helper.assertTrue(!breaks(stranger, protectedBlock), "The stranger cannot break " + before.getBlock() + " at " + protectedBlock);
            helper.assertTrue(site.level().getBlockState(protectedBlock) == before, "It stands: " + before.getBlock());
        }
        assertRefused(helper, stranger, 4, founder.getName().getString());
        helper.assertTrue(site.level().getBlockEntity(site.grave()) instanceof GravestoneBlockEntity stone && stone.grave().isPresent(),
                "The grave still holds its settler");
        helper.assertTrue(SettlementData.get(site.level()).settlementAt(site.center()).isPresent(), "The settlement still has its center");
        helper.succeed();
    }

    /** The other blocks of a building stay breakable by everyone. */
    private static void otherBlocksStayBreakable(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        site.foundedBy(OwnershipPlayer.of(helper, "founder"));

        helper.assertTrue(breaks(stranger, site.plain()), "A stranger breaks a plank");
        helper.assertTrue(site.level().getBlockState(site.plain()).isAir(), "The plank is gone");
        helper.assertTrue(stranger.overlays().isEmpty(), "and nothing is said");
        helper.succeed();
    }

    /** A member breaks the protected blocks, also a team mate of the founder. */
    private static void memberBreaks(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer mate = OwnershipPlayer.of(helper, "mate");
        site.foundedBy(founder);
        PlayerTeam ours = team(helper, founder, mate);

        helper.assertTrue(breaks(founder, site.jobBlock()), "The founder breaks the JobBlock");
        helper.assertTrue(breaks(mate, site.lantern()), "A team mate breaks the lantern");
        helper.assertTrue(breaks(mate, site.grave()), "A team mate breaks the grave");
        helper.assertTrue(breaks(founder, site.center()), "The founder breaks the Center Block");
        helper.assertTrue(founder.overlays().isEmpty() && mate.overlays().isEmpty(), "Nobody is told off");
        dropTeams(helper, ours);
        helper.succeed();
    }

    /** Without a founder everybody may break the blocks, as before. */
    private static void openBreaks(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer anyone = OwnershipPlayer.of(helper, "anyone");

        helper.assertTrue(breaks(anyone, site.jobBlock()), "Anyone breaks the JobBlock");
        helper.assertTrue(breaks(anyone, site.grave()), "Anyone breaks the grave");
        helper.assertTrue(breaks(anyone, site.center()), "Anyone breaks the Center Block");
        helper.succeed();
    }

    /** Creative mode gives a stranger no right to break. */
    private static void creativeGivesNoRight(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer creative = OwnershipPlayer.of(helper, "creative", GameType.CREATIVE, false);
        site.foundedBy(OwnershipPlayer.of(helper, "founder"));

        helper.assertTrue(!breaks(creative, site.center()), "A creative stranger cannot break the Center Block");
        helper.assertTrue(!breaks(creative, site.jobBlock()), "nor the JobBlock");
        helper.succeed();
    }

    /** An operator and a fake player break the protected blocks as before. */
    private static void operatorAndFakePlayerBreak(GameTestHelper helper) {
        Site site = site(helper);
        site.foundedBy(OwnershipPlayer.of(helper, "founder"));
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", GameType.SURVIVAL, true);
        ServerPlayer fake = FakePlayerFactory.getMinecraft(helper.getLevel());

        helper.assertTrue(breaks(operator, site.jobBlock()), "An operator breaks the JobBlock");
        helper.assertTrue(breaks(fake, site.lantern()), "A fake player breaks the lantern");
        helper.assertTrue(breaks(fake, site.grave()), "A fake player breaks the grave");
        helper.succeed();
    }

    /**
     * A grave is protected for the settlers of a settlement with a founder only: a Gravestone nobody was buried in and the grave of a
     * settlement that is gone stay breakable.
     */
    private static void graveFollowsItsSettlement(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        site.foundedBy(OwnershipPlayer.of(helper, "founder"));
        BlockPos empty = site.center().offset(-5, 0, 0);
        BlockPos orphan = site.center().offset(-7, 0, 0);
        site.level().setBlock(empty, ModBlocks.GRAVESTONE.get().defaultBlockState(), Block.UPDATE_ALL);
        site.level().setBlock(orphan, ModBlocks.GRAVESTONE.get().defaultBlockState(), Block.UPDATE_ALL);
        graveOf(site.level(), orphan, site.settlement().id() + 1000, site.center());

        helper.assertTrue(!breaks(stranger, site.grave()), "The grave of a settler of the settlement is protected");
        helper.assertTrue(breaks(stranger, empty), "A stone nobody lies under is not");
        helper.assertTrue(breaks(stranger, orphan), "A grave of a settlement that is gone is not");
        helper.succeed();
    }

    // ---------------------------------------------------------------- the command

    /** The command makes the player the new founder of the settlement the sender stands in; the new team manages. */
    private static void commandSetsTheFounder(GameTestHelper helper) {
        Site site = site(helper);
        MinecraftServer server = helper.getLevel().getServer();
        OwnershipPlayer oldFounder = OwnershipPlayer.of(helper, "old");
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", GameType.SURVIVAL, true);
        OwnershipPlayer heir = OwnershipPlayer.of(helper, "heir");
        OwnershipPlayer heirsMate = OwnershipPlayer.of(helper, "heirmate");
        site.foundedBy(oldFounder);
        PlayerTeam heirs = team(helper, heir, heirsMate);
        server.services().nameToIdCache().add(new NameAndId(heir.getUUID(), heir.getName().getString()));
        operator.setPos(Vec3.atCenterOf(site.center()));

        server.getCommands().performPrefixedCommand(operator.createCommandSourceStack(), "civmod settlement founder " + heir.getName().getString());

        Rescuer founder = site.settlement().origins().founder().orElseThrow();
        helper.assertTrue(founder.player().equals(heir.getUUID()) && founder.name().equals(heir.getName().getString()),
                "The heir is the founder now: " + founder);
        helper.assertTrue(manages(site, heirsMate), "The heir's team manages");
        helper.assertTrue(!manages(site, oldFounder), "The old founder is a stranger");
        dropTeams(helper, heirs);
        helper.succeed();
    }

    /** Outside every settlement the command changes nothing. */
    private static void commandNeedsASettlement(GameTestHelper helper) {
        Site site = site(helper);
        MinecraftServer server = helper.getLevel().getServer();
        OwnershipPlayer oldFounder = OwnershipPlayer.of(helper, "old");
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", GameType.SURVIVAL, true);
        OwnershipPlayer heir = OwnershipPlayer.of(helper, "heir");
        site.foundedBy(oldFounder);
        server.services().nameToIdCache().add(new NameAndId(heir.getUUID(), heir.getName().getString()));
        operator.setPos(Vec3.atCenterOf(site.center().offset(5_000, 0, 5_000)));

        server.getCommands().performPrefixedCommand(operator.createCommandSourceStack(), "civmod settlement founder " + heir.getName().getString());

        helper.assertTrue(site.settlement().origins().founder().orElseThrow().player().equals(oldFounder.getUUID()), "The founder is unchanged");
        helper.succeed();
    }
}
