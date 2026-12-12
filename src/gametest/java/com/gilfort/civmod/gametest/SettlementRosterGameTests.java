package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.RosterTabData;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobPlaces;
import com.gilfort.civmod.settlement.RosterEntry;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Roster tab of the Administrator window (vault {@code Jobs/Administrator.md}): every settler with its Jobs,
 * levels and missing needs, and every Job with its places.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SettlementRosterGameTests {

    private static final BlockPos CLERK = new BlockPos(2, 1, 2);
    private static final BlockPos SECOND_CLERK = new BlockPos(6, 1, 2);

    private SettlementRosterGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "settlement_roster_jobs", SettlementRosterGameTests::jobs);
            register(helper, "settlement_roster_settlers", SettlementRosterGameTests::settlers);
            register(helper, "settlement_roster_events", SettlementRosterGameTests::events);
            register(helper, "settlement_roster_unloaded", SettlementRosterGameTests::unloaded);
            register(helper, "settlement_roster_death", SettlementRosterGameTests::death);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A settlement of the level with a Clerk JobBlock at level 2, on a stone floor. */
    private static Settlement settlement(GameTestHelper helper) {
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        TestSettlements.setBlock(helper, CLERK, ModBlocks.CLERK_BLOCK.get());
        SettlementData data = SettlementData.get(helper.getLevel());
        SettlementManager.setLevel(data, helper.absolutePos(CLERK), 2, SettlementManager.Listener.NONE);
        return data.settlementAt(helper.absolutePos(CLERK)).orElseThrow();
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
    private record Office(Settler administrator, ServerPlayer player) {

        static Office of(GameTestHelper helper, Settlement settlement) {
            Settler administrator = member(helper, settlement, "Ada", new BlockPos(2, 1, 4));
            administrator.addJob(new SettlerJob(ModJobs.ADMINISTRATOR.get(), helper.absolutePos(CLERK)));
            ServerPlayer player = TestPlayers.addDeaf(helper, administrator.position());
            return new Office(administrator, player);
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

    /** An answer of the Roster tab as it arrives on the client. */
    private static RosterTabData.Report received(GameTestHelper helper, RosterTabData.Report report) {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(),
                ConnectionType.NEOFORGE);
        RosterTabData.Report.STREAM_CODEC.encode(buffer, report);
        return RosterTabData.Report.STREAM_CODEC.decode(buffer);
    }

    private static String places(RosterTabData.Report report, Job job) {
        return report.jobs().stream().filter(line -> line.job() == job).map(line -> line.taken() + "/" + line.places())
                .findFirst().orElse("not listed");
    }

    private static RosterEntry row(RosterTabData.Report report, String name) {
        return report.settlers().stream().filter(entry -> entry.name().getString().equals(name)).findFirst().orElseThrow();
    }

    private static RosterEntry.JobLevel held(Job job, int level) {
        return new RosterEntry.JobLevel(job.id(), level);
    }

    private static Component need(String key) {
        return Component.translatable("civmod.need." + key);
    }

    private static Component toolNeed(Job job) {
        return Component.translatable("civmod.need.tool.of", job.displayName());
    }

    // ---------------------------------------------------------------- the settlers

    /**
     * Every settler is listed with its Jobs, its level in each and the needs it misses: those of its tier and below, and its
     * tool needs.
     */
    private static void settlers(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        Office office = Office.of(helper, settlement);
        Settler bob = member(helper, settlement, "Bob", new BlockPos(4, 1, 4));
        try {
            SettlementWorld.assign(helper.getLevel(), helper.absolutePos(CLERK), bob, ModJobs.DELIVERYMAN.get());
            bob.getSkills().set(ModJobs.DELIVERYMAN.get(), new SettlerSkills.Skill(25, 0));
            bob.addJob(new SettlerJob(ModJobs.MINER.get(), helper.absolutePos(SECOND_CLERK)));
            AdministratorMenu menu = office.window(helper);

            RosterTabData.Report report = menu.rosterReport(office.player()).orElseThrow();

            List<String> names = report.settlers().stream().map(entry -> entry.name().getString()).toList();
            helper.assertValueEqual(names, List.of("Ada", "Bob"), "Every settler, in the order they joined");
            helper.assertValueEqual(row(report, "Ada").jobs(), List.of(held(ModJobs.ADMINISTRATOR.get(), 1)), "Ada's Job");
            helper.assertValueEqual(row(report, "Ada").missing(), List.of(need("fire")), "Tier 1: fed, but no hearth, and nothing of a higher tier");
            helper.assertValueEqual(row(report, "Bob").jobs(), List.of(held(ModJobs.DELIVERYMAN.get(), 25), held(ModJobs.MINER.get(), 1)),
                    "Bob's Jobs by priority");
            List<Component> missing = row(report, "Bob").missing();
            helper.assertTrue(missing.containsAll(List.of(need("fire"), need("bed"), need("clothing"), toolNeed(ModJobs.MINER.get()))),
                    "The needs up to tier 2 and the tool need: " + missing);
            helper.assertTrue(missing.stream().distinct().count() == missing.size(), "Each once: " + missing);
            helper.assertTrue(office.administrator().getWork().needsReport(helper.getLevel()).rows().stream()
                    .anyMatch(row -> !row.met() && row.name().equals(need("bed"))), "Ada has no bed either, a need of tier 2");
            helper.assertTrue(received(helper, report).equals(report), "And it arrives whole");
            helper.succeed();
        } finally {
            office.leave();
            bob.discard();
        }
    }

    /** What the settlement keeps of a settler, read without the window. */
    private static RosterEntry kept(Settlement settlement, Settler settler) {
        return settlement.rosterEntry(settler.getUUID()).orElseThrow();
    }

    /**
     * The settlement keeps what a settler is like as things happen to it, without the window: joining, a change of its Jobs, a
     * level-up and the morning check of its needs.
     */
    private static void events(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        Settler bob = member(helper, settlement, "Bob", new BlockPos(4, 1, 4));
        try {
            Component name = Component.literal("Bob");
            RosterEntry joined = new RosterEntry(name, List.of(), List.of());
            helper.assertValueEqual(kept(settlement, bob), joined, "Joined");

            bob.addJob(new SettlerJob(ModJobs.MINER.get(), helper.absolutePos(SECOND_CLERK)));
            helper.assertValueEqual(kept(settlement, bob).jobs(), List.of(held(ModJobs.MINER.get(), 1)), "A Job more");

            bob.getSkills().set(ModJobs.MINER.get(), new SettlerSkills.Skill(19, 0));
            Talent.gainExp(bob, ModJobs.MINER.get(), SkillRules.get().expToNext(19), SkillRules.MAX_LEVEL);
            helper.assertValueEqual(kept(settlement, bob).jobs(), List.of(held(ModJobs.MINER.get(), 20)), "A level more");

            bob.getWork().checkNeedsNow(helper.getLevel(), DayClock.day(helper.getLevel()));
            helper.assertValueEqual(kept(settlement, bob).missing(), List.of(need("fire"), toolNeed(ModJobs.MINER.get())),
                    "What the morning check missed");

            bob.removeJob(helper.absolutePos(SECOND_CLERK));
            helper.assertValueEqual(kept(settlement, bob).jobs(), List.of(), "The Job gone");

            bob.addJob(new SettlerJob(ModJobs.MINER.get(), helper.absolutePos(SECOND_CLERK)));
            bob.setJobs(List.of());
            helper.assertValueEqual(kept(settlement, bob).jobs(), List.of(), "All Jobs gone at once");
            helper.succeed();
        } finally {
            bob.discard();
        }
    }

    /** A settler that is not loaded is listed as it was last seen, also after the save is read again. */
    private static void unloaded(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        Office office = Office.of(helper, settlement);
        Settler bob = member(helper, settlement, "Bob", new BlockPos(4, 1, 4));
        try {
            bob.addJob(new SettlerJob(ModJobs.MINER.get(), helper.absolutePos(SECOND_CLERK)));
            bob.getWork().checkNeedsNow(helper.getLevel(), DayClock.day(helper.getLevel()));
            RosterEntry seen = new RosterEntry(Component.literal("Bob"), List.of(held(ModJobs.MINER.get(), 1)),
                    List.of(need("fire"), toolNeed(ModJobs.MINER.get())));
            bob.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            AdministratorMenu menu = office.window(helper);

            RosterTabData.Report report = menu.rosterReport(office.player()).orElseThrow();

            helper.assertValueEqual(row(report, "Bob"), seen, "As last seen");
            Optional<RosterEntry> loaded = SchoolGameTests.savedAndLoaded(helper).settlement(settlement.id()).orElseThrow()
                    .rosterEntry(bob.getUUID());
            helper.assertValueEqual(loaded, Optional.of(seen), "And after a restart");
            helper.succeed();
        } finally {
            office.leave();
        }
    }

    /** A settler that dies is listed no more. */
    private static void death(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        Office office = Office.of(helper, settlement);
        Settler bob = member(helper, settlement, "Bob", new BlockPos(4, 1, 4));
        try {
            AdministratorMenu menu = office.window(helper);
            bob.kill(helper.getLevel());

            RosterTabData.Report report = menu.rosterReport(office.player()).orElseThrow();

            List<String> names = report.settlers().stream().map(entry -> entry.name().getString()).toList();
            helper.assertValueEqual(names, List.of("Ada"), "Only the living");
            helper.assertTrue(settlement.rosterEntry(bob.getUUID()).isEmpty(), "Nothing kept of the dead");
            helper.succeed();
        } finally {
            office.leave();
            bob.discard();
        }
    }

    // ---------------------------------------------------------------- the jobs

    /** Every Job is listed once, with the places taken and offered summed over the JobBlocks of the settlement. */
    private static void jobs(GameTestHelper helper) {
        Settlement settlement = settlement(helper);
        TestSettlements.setBlock(helper, SECOND_CLERK, ModBlocks.CLERK_BLOCK.get());
        Office office = Office.of(helper, settlement);
        Settler bob = member(helper, settlement, "Bob", new BlockPos(4, 1, 4));
        try {
            SettlementWorld.assign(helper.getLevel(), helper.absolutePos(SECOND_CLERK), bob, ModJobs.DELIVERYMAN.get());
            AdministratorMenu menu = office.window(helper);

            RosterTabData.Report report = menu.rosterReport(office.player()).orElseThrow();

            helper.assertValueEqual(places(report, ModJobs.CLERK.get()), "0/2", "A Clerk place at each of the two blocks");
            helper.assertValueEqual(places(report, ModJobs.DELIVERYMAN.get()), "1/3", "Two places at level 2, one at level 1");
            helper.assertValueEqual(places(report, ModJobs.MINER.get()), "0/0", "No block offers it");
            helper.assertTrue(report.jobs().stream().map(JobPlaces.Line::job).toList().equals(ModJobs.REGISTRY.stream().toList()),
                    "Every Job once: " + report.jobs());
            helper.assertTrue(received(helper, report).equals(report), "And it arrives whole");
            helper.succeed();
        } finally {
            office.leave();
            bob.discard();
        }
    }
}
