package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.entertainment.Tavern;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.inn.TestReputation;
import com.gilfort.civmod.inn.VisitorStroll;
import com.gilfort.civmod.job.NeedState;
import com.gilfort.civmod.job.NeedsReport;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.npc.Children;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.registry.ModClothing.ClothSet;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.AutoAssignment;
import com.gilfort.civmod.settlement.Birth;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Cushion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of how a child lives (vault {@code Systems/Children.md}): what it needs, where it stays and what is closed to it.
 * Damage is in {@link VulnerabilityGameTests}, targeting in {@link MobTargetsGameTests}, the empty pantry in
 * {@link ScheduleRulesGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ChildLifeGameTests {

    private static final BlockPos JOB_BLOCK = new BlockPos(1, 1, 1);
    private static final BlockPos CAMPFIRE = new BlockPos(4, 1, 6);
    private static final BlockPos BED = new BlockPos(1, 1, 3);
    private static final BlockPos STAND = new BlockPos(2, 1, 7);
    private static final BlockPos FAR = new BlockPos(8, 1, 8);
    /** A hungry settler: under the hunger mark, with food left. */
    private static final int HUNGRY_FOOD = 5;

    private ChildLifeGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "child_life_needs", ChildLifeGameTests::needs);
            register(helper, "child_life_not_dressed", ChildLifeGameTests::notDressed);
            register(helper, "child_life_no_reputation", ChildLifeGameTests::noReputation);
            register(helper, "child_life_no_tavern", ChildLifeGameTests::noTavern);
            register(helper, "child_life_no_foraging", ChildLifeGameTests::noForaging);
            register(helper, "child_life_homeless", ChildLifeGameTests::homeless);
            register(helper, "child_life_parent_dies", ChildLifeGameTests::parentDies);
            register(helper, "child_life_jobs_tab", ChildLifeGameTests::jobsTab);
            register(helper, "child_life_stays_at_home", ChildLifeGameTests::staysAtHome);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    private static Settler child(GameTestHelper helper, Settlement settlement) {
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, STAND);
        child.setNoAi(true);
        return child;
    }

    private static Settler adult(GameTestHelper helper, Settlement settlement, String name) {
        Settler adult = TestChildren.settler(helper, settlement, name, Gender.MALE, STAND);
        adult.setNoAi(true);
        return adult;
    }

    private static List<String> needNames(GameTestHelper helper, Settler settler) {
        return settler.getWork().needsReport(helper.getLevel()).rows().stream().map(NeedsReport.Row::name)
                .map(Component::getString).toList();
    }

    private static int daysLeft(GameTestHelper helper, Settler child) {
        return SettlementData.get(helper.getLevel()).births().of(child.getUUID()).orElseThrow().daysLeft();
    }

    // ---------------------------------------------------------------- needs

    /** Food and a hearth fire, and a missing one lowers nothing. */
    private static void needs(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler child = child(helper, settlement);
        Settler adult = adult(helper, settlement, "Adam");
        ServerLevel level = helper.getLevel();

        List<String> expected = List.of(Component.translatable("civmod.need.food").getString(),
                Component.translatable("civmod.need.fire").getString());
        helper.assertTrue(needNames(helper, child).equals(expected), "A child's needs: " + needNames(helper, child));
        helper.assertTrue(needNames(helper, adult).size() > expected.size(), "A settler sees all of them: " + needNames(helper, adult));

        // No hearth: the fire need is missed on one morning after the other.
        long day = DayClock.day(level);
        for (int later = 0; later < 3; later++) {
            child.getWork().checkNeedsNow(level, day + later);
        }
        helper.assertTrue(child.getWork().needState().workTier() == NeedState.MAX_TIER,
                "Nothing was lowered: " + child.getWork().needState());
        helper.succeed();
    }

    // ---------------------------------------------------------------- clothing

    /** A piece of clothing in the hand opens the child's window and stays with the player. */
    private static void notDressed(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler child = child(helper, settlement);
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(3.5, 1.0, 7.5)));
        player.getAbilities().instabuild = false;
        player.setItemInHand(InteractionHand.MAIN_HAND, ClothingNeedGameTests.piece(ClothSet.SIMPLE, ArmorType.HELMET, 0));

        boolean opened = false;
        try {
            player.interactOn(child, InteractionHand.MAIN_HAND, child.position());
        } catch (RuntimeException e) {
            // The test player's connection cannot take the packet that opens a window: the click tried to.
            opened = String.valueOf(e.getMessage()).contains("advanced_open_screen");
            if (!opened) {
                throw e;
            }
        }

        ItemStack worn = child.getItemBySlot(EquipmentSlot.HEAD);
        helper.assertTrue(worn.isEmpty(), "Not dressed: " + worn);
        helper.assertTrue(player.getMainHandItem().getCount() == 1, "The piece stays in the hand: " + player.getMainHandItem());
        helper.assertTrue(opened, "The window opens");
        TestPlayers.remove(player);
        helper.succeed();
    }

    // ---------------------------------------------------------------- reputation

    private static void noReputation(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        helper.setBlock(CAMPFIRE, Blocks.CAMPFIRE);
        child(helper, settlement);
        double alone = TestReputation.of(helper.getLevel(), settlement);
        helper.assertTrue(alone == 0.0, "A child counts nothing: " + alone);

        adult(helper, settlement, "Adam");
        double withAdult = TestReputation.of(helper.getLevel(), settlement);
        helper.assertTrue(withAdult == 1.0, "The settler beside it does: " + withAdult);
        helper.succeed();
    }

    // ---------------------------------------------------------------- Tavern

    /** In the evening a child books no seat, and a missed evening pays it nothing. */
    private static void noTavern(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pantry = TavernGameTests.pantry(helper);
        Settlement settlement = SettlementData.get(level).settlementAt(pantry).orElseThrow();
        Settler host = TavernGameTests.settler(helper, pantry, new BlockPos(2, 1, 2));
        TavernGameTests.host(helper, pantry, host);
        Cushion cushion = TavernGameTests.cushion(helper, new BlockPos(5, 1, 1), 0.0F);
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, new BlockPos(5, 1, 2));
        child.setNoAi(true);
        child.getFood().setLevel(SettlerFood.MAX);
        long day = DayClock.day(level);

        child.getWork().decideNow(level);
        helper.assertTrue(child.getWork().tavernSeat(day).isEmpty(), "A child books no seat");
        Tavern.catchUp(level, child, day);
        helper.assertTrue(child.getWork().entertainment().value() == 0.0, "No points: " + child.getWork().entertainment());

        Settler guest = TavernGameTests.settler(helper, pantry, new BlockPos(3, 1, 4));
        guest.getFood().setLevel(SettlerFood.MAX);
        guest.getWork().decideNow(level);
        helper.assertTrue(guest.getWork().tavernSeat(day).isPresent(), "A settler books that seat");
        cushion.discard();
        TavernGameTests.end(helper, pantry, List.of(host, child, guest));
        helper.succeed();
    }

    // ---------------------------------------------------------------- empty pantry

    private static void noForaging(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler child = child(helper, settlement);
        Settler adult = adult(helper, settlement, "Adam");
        child.getFood().setLevel(HUNGRY_FOOD);
        adult.getFood().setLevel(HUNGRY_FOOD);

        for (int decision = 0; decision < 3; decision++) {
            child.getWork().decideNow(level);
        }
        helper.assertFalse(child.getFood().isForaging() || child.getFood().isAway(), "The child stays");
        adult.getWork().decideNow(level);
        helper.assertTrue(adult.getFood().isForaging(), "A settler in the same spot forages");
        helper.succeed();
    }

    // ---------------------------------------------------------------- homeless, parents

    /** A homeless child cannot be dismissed, pauses, and gets no job when it lives in a settlement again. */
    private static void homeless(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SettlementData data = SettlementData.get(level);
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler child = child(helper, settlement);
        long day = DayClock.day(level);

        data.removeMember(settlement, child.getUUID());
        child.becomeHomeless();
        SettlerInfo info = SettlerInfo.of(child);
        helper.assertFalse(info.dismissable(), "No Dismiss button");
        ServerPlayer player = TestPlayers.add(helper, child.position());
        new SettlerMenu(1, player.getInventory(), child, info).clickMenuButton(player, SettlerMenu.BUTTON_DISMISS);
        child.dismiss();
        helper.assertTrue(child.isAlive(), "Still there after a forged click");
        Children.morning(level, settlement, day + 1, MasteryRolls.never());
        helper.assertTrue(daysLeft(helper, child) == 7, "Nothing counts while homeless: " + daysLeft(helper, child));

        child.joinSettlement(data, settlement);
        AutoAssignment.setAuto(level, helper.absolutePos(JOB_BLOCK), ModJobs.LUMBERJACK.get(), true);
        AutoAssignment.morning(level, settlement);
        helper.assertTrue(child.getJobs().isEmpty(), "No job: " + child.getJobs());
        Children.morning(level, settlement, day + 2, MasteryRolls.never());
        helper.assertTrue(daysLeft(helper, child) == 6, "It counts again: " + daysLeft(helper, child));
        TestPlayers.remove(player);
        helper.succeed();
    }

    private static void parentDies(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SettlementData data = SettlementData.get(level);
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler mother = TestChildren.settler(helper, settlement, "Berta", Gender.FEMALE, STAND);
        Settler father = adult(helper, settlement, "Adam");
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, STAND, mother.getUUID(), father.getUUID());
        BlockPos bed = VillagerConversionGameTests.bed(helper, BED);
        SettlerBeds.claim(level, data, settlement, child.getUUID(), bed);
        Birth before = data.births().of(child.getUUID()).orElseThrow();

        mother.kill(level);
        CorpseGameTests.onlyCorpse(helper, mother.blockPosition()).discard();

        helper.assertTrue(child.isChild() && data.births().of(child.getUUID()).equals(Optional.of(before)),
                "The same child of the same parents: " + data.births().of(child.getUUID()));
        helper.assertTrue(settlement.members().contains(child.getUUID()) && settlement.bedOf(child.getUUID()).equals(Optional.of(bed)),
                "Still at home");
        Children.morning(level, settlement, DayClock.day(level) + 1, MasteryRolls.never());
        helper.assertTrue(daysLeft(helper, child) == 6, "It goes on growing up: " + daysLeft(helper, child));
        helper.succeed();
    }

    // ---------------------------------------------------------------- window

    private static void jobsTab(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Component childLine = SettlerInfo.of(child(helper, settlement)).jobsFooter();
        helper.assertTrue(childLine.equals(Component.translatable("civmod.gui.settler.jobs.child")), "A child's Jobs tab: " + childLine);
        Component adultLine = SettlerInfo.of(adult(helper, settlement, "Adam")).jobsFooter();
        helper.assertTrue(adultLine.equals(Component.translatable("civmod.gui.settler.laborer")), "A settler's: " + adultLine);
        helper.succeed();
    }

    // ---------------------------------------------------------------- at home

    /** By day a child with a bed keeps to it: its home is around the bed, and a child that is farther off strolls back. */
    private static void staysAtHome(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        BlockPos bed = VillagerConversionGameTests.bed(helper, BED);
        Settler child = child(helper, settlement);
        SettlerBeds.claim(level, SettlementData.get(level), settlement, child.getUUID(), bed);
        child.checkMembership(level);

        helper.assertTrue(child.getHomePosition().equals(bed) && child.getHomeRadius() == SettlerWork.restRadius(),
                "Home is the bed: " + child.getHomePosition() + " radius " + child.getHomeRadius());
        child.snapTo(Vec3.atBottomCenterOf(bed.south(2)), 0.0F, 0.0F);
        helper.assertTrue(VisitorStroll.homeward(child).isEmpty(), "Near the bed it strolls as it likes");

        child.snapTo(Vec3.atBottomCenterOf(helper.absolutePos(FAR)), 0.0F, 0.0F);
        child.setOnGround(true);
        Vec3 home = Vec3.atBottomCenterOf(bed);
        double away = child.position().distanceTo(home);
        Optional<Vec3> hop = Optional.empty();
        for (int attempt = 0; attempt < 20 && hop.isEmpty(); attempt++) {
            hop = VisitorStroll.homeward(child);
        }
        helper.assertTrue(hop.isPresent() && hop.get().distanceTo(home) < away, "Heads back: " + hop);
        helper.succeed();
    }
}
