package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.SettlerSpawner;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the revival of a settler with a Totem of Undying (vault {@code Jobs/Undertaker.md}, spec #393, ticket #396):
 * who can do it and with what, what comes back and what stays gone, and that a settler revived can die again.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class RevivalGameTests {

    private static final String NEAR_DEATH_TYPE = "near_death";
    private static final String REVIVED_LINE = "civmod.settler.revived";
    private static final String REVIVER = "test-listener";
    private static final int DAYS_DEAD = 2;
    private static final float REVIVED_HEALTH = 1.0F;
    /** Far more damage than a settler has health. */
    private static final float DEADLY_HIT = 100.0F;
    /** How far around a corpse a test looks for settlers and dropped items. */
    private static final double SEARCH_RANGE = 10.0;

    private RevivalGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "revival_brings_the_settler_back", RevivalGameTests::bringsTheSettlerBack);
            TestFunctions.register(helper, "revival_needs_the_totem", RevivalGameTests::needsTheTotem);
            TestFunctions.register(helper, "revival_ignores_a_full_settlement", RevivalGameTests::fullSettlement);
            TestFunctions.register(helper, "revival_without_a_settlement_is_homeless", RevivalGameTests::withoutSettlement);
            TestFunctions.register(helper, "revival_skips_what_is_taken_or_gone", RevivalGameTests::skipsWhatIsTakenOrGone);
            TestFunctions.register(helper, "revival_after_save_and_reload", RevivalGameTests::afterReload);
            TestFunctions.register(helper, "revived_settler_can_die_again", RevivalGameTests::diesAgain);
            TestFunctions.register(helper, "revival_simulates_no_time", RevivalGameTests::simulatesNoTime);
        });
    }

    /** A settler of a settlement with a past, gear, three jobs in an order of its own and a bed, and the player who revives it. */
    private record Fixture(ServiceGameTests.Scene scene, Settler settler, UUID id, List<SettlerJob> jobs, BlockPos clerk, BlockPos craft,
            BlockPos bed, List<ItemStack> gear, List<DiaryEntry> diary, List<Component> heard, ServerPlayer player) {

        ServerLevel level() {
            return (ServerLevel) settler.level();
        }

        void cleanUp(GameTestHelper helper) {
            TestPlayers.remove(player);
            ServiceGameTests.cleanUp(level(), scene);
            helper.succeed();
        }
    }

    private static Fixture member(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler settler = scene.performer();
        BlockPos post = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        BlockPos clerk = CorpseGameTests.workplace(helper, CorpseGameTests.CLERK, ModBlocks.CLERK_BLOCK.get(),
                settler, ModJobs.DELIVERYMAN.get());
        BlockPos craft = CorpseGameTests.workplace(helper, CorpseGameTests.CRAFT,
                ModBlocks.CRAFTSPERSON_BLOCK.get(), settler, ModJobs.CRAFTSPERSON.get());
        settler.setJobAuto(clerk, false);
        // A priority order the player chose, not the order of assignment.
        SettlementWorld.setJobs(level, settler, List.of(settler.jobAt(craft).orElseThrow(), settler.jobAt(post).orElseThrow(),
                settler.jobAt(clerk).orElseThrow()));
        Patterns.enforceLimit(level, craft, ModJobs.CRAFTSPERSON.get(), settler.getUUID(),
                CorpseGameTests.LIBRARY_LIMIT);
        BlockPos bed = VillagerConversionGameTests.bed(helper, CorpseGameTests.BED);
        SettlerBeds.claim(level, SettlementData.get(level), scene.settlement(), settler.getUUID(), bed);
        CorpseGameTests.giveAPastAndGear(settler);

        List<Component> heard = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, settler.position().add(1.0, 0.0, 1.0), heard::add);
        player.setGameMode(GameType.SURVIVAL);
        return new Fixture(scene, settler, settler.getUUID(), List.copyOf(settler.getJobs()), clerk, craft, bed,
                settler.getInventory().getItems().stream().map(ItemStack::copy).toList(),
                List.copyOf(settler.getPast().chronicle().entries()), heard, player);
    }

    /** The settler dies of a blow and leaves its corpse. */
    private static Corpse die(GameTestHelper helper, Fixture fixture) {
        fixture.settler().kill(fixture.level());
        return CorpseGameTests.onlyCorpse(helper, fixture.settler().blockPosition());
    }

    private static InteractionResult rightClick(ServerPlayer player, Corpse corpse, ItemStack held) {
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        return player.interactOn(corpse, InteractionHand.MAIN_HAND, corpse.position());
    }

    private static ItemStack totem() {
        return new ItemStack(Items.TOTEM_OF_UNDYING);
    }

    /** The settler revived at its corpse, with a Totem in the hand of the player. */
    private static Settler revive(GameTestHelper helper, Fixture fixture, Corpse corpse) {
        rightClick(fixture.player(), corpse, totem());
        helper.assertTrue(corpse.isRemoved(), "The corpse is gone");
        return living(helper, fixture);
    }

    private static Settler living(GameTestHelper helper, Fixture fixture) {
        List<Settler> found = fixture.level().getEntitiesOfClass(Settler.class,
                new AABB(fixture.settler().blockPosition()).inflate(SEARCH_RANGE), settler -> settler.getUUID().equals(fixture.id()));
        helper.assertTrue(found.size() == 1 && !found.getFirst().isRemoved(), "The settler lives again, once: " + found);
        return found.getFirst();
    }

    private static boolean says(List<Component> heard, String key) {
        return heard.stream().anyMatch(message -> message.getContents() instanceof TranslatableContents contents && contents.getKey().equals(key));
    }

    private static DiaryEntry nearDeathEntry(ServerLevel level, String reviver) {
        return new DiaryEntry(CivMod.id(NEAR_DEATH_TYPE), List.of(reviver), Optional.of(1L));
    }

    /**
     * A right click with a Totem brings the settler back where the corpse lay: 1 health, no effects and no protection, with name,
     * looks, skills, XP, gear and diary, a member again with its jobs in their order with the "Auto" switch and the library
     * limit, and its bed. The Totem is used up, the players near hear of it and the diary tells who did it.
     */
    private static void bringsTheSettlerBack(GameTestHelper helper) {
        Fixture fixture = member(helper);
        ServerLevel level = fixture.level();
        SettlementData data = SettlementData.get(level);
        Corpse corpse = die(helper, fixture);
        Vec3 lay = corpse.position();
        fixture.heard().clear();

        Settler revived = revive(helper, fixture, corpse);

        helper.assertTrue(revived.position().equals(lay), "It stands where the corpse lay: " + revived.position() + " / " + lay);
        helper.assertTrue(revived.isAlive() && revived.getHealth() == REVIVED_HEALTH, "1 health: " + revived.getHealth());
        helper.assertTrue(revived.getActiveEffects().isEmpty() && revived.getInvulnerableTime() == 0 && !revived.isInvulnerable(),
                "No effects and no protection: " + revived.getActiveEffects() + " / " + revived.getInvulnerableTime());
        List<DiaryEntry> diary = new ArrayList<>(fixture.diary());
        diary.add(nearDeathEntry(level, REVIVER));
        CorpseGameTests.assertPast(helper, revived, diary);
        helper.assertTrue(CorpseGameTests.same(revived.getInventory().getItems(), fixture.gear()), "All its gear: " + revived.getInventory().getItems());
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(corpse.blockPosition()).inflate(SEARCH_RANGE)).isEmpty(),
                "No gear dropped");

        Settlement settlement = fixture.scene().settlement();
        helper.assertTrue(revived.getSettlementId() == settlement.id() && settlement.members().contains(fixture.id()), "A member again");
        helper.assertTrue(revived.getJobs().equals(fixture.jobs()), "Its jobs in their order, with the switch: " + revived.getJobs());
        for (SettlerJob job : fixture.jobs()) {
            helper.assertTrue(JobAssignments.isAssignee(data, job.jobBlock(), fixture.id()), "Assigned again: " + job);
        }
        helper.assertTrue(JobBlockSite.blockAt(level, fixture.craft()).orElseThrow().workerLimit(ModJobs.CRAFTSPERSON.get(), fixture.id())
                .equals(Optional.of(CorpseGameTests.LIBRARY_LIMIT)), "Its library limit");
        helper.assertTrue(settlement.bedOf(fixture.id()).equals(Optional.of(fixture.bed())), "Its bed: " + settlement.bedOf(fixture.id()));

        helper.assertTrue(fixture.player().getItemInHand(InteractionHand.MAIN_HAND).isEmpty(), "The Totem is used up");
        helper.assertTrue(fixture.heard().stream().anyMatch(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REVIVED_LINE) && contents.getArgs().length == 2
                && contents.getArgs()[1].equals(fixture.player().getName())), "The chat line names the player: " + fixture.heard());
        String name = revived.getName().getString();
        helper.assertTrue(settlement.chronicle().equals(List.of(PeopleChronicleGameTests.line("death", 1, name),
                PeopleChronicleGameTests.line("revival", 1, name))), "The settlement chronicle: " + settlement.chronicle());

        revived.discard();
        fixture.cleanUp(helper);
    }

    /**
     * Only an item of the tag {@code civmod:revival_items} revives (by default the Totem of Undying): other items and an empty hand do
     * nothing, any player may, and a player in creative mode keeps the Totem.
     */
    private static void needsTheTotem(GameTestHelper helper) {
        Fixture fixture = member(helper);
        Corpse corpse = die(helper, fixture);
        ServerPlayer player = fixture.player();

        for (ItemStack other : List.of(ItemStack.EMPTY, new ItemStack(Items.STICK), new ItemStack(Items.GOLDEN_APPLE, 2))) {
            int count = other.getCount();
            rightClick(player, corpse, other);
            helper.assertFalse(corpse.isRemoved(), "Nothing revives with " + other);
            helper.assertTrue(player.getItemInHand(InteractionHand.MAIN_HAND).getCount() == count, "The item stays with the player");
        }

        player.setGameMode(GameType.CREATIVE);
        ItemStack held = new ItemStack(Items.TOTEM_OF_UNDYING, 2);
        rightClick(player, corpse, held);
        helper.assertTrue(corpse.isRemoved(), "A creative player revives too");
        helper.assertTrue(player.getItemInHand(InteractionHand.MAIN_HAND).getCount() == 2, "and keeps the Totem");
        living(helper, fixture).discard();
        fixture.cleanUp(helper);
    }

    /** A settlement that filled up meanwhile takes the settler back all the same. */
    private static void fullSettlement(GameTestHelper helper) {
        Fixture fixture = member(helper);
        Settlement settlement = fixture.scene().settlement();
        Corpse corpse = die(helper, fixture);
        Settler newcomer = ServiceGameTests.settler(helper, settlement, corpse.position(), "Newcomer", true);
        int limit = CivModConfig.MAX_SETTLERS_PER_SETTLEMENT.get();
        try {
            CivModConfig.MAX_SETTLERS_PER_SETTLEMENT.set(settlement.members().size());
            helper.assertTrue(SettlerSpawner.isFull(settlement), "The settlement is full");

            Settler revived = revive(helper, fixture, corpse);

            helper.assertTrue(settlement.members().contains(fixture.id()) && revived.getSettlementId() == settlement.id(),
                    "A member of the full settlement");
            helper.assertTrue(settlement.members().contains(newcomer.getUUID()), "The newcomer stays");
            revived.discard();
        } finally {
            CivModConfig.MAX_SETTLERS_PER_SETTLEMENT.set(limit);
        }
        newcomer.discard();
        fixture.cleanUp(helper);
    }

    /** The corpse outlives its settlement: the settler comes back homeless, without jobs or bed, and the line is still heard. */
    private static void withoutSettlement(GameTestHelper helper) {
        Fixture fixture = member(helper);
        ServerLevel level = fixture.level();
        Corpse corpse = die(helper, fixture);
        TestSettlements.dissolve(level, fixture.scene().settlement());
        helper.assertTrue(SettlementData.get(level).settlement(fixture.scene().settlement().id()).isEmpty(), "The settlement is gone");
        fixture.heard().clear();

        Settler revived = revive(helper, fixture, corpse);

        helper.assertTrue(revived.isHomeless() && revived.getJobs().isEmpty(), "Homeless, without jobs: " + revived.getSettlementId());
        helper.assertTrue(revived.getHealth() == REVIVED_HEALTH, "1 health: " + revived.getHealth());
        helper.assertTrue(revived.hasHome() && revived.getHomeRadius() == Settler.HOMELESS_RADIUS
                && revived.getHomePosition().equals(revived.blockPosition()),
                "Only a short stroll around where it stands, not the area of the old settlement: " + revived.getHomePosition() + " / " + revived.getHomeRadius());
        helper.assertTrue(CorpseGameTests.same(revived.getInventory().getItems(), fixture.gear()), "Its gear");
        helper.assertTrue(revived.getPast().chronicle().entries().contains(nearDeathEntry(level, REVIVER)), "The diary tells who did it");
        helper.assertTrue(says(fixture.heard(), REVIVED_LINE), "The players near it hear of it: " + fixture.heard());
        revived.discard();
        fixture.cleanUp(helper);
    }

    /**
     * A job whose only place another settler took meanwhile, a job whose block is gone and a bed that a newcomer sleeps in stay
     * with the others; the jobs that are free come back in their order.
     */
    private static void skipsWhatIsTakenOrGone(GameTestHelper helper) {
        Fixture fixture = member(helper);
        ServerLevel level = fixture.level();
        SettlementData data = SettlementData.get(level);
        Settlement settlement = fixture.scene().settlement();
        Corpse corpse = die(helper, fixture);
        Settler newcomer = ServiceGameTests.settler(helper, settlement, corpse.position(), "Newcomer", true);
        helper.assertTrue(SettlementWorld.assign(level, fixture.craft(), newcomer, ModJobs.CRAFTSPERSON.get()) == JobAssignments.AssignResult.OK,
                "The newcomer takes the only place of the Craftsperson");
        SettlerBeds.claim(level, data, settlement, newcomer.getUUID(), fixture.bed());
        helper.setBlock(CorpseGameTests.CLERK, Blocks.AIR);
        SettlementWorld.remove(level, fixture.clerk());
        helper.assertTrue(JobBlockSite.blockAt(level, fixture.clerk()).isEmpty(), "The Clerk Block is gone");

        Settler revived = revive(helper, fixture, corpse);

        SettlerJob post = fixture.jobs().get(1);
        helper.assertTrue(revived.getJobs().equals(List.of(post)), "Only the job that is free comes back: " + revived.getJobs());
        helper.assertFalse(JobAssignments.isAssignee(data, fixture.craft(), fixture.id()), "The Craftsperson place stays with the newcomer");
        helper.assertTrue(JobAssignments.isAssignee(data, fixture.craft(), newcomer.getUUID()), "and the newcomer keeps it");
        helper.assertTrue(settlement.bedOf(fixture.id()).isEmpty() && settlement.bedOf(newcomer.getUUID()).equals(Optional.of(fixture.bed())),
                "The newcomer keeps the bed");
        helper.assertTrue(settlement.members().contains(fixture.id()), "It is a member all the same");
        revived.discard();
        newcomer.discard();
        fixture.cleanUp(helper);
    }

    /** A corpse that was saved and loaded again revives like the one that was not, with everything it keeps. */
    private static void afterReload(GameTestHelper helper) {
        Fixture fixture = member(helper);
        ServerLevel level = fixture.level();
        Corpse corpse = die(helper, fixture);
        Corpse loaded = CorpseGameTests.reload(level, corpse);
        corpse.discard();
        level.addFreshEntity(loaded);

        Settler revived = revive(helper, fixture, loaded);

        helper.assertTrue(revived.getHealth() == REVIVED_HEALTH && revived.getJobs().equals(fixture.jobs()), "Health and jobs: " + revived.getJobs());
        helper.assertTrue(CorpseGameTests.same(revived.getInventory().getItems(), fixture.gear()), "Its gear");
        helper.assertTrue(fixture.scene().settlement().members().contains(fixture.id())
                && fixture.scene().settlement().bedOf(fixture.id()).equals(Optional.of(fixture.bed())), "Member and bed");
        helper.assertTrue(revived.getPast().chronicle().entries().contains(nearDeathEntry(level, REVIVER)), "The diary tells who did it");
        revived.discard();
        fixture.cleanUp(helper);
    }

    /** A revived settler is an ordinary member: it dies again, leaves a corpse again with what it took back, and can be revived again. */
    private static void diesAgain(GameTestHelper helper) {
        Fixture fixture = member(helper);
        ServerLevel level = fixture.level();
        Corpse first = die(helper, fixture);
        Settler revived = revive(helper, fixture, first);

        revived.hurtServer(level, level.damageSources().genericKill(), DEADLY_HIT);

        helper.assertTrue(revived.isRemoved(), "The corpse takes the place of the death animation again");
        Corpse second = CorpseGameTests.onlyCorpse(helper, first.blockPosition());
        helper.assertTrue(second.fallen().orElseThrow().jobs().stream().map(old -> old.job()).toList().equals(fixture.jobs()),
                "The new corpse remembers the jobs it took back: " + second.fallen().orElseThrow().jobs());
        helper.assertTrue(CorpseGameTests.same(second.fallen().orElseThrow().gear(level), fixture.gear()), "and the gear");

        Settler again = revive(helper, fixture, second);
        helper.assertTrue(again.getHealth() == REVIVED_HEALTH && again.getJobs().equals(fixture.jobs()), "Revived a second time");
        again.discard();
        fixture.cleanUp(helper);
    }

    /** The days it was dead are not simulated: no catch-up waits for the revived settler and it does not heal while dead. */
    private static void simulatesNoTime(GameTestHelper helper) {
        Fixture fixture = member(helper);
        ServerLevel level = fixture.level();
        Corpse corpse = die(helper, fixture);
        long now = level.getOverworldClockTime();
        var clock = level.registryAccess().getOrThrow(WorldClocks.OVERWORLD);
        level.getServer().clockManager().setTotalTicks(clock, now + DAYS_DEAD * DayClock.DAY_TICKS);

        Settler revived;
        try {
            revived = revive(helper, fixture, corpse);
        } finally {
            level.getServer().clockManager().setTotalTicks(clock, now);
        }

        helper.assertTrue(revived.getHealth() == REVIVED_HEALTH, "No healing for the time it was dead: " + revived.getHealth());
        helper.assertFalse(revived.getWork().hasPendingCatchUp(), "No catch-up waits");
        helper.startSequence().thenExecuteAfter(20, () -> {
            helper.assertFalse(revived.getWork().hasPendingCatchUp(), "and none starts later");
            revived.discard();
            fixture.cleanUp(helper);
        });
    }
}
