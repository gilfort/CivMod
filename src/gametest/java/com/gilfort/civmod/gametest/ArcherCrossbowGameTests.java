package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModJobs;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.job.TestGuardSpecialization;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Archer's crossbow and the enchantments of bows and crossbows (vault {@code Jobs/Archer.md}, spec #425,
 * ticket #434). The enemies are creepers without AI, as in {@link ArcherGameTests}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ArcherCrossbowGameTests {

    private static final BlockPos NEAR = new BlockPos(11, 1, 2);
    /** Where an Archer stands that shoots along a row. */
    private static final BlockPos STAND = new BlockPos(2, 1, 2);
    /** A Guard Post next to the Clerk of {@link ToolSupplyGameTests#clerkWith}. */
    private static final BlockPos CLERKS_POST = new BlockPos(1, 1, 13);
    private static final int PLAIN_ARROWS = 16;
    /** Long enough for several checks of the fight and one more shot at level 1. */
    private static final int QUIET_TICKS = 100;

    private ArcherCrossbowGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "archer_shoots_a_crossbow", ArcherCrossbowGameTests::shoots);
            register(helper, "archer_crossbow_veteran",
                    test -> interval(test, 100, enchanted(test, Items.CROSSBOW, Enchantments.UNBREAKING, 3), new Shots(13.0F, 30)));
            register(helper, "archer_quick_charge",
                    test -> interval(test, 1, enchanted(test, Items.CROSSBOW, Enchantments.QUICK_CHARGE, 3), new Shots(9.0F, 45)));
            register(helper, "archer_takes_a_bow_before_a_crossbow", ArcherCrossbowGameTests::bowBeforeCrossbow);
            register(helper, "archer_fetches_a_bow_before_a_crossbow", ArcherCrossbowGameTests::fetchesTheBow);
            register(helper, "archer_uses_the_stronger_weapon", ArcherCrossbowGameTests::strongerWeapon);
            register(helper, "archer_holds_the_weapon_it_fights_with", ArcherCrossbowGameTests::holdsWhatItShoots);
            register(helper, "archer_keeps_its_crossbow_loaded", ArcherCrossbowGameTests::staysLoaded);
            register(helper, "archer_bow_enchantments", ArcherCrossbowGameTests::bowEnchantments);
            register(helper, "archer_multishot", ArcherCrossbowGameTests::multishot);
            register(helper, "archer_piercing", ArcherCrossbowGameTests::piercing);
            register(helper, "archer_infinity_keeps_its_arrow", test -> infinity(test, Items.ARROW, 1, 1));
            register(helper, "archer_infinity_uses_up_spectral_arrows", test -> infinity(test, Items.SPECTRAL_ARROW, 2, 0));
            register(helper, "archer_infinity_needs_one_arrow", ArcherCrossbowGameTests::needsOneArrow);
            register(helper, "archer_infinity_ends_the_arrow_request", ArcherCrossbowGameTests::firstArrowsEndTheRequest);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- tests

    /**
     * At level 1 a crossbow shot does 9 and comes every 3 seconds, with one arrow and one point of wear. The Archer loads the
     * crossbow in its hand and holds it aimed until the shot; the one on its belt is never loaded.
     */
    private static void shoots(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ArcherGameTests.armed(helper, new ItemStack(Items.CROSSBOW), new ItemStack(Items.ARROW, PLAIN_ARROWS));
        Settler settler = scene.performer();
        Creeper target = ArcherGameTests.creeper(helper, NEAR);
        ArcherGameTests.Hits hits = new ArcherGameTests.Hits(target);
        boolean[] loading = {false};
        boolean[] aimed = {false};
        helper.onEachTick(() -> {
            hits.look(helper, target);
            loading[0] |= settler.isUsingItem() && settler.getUseItem().is(Items.CROSSBOW);
            aimed[0] |= !settler.isUsingItem() && CrossbowItem.isCharged(settler.getMainHandItem());
        });

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertFalse(target.isAlive(), "The creeper dies: " + hits.hits))
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(hits.hits.getFirst().damage() == 9.0F, "A shot does 9: " + hits.hits);
                    helper.assertTrue(hits.between() >= 58 && hits.between() <= 60, "Every 3 seconds: " + hits.hits);
                    helper.assertValueEqual(ArcherGameTests.arrows(settler), PLAIN_ARROWS - 3, "Three shots, three arrows");
                    ItemStack crossbow = settler.getInventory().getItem(Settler.BELT_START);
                    helper.assertValueEqual(crossbow.getDamageValue(), 3, "One point of wear a shot");
                    helper.assertTrue(loading[0], "The crossbow was loaded");
                    helper.assertTrue(aimed[0], "And held aimed");
                    helper.assertFalse(CrossbowItem.isCharged(settler.getMainHandItem()), "Not after the fight: " + settler.getMainHandItem());
                    helper.assertFalse(CrossbowItem.isCharged(crossbow), "The belt crossbow stays empty");
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** What a hit does and how many ticks lie between two. */
    private record Shots(float damage, int ticks) {
    }

    /**
     * The first two hits of a crossbow at a level: at 100 they do 13 every 1.5 seconds, with Quick Charge III the 3 seconds are
     * 2.25 before the speed of the level.
     */
    private static void interval(GameTestHelper helper, int level, ItemStack crossbow, Shots expected) {
        ServiceGameTests.Scene scene = ArcherGameTests.scene(helper);
        Settler settler = scene.performer();
        ArcherGameTests.skill(helper, settler, level);
        settler.getInventory().setItem(Settler.BELT_START, crossbow);
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, PLAIN_ARROWS));
        settler.getWork().decideNow(helper.getLevel());
        Creeper target = sturdyCreeper(helper, NEAR);
        ArcherGameTests.Hits hits = new ArcherGameTests.Hits(target);
        helper.onEachTick(() -> hits.look(helper, target));

        helper.succeedWhen(() -> {
            helper.assertTrue(hits.hits.size() >= 2, "Two shots: " + hits.hits);
            helper.assertTrue(hits.hits.getFirst().damage() == expected.damage(), "Each does " + expected.damage() + ": " + hits.hits);
            helper.assertTrue(Math.abs(hits.between() - expected.ticks()) <= 1, "Every " + expected.ticks() + " ticks: " + hits.hits);
            target.discard();
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /** A creeper that lives through any two shots. */
    private static Creeper sturdyCreeper(GameTestHelper helper, BlockPos at) {
        Creeper creeper = ArcherGameTests.creeper(helper, at);
        creeper.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100.0);
        creeper.setHealth(100.0F);
        return creeper;
    }

    /** With both in the Clerk's store, the bow is held for it and the crossbow stays free. */
    private static void bowBeforeCrossbow(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.CROSSBOW), new ItemStack(Items.BOW)));
        ServerLevel level = helper.getLevel();
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        TestSettlements.setBlock(helper, CLERKS_POST, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(CLERKS_POST);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.BOW), "Archer unlocked");
        Settler settler = ToolSupplyGameTests.worker(helper, SettlementData.get(level), settlement, post, post.offset(1, 0, 1), "Archer",
                CivModJobs.ARCHER.get());
        // With a full stock of arrows, so that the weapon is all it looks for.
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, 64));
        settler.getWork().restoreToolNeeds(List.of());
        settler.getWork().decideNow(level);

        helper.assertValueEqual(ToolSupplyGameTests.free(level, clerk, Items.BOW), 0, "The bow of the store is held for it");
        helper.assertValueEqual(ToolSupplyGameTests.free(level, clerk, Items.CROSSBOW), 1, "The crossbow stays free");
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** With a crossbow and a bow in the collect inventory it takes the bow, wherever it lies. */
    private static void fetchesTheBow(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ArcherGameTests.scene(helper);
        Settler settler = scene.performer();
        JobBlockEntity storage = helper.getBlockEntity(ServiceGameTests.JOB_BLOCK, JobBlockEntity.class);
        storage.setItem(0, new ItemStack(Items.CROSSBOW));
        storage.setItem(1, new ItemStack(Items.BOW));
        settler.getWork().decideNow(helper.getLevel());

        helper.succeedWhen(() -> {
            ItemStack taken = settler.getInventory().getItem(Settler.BELT_START);
            helper.assertTrue(taken.is(Items.BOW), "The bow is on its belt: " + taken);
            helper.assertTrue(storage.getItem(0).is(Items.CROSSBOW), "The crossbow stays: " + storage.getItem(0));
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /**
     * With a bow and a crossbow on its belt it shoots the one with the higher damage per second. Plain ones are level at 3 a
     * second below skill 25, and the bow goes first. Quick Charge and Power count, and so does the bonus of the level: it is the
     * same for both, so it helps the bow that shoots more often.
     */
    private static void strongerWeapon(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ArcherGameTests.scene(helper);
        Settler settler = scene.performer();
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, PLAIN_ARROWS));
        ItemStack quickest = enchanted(helper, Items.CROSSBOW, Enchantments.QUICK_CHARGE, 3);
        ItemStack quick = enchanted(helper, Items.CROSSBOW, Enchantments.QUICK_CHARGE, 1);
        ItemStack plainBow = new ItemStack(Items.BOW);

        draws(helper, settler, new ItemStack(Items.CROSSBOW), plainBow, plainBow);
        draws(helper, settler, quickest, plainBow, quickest);
        ItemStack powerBow = enchanted(helper, Items.BOW, Enchantments.POWER, 1);
        draws(helper, settler, quickest, powerBow, powerBow);
        draws(helper, settler, quick, plainBow, quick);
        ArcherGameTests.skill(helper, settler, 100);
        ItemStack lastingBow = enchanted(helper, Items.BOW, Enchantments.UNBREAKING, 3);
        draws(helper, settler, quick, lastingBow, lastingBow);

        StationTypeGameTests.setLevel(helper, ServiceGameTests.JOB_BLOCK, 1);
        ServiceGameTests.cleanUp(helper.getLevel(), scene);
        helper.succeed();
    }

    private static void draws(GameTestHelper helper, Settler settler, ItemStack crossbow, ItemStack bow, ItemStack expected) {
        settler.getInventory().setItem(Settler.BELT_START, crossbow);
        settler.getInventory().setItem(Settler.BELT_START + 1, bow);
        ItemStack drawn = TestGuardSpecialization.drawsNow(settler);
        helper.assertTrue(ItemStack.matches(drawn, expected), "Of " + crossbow.getComponentsPatch() + " crossbow and "
                + bow.getComponentsPatch() + " bow it draws the " + expected + ": " + drawn);
    }

    /**
     * At level 100 a bow beats a crossbow with Quick Charge I, which would be the better one without the bonus of the level.
     * The Archer holds the bow on duty, in the fight and after it.
     */
    private static void holdsWhatItShoots(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ArcherGameTests.scene(helper);
        Settler settler = scene.performer();
        ArcherGameTests.skill(helper, settler, 100);
        settler.getInventory().setItem(Settler.BELT_START, enchanted(helper, Items.CROSSBOW, Enchantments.QUICK_CHARGE, 1));
        settler.getInventory().setItem(Settler.BELT_START + 1, enchanted(helper, Items.BOW, Enchantments.UNBREAKING, 3));
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, PLAIN_ARROWS));
        settler.getWork().decideNow(helper.getLevel());
        helper.assertTrue(settler.getMainHandItem().is(Items.BOW), "On duty it holds the bow: " + settler.getMainHandItem());
        Creeper target = sturdyCreeper(helper, NEAR);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(ArcherGameTests.status(helper, settler) == JobStatus.FIGHTING, "It fights"))
                .thenExecute(() -> {
                    helper.assertTrue(settler.getMainHandItem().is(Items.BOW), "It shoots the bow: " + settler.getMainHandItem());
                    target.discard();
                })
                .thenWaitUntil(() -> helper.assertTrue(ArcherGameTests.status(helper, settler) != JobStatus.FIGHTING, "The fight ends"))
                .thenExecute(() -> {
                    helper.assertTrue(settler.getMainHandItem().is(Items.BOW), "And holds it after: " + settler.getMainHandItem());
                    StationTypeGameTests.setLevel(helper, ServiceGameTests.JOB_BLOCK, 1);
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** A decision in the middle of a fight shows the new status and leaves the loaded crossbow in the hand. */
    private static void staysLoaded(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ArcherGameTests.armed(helper, new ItemStack(Items.CROSSBOW), new ItemStack(Items.ARROW, PLAIN_ARROWS));
        Settler settler = scene.performer();
        // Its next decision of its own is 99 ticks off, so the one below is the first to see the fight.
        settler.tickCount = SettlerWork.DECISION_INTERVAL * 100 + 1 - settler.getId();
        Creeper target = sturdyCreeper(helper, NEAR);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(CrossbowItem.isCharged(settler.getMainHandItem()), "Loaded"))
                .thenExecute(() -> {
                    settler.getWork().decideNow(helper.getLevel());
                    helper.assertTrue(CrossbowItem.isCharged(settler.getMainHandItem()), "Still loaded: " + settler.getMainHandItem());
                    target.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** The Archer on a spot of the scene with a weapon and plain arrows, on duty. */
    private static ServiceGameTests.Scene standing(GameTestHelper helper, ItemStack weapon, ItemStack arrows) {
        ServiceGameTests.Scene scene = ArcherGameTests.armed(helper, weapon, arrows);
        GuardRetreatGameTests.teleport(helper, scene.performer(), STAND);
        return scene;
    }

    /** Power adds to the damage on top of the shot's, Flame sets the target on fire and Punch throws it back. */
    private static void bowEnchantments(GameTestHelper helper) {
        ItemStack bow = enchanted(helper, Items.BOW, Enchantments.POWER, 5);
        enchant(helper, bow, Enchantments.PUNCH, 2);
        enchant(helper, bow, Enchantments.FLAME, 1);
        ServiceGameTests.Scene scene = standing(helper, bow, new ItemStack(Items.ARROW, PLAIN_ARROWS));
        Creeper target = sturdyCreeper(helper, NEAR);
        ArcherGameTests.Hits hits = new ArcherGameTests.Hits(target);
        boolean[] burnt = {false};
        double[] thrown = {0.0};
        helper.onEachTick(() -> {
            hits.look(helper, target);
            burnt[0] |= target.isOnFire();
            thrown[0] = Math.max(thrown[0], target.getDeltaMovement().horizontalDistance());
        });

        helper.succeedWhen(() -> {
            helper.assertFalse(hits.hits.isEmpty(), "It hits");
            // 6 of the shot and 3 more for every block per tick of the arrow's speed, as Power V does in vanilla.
            float damage = hits.hits.getFirst().damage();
            helper.assertTrue(damage >= 13.0F && damage <= 15.0F, "Power V: " + hits.hits);
            helper.assertTrue(burnt[0], "Flame");
            helper.assertTrue(thrown[0] > 1.0, "Punch II: " + thrown[0]);
            target.discard();
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /** A Multishot crossbow sends three arrows spread apart, takes one from the stock and wears three points. */
    private static void multishot(GameTestHelper helper) {
        ServiceGameTests.Scene scene = standing(helper, enchanted(helper, Items.CROSSBOW, Enchantments.MULTISHOT, 1),
                new ItemStack(Items.ARROW, PLAIN_ARROWS));
        Settler settler = scene.performer();
        Creeper target = sturdyCreeper(helper, NEAR);
        List<AbstractArrow> volley = new ArrayList<>();
        helper.onEachTick(() -> {
            if (volley.isEmpty()) {
                volley.addAll(helper.getLevel().getEntitiesOfClass(AbstractArrow.class, new AABB(settler.blockPosition()).inflate(20.0)));
            }
        });

        helper.succeedWhen(() -> {
            helper.assertValueEqual(volley.size(), 3, "Three arrows");
            helper.assertTrue(volley.stream().map(arrow -> Math.round(arrow.getYRot())).distinct().count() == 3,
                    "Spread apart: " + volley.stream().map(AbstractArrow::getYRot).toList());
            helper.assertValueEqual(ArcherGameTests.arrows(settler), PLAIN_ARROWS - 1, "One arrow of the stock");
            helper.assertValueEqual(settler.getInventory().getItem(Settler.BELT_START).getDamageValue(), 3, "Wear of three");
            target.discard();
            volley.forEach(AbstractArrow::discard);
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /** A Piercing arrow goes through the first creeper into the one behind it. */
    private static void piercing(GameTestHelper helper) {
        ServiceGameTests.Scene scene = standing(helper, enchanted(helper, Items.CROSSBOW, Enchantments.PIERCING, 2),
                new ItemStack(Items.ARROW, 1));
        Creeper first = sturdyCreeper(helper, new BlockPos(7, 1, 2));
        Creeper behind = sturdyCreeper(helper, new BlockPos(9, 1, 2));

        helper.succeedWhen(() -> {
            helper.assertTrue(first.getHealth() < first.getMaxHealth(), "The first is hit");
            helper.assertTrue(behind.getHealth() < behind.getMaxHealth(), "One arrow hits the second too");
            first.discard();
            behind.discard();
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /** Two shots with an Infinity bow: a plain arrow stays in the slot, spectral arrows are used up. */
    private static void infinity(GameTestHelper helper, Item arrow, int before, int after) {
        ServiceGameTests.Scene scene = standing(helper, enchanted(helper, Items.BOW, Enchantments.INFINITY, 1), new ItemStack(arrow, before));
        Settler settler = scene.performer();
        Creeper target = sturdyCreeper(helper, NEAR);
        ArcherGameTests.Hits hits = new ArcherGameTests.Hits(target);
        helper.onEachTick(() -> hits.look(helper, target));

        helper.succeedWhen(() -> {
            helper.assertTrue(hits.hits.size() >= 2, "Two shots: " + hits.hits);
            helper.assertValueEqual(ArcherGameTests.arrows(settler), after, "Arrows left");
            target.discard();
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /** With an Infinity bow one plain arrow is enough: it asks for none and shows no bubble. With none it asks for arrows. */
    private static void needsOneArrow(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        ServerLevel level = helper.getLevel();
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        TestSettlements.setBlock(helper, CLERKS_POST, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(CLERKS_POST);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.BOW), "Archer unlocked");
        Settler settler = ToolSupplyGameTests.worker(helper, SettlementData.get(level), settlement, post, post.offset(1, 0, 1), "Archer",
                CivModJobs.ARCHER.get());
        settler.getInventory().setItem(Settler.BELT_START, enchanted(helper, Items.BOW, Enchantments.INFINITY, 1));
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW));
        settler.getWork().restoreToolNeeds(List.of());
        settler.getWork().decideNow(level);
        helper.assertTrue(settlement.requests().isEmpty(), "One arrow is enough: " + settlement.requests());
        helper.assertTrue(settler.getWork().status(post) == JobStatus.GUARDING, "On duty: " + settler.getWork().status(post));
        helper.assertTrue(settler.getWork().recentThoughts().stream().noneMatch(show -> show.bubble() == ThoughtBubble.NO_ARROWS),
                "No bubble: " + settler.getWork().recentThoughts());

        settler.getInventory().setItem(Settler.OFFHAND, ItemStack.EMPTY);
        settler.getWork().decideNow(level);
        helper.assertTrue(settlement.requests().stream().anyMatch(request -> request.item().item() == Items.ARROW),
                "With none it asks: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** An open request for arrows ends with the first arrows an Infinity bow gets, though they are far from a full stock. */
    private static void firstArrowsEndTheRequest(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ArcherGameTests.scene(helper);
        ServerLevel level = helper.getLevel();
        Settler settler = scene.performer();
        settler.getInventory().setItem(Settler.BELT_START, enchanted(helper, Items.BOW, Enchantments.INFINITY, 1));
        Requests.postReserved(SettlementData.get(level), scene.settlement(), ItemKey.of(Items.ARROW), 64,
                helper.absolutePos(ServiceGameTests.JOB_BLOCK), ReservedFor.settler(settler.getUUID()));
        helper.getBlockEntity(ServiceGameTests.JOB_BLOCK, JobBlockEntity.class).setItem(0, new ItemStack(Items.ARROW, 10));
        settler.getWork().decideNow(level);

        helper.succeedWhen(() -> {
            helper.assertValueEqual(ArcherGameTests.arrows(settler), 10, "It takes what is there");
            helper.assertTrue(scene.settlement().requests().isEmpty(), "And asks for no more: " + scene.settlement().requests());
            ServiceGameTests.cleanUp(level, scene);
        });
    }

    private static void enchant(GameTestHelper helper, ItemStack stack, ResourceKey<Enchantment> enchantment, int level) {
        stack.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment), level);
    }

    private static ItemStack enchanted(GameTestHelper helper, Item item, ResourceKey<Enchantment> enchantment, int level) {
        ItemStack stack = new ItemStack(item);
        enchant(helper, stack, enchantment, level);
        return stack;
    }
}
