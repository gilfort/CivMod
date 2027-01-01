package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.job.NetherHazard;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.NetherReports;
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
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for the danger of a Netherminer's trip: the roll, the hit, the health and hunger gate and the warning. */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class NetherminerInjuryGameTests {

    private static final int ROLLS = 20_000;

    private NetherminerInjuryGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "netherminer_hit_roll", NetherminerInjuryGameTests::roll);
            TestFunctions.register(helper, "netherminer_hit_armor", NetherminerInjuryGameTests::armor);
            TestFunctions.register(helper, "netherminer_leaves_fit", NetherminerInjuryGameTests::leavesFit);
            TestFunctions.register(helper, "netherminer_hurt_on_trip", NetherminerInjuryGameTests::hurtOnTrip);
            TestFunctions.register(helper, "netherminer_returns_severe", NetherminerInjuryGameTests::returnsSevere);
            TestFunctions.register(helper, "netherminer_severe_message", NetherminerInjuryGameTests::severeMessage);
        });
    }

    /** A hit with the chance of the spec, 15 %, deals 2, 3 or 4; the bounds of the chance hold. */
    private static void roll(GameTestHelper helper) {
        RandomSource random = RandomSource.create(42L);
        int hits = 0;
        int[] seen = new int[5];
        for (int i = 0; i < ROLLS; i++) {
            int damage = NetherHazard.damage(random, 15, 2, 4);
            helper.assertTrue(damage == 0 || damage >= 2 && damage <= 4, "Damage " + damage);
            seen[damage]++;
            hits += damage > 0 ? 1 : 0;
        }
        helper.assertTrue(Math.abs(hits / (double) ROLLS - 0.15) < 0.01, "Hit share " + hits / (double) ROLLS);
        helper.assertTrue(seen[2] > 0 && seen[3] > 0 && seen[4] > 0, "Every damage from 2 to 4 comes");
        for (int i = 0; i < 100; i++) {
            helper.assertTrue(NetherHazard.damage(random, 0, 2, 4) == 0, "Never at 0 %");
            helper.assertTrue(NetherHazard.damage(random, 100, 3, 3) == 3, "Always at 100 %");
            helper.assertTrue(NetherHazard.damage(random, 100, 5, 1) == 5, "A maximum below the minimum counts as the minimum");
        }
        helper.succeed();
    }

    /**
     * The hit takes health, armor lowers it and wears, two hits in one tick both count, and no hit kills.
     */
    private static void armor(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = NetherminerGameTests.ground(helper, false);
        Settler bare = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, "Bare");
        Settler clad = NetherminerGameTests.netherminer(helper, NetherminerGameTests.SECOND_BLOCK, "Clad");
        GuardArmorGameTests.wear(clad, new ItemStack(Items.IRON_HELMET), new ItemStack(Items.IRON_CHESTPLATE),
                new ItemStack(Items.IRON_LEGGINGS), new ItemStack(Items.IRON_BOOTS));
        // The armor points of the body follow the inventory on the next ticks.
        helper.startSequence().thenIdle(5).thenExecute(() -> {
            NetherHazard.hit(level, bare, 4);
            NetherHazard.hit(level, clad, 4);
            helper.assertTrue(bare.getHealth() == bare.getMaxHealth() - 4, "Unarmored takes all of it: " + bare.getHealth());
            helper.assertTrue(clad.getHealth() > bare.getHealth(), "Armor lowers it: " + clad.getHealth());
            helper.assertTrue(clad.getClothing().worn(EquipmentSlot.CHEST).getDamageValue() == 1, "Armor wears by a hit");
            NetherHazard.hit(level, bare, 4);
            helper.assertTrue(bare.getHealth() == bare.getMaxHealth() - 8, "A second hit at once counts: " + bare.getHealth());
            for (int i = 0; i < 10; i++) {
                NetherHazard.hit(level, bare, 40);
            }
            helper.assertTrue(bare.isAlive() && bare.getHealth() >= 1.0F, "Never dies: " + bare.getHealth());
            NetherminerGameTests.finish(helper, forced, bare, clad);
        }).thenSucceed();
    }

    /** It stays home while it is hungry or below half health, and leaves from half health on. */
    private static void leavesFit(GameTestHelper helper) {
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler hurt = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, "Bruise");
        Settler hungry = NetherminerGameTests.netherminer(helper, NetherminerGameTests.SECOND_BLOCK, "Peckish");
        // Low enough that an hour of natural healing does not reach half health.
        hurt.setHealth(8.0F);
        hungry.getFood().setSaturation(0.0F);
        hungry.getFood().setLevel(SettlerFood.HUNGRY - 1);
        helper.startSequence()
                .thenIdle(150)
                .thenExecute(() -> {
                    helper.assertFalse(hurt.getWork().isInNether(), "Too hurt to leave");
                    helper.assertFalse(hungry.getWork().isInNether(), "Too hungry to leave");
                    hurt.setHealth(10.0F);
                })
                .thenWaitUntil(() -> helper.assertTrue(hurt.getWork().isInNether(), "Leaves from half health"))
                .thenExecute(() -> NetherminerGameTests.finish(helper, forced, hurt, hungry))
                .thenSucceed();
    }

    /** Each full hour behind the portal can hurt; while it is not severely injured it stays and works on. */
    private static void hurtOnTrip(GameTestHelper helper) {
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, "Scratch");
        settler.getWork().forceNetherDamage(3);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().isInNether(), "Behind the portal"))
                .thenExecute(() -> helper.assertTrue(settler.getHealth() == settler.getMaxHealth(), "No roll before an hour is over"))
                .thenWaitUntil(() -> helper.assertTrue(settler.getHealth() == settler.getMaxHealth() - 3, "Hurt after an hour: " + settler.getHealth()))
                .thenExecute(() -> {
                    helper.assertTrue(settler.getWork().isInNether() && settler.isInvisible(), "Still behind the portal");
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** Below 6 health it comes back at once with its finds, and does not leave again that day. */
    private static void returnsSevere(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, "Wounded");
        settler.getWork().forceNetherDamage(15);
        BlockPos jobBlock = helper.absolutePos(NetherminerGameTests.FIRST_BLOCK);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().isInNether(), "Behind the portal"))
                .thenWaitUntil(() -> helper.assertTrue(!settler.getWork().isInNether(), "Comes back"))
                .thenExecute(() -> {
                    helper.assertTrue(settler.getHealth() == settler.getMaxHealth() - 15 && !settler.isInvisible(),
                            "Back with " + settler.getHealth());
                    helper.assertTrue(!settler.getWork().buffer(jobBlock).isEmpty()
                            || !((Container) level.getBlockEntity(jobBlock)).isEmpty(), "With its finds");
                    // Fit again: still one trip a day.
                    settler.setHealth(settler.getMaxHealth());
                })
                .thenIdle(250)
                .thenExecute(() -> {
                    helper.assertFalse(settler.getWork().isInNether(), "No second trip that day");
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** The warning goes to the players who may manage, and only in a settlement with an Administrator. */
    private static void severeMessage(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(2, 1, 2));
        TestSettlements.centerAt(level, center);
        Settlement settlement = SettlementData.get(level).settlementAt(center).orElseThrow();
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        Ownership.appoint(level, settlement, founder.getUUID(), founder.getName().getString());
        List<ServerPlayer> online = List.of(founder, stranger);
        Component name = Component.literal("Wounded");

        NetherReports.severelyInjured(level, settlement, name, online);
        helper.assertTrue(founder.chat().isEmpty(), "No Administrator, no message: " + founder.chat());

        Settler administrator = ServiceGameTests.settler(helper, settlement, Vec3.atBottomCenterOf(center.offset(1, 0, 1)), "Ada", true);
        helper.assertTrue(SettlementWorld.assign(level, center, administrator, ModJobs.ADMINISTRATOR.get()) == JobAssignments.AssignResult.OK,
                "Assigned at the Center Block");
        NetherReports.severelyInjured(level, settlement, name, online);
        helper.assertTrue(founder.chat().size() == 1 && founder.chat().getFirst().getContents() instanceof TranslatableContents line
                && line.getKey().equals("civmod.nether.severely_injured") && ((Component) line.getArgs()[0]).getString().equals("Wounded"),
                "The founder reads it: " + founder.chat());
        helper.assertTrue(stranger.chat().isEmpty(), "A stranger hears nothing: " + stranger.chat());
        SettlementWorld.unassignAll(level, administrator);
        administrator.discard();
        helper.succeed();
    }
}
