package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModJobs;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.KnightProfile;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Knight (spec #425, ticket #429): its shield, its pace and its later retreat, on a Guard Post with the Knight
 * unlocked.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class KnightGameTests {

    private static final BlockPos POST = ServiceGameTests.JOB_BLOCK;
    private static final int TWO_DECISIONS_TICKS = 220;
    private static final String RETREATING = "civmod.settler.status.retreating";
    private static final String RECOVERING = "civmod.settler.status.recovering";
    /** Far from the JobBlock, so a retreat takes a while and reads "Retreating". */
    private static final BlockPos FAR = new BlockPos(12, 1, 6);
    /** A Guard Post in the scene of the working Clerk. */
    private static final BlockPos CLERKS_POST = new BlockPos(1, 1, 13);

    private KnightGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "knight_walks_slower", KnightGameTests::walksSlower);
            register(helper, "knight_retreats_at_six", KnightGameTests::retreatsAtSix);
            register(helper, "knight_blocks_from_the_front", KnightGameTests::blocksFromTheFront);
            register(helper, "knight_raises_its_shield", KnightGameTests::raisesItsShield);
            register(helper, "knight_orders_a_shield", KnightGameTests::ordersAShield);
            register(helper, "knight_fetches_a_shield", KnightGameTests::fetchesAShield);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A Guard Post with the Knight unlocked and a settler working it as one. */
    private static ServiceGameTests.Scene scene(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        BlockPos post = helper.absolutePos(POST);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.SHIELD), "Knight unlocked");
        helper.assertTrue(SettlementWorld.switchJob(helper.getLevel(), post, scene.performer(), CivModJobs.KNIGHT.get()), "It is a Knight");
        return scene;
    }

    /** It walks at 70 % of a settler's speed while it is a Knight, and as everyone does once it is a Guard again. */
    private static void walksSlower(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler knight = scene.performer();
        helper.assertTrue(Math.abs(speed(knight) - 0.35) < 1.0E-9, "70 % of the settler's 0.5: " + speed(knight));
        knight.replaceJob(helper.absolutePos(POST), scene.job());
        helper.assertTrue(speed(knight) == 0.5, "A Guard walks as everyone: " + speed(knight));
        ServiceGameTests.cleanUp(helper.getLevel(), scene);
        helper.succeed();
    }

    private static double speed(Settler settler) {
        return settler.getAttributeValue(Attributes.MOVEMENT_SPEED);
    }

    /** At 7 of 20 health it stays on duty, at 6 it breaks off. */
    private static void retreatsAtSix(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler knight = scene.performer();
        knight.getWork().decideNow(helper.getLevel());
        GuardRetreatGameTests.teleport(helper, knight, FAR);
        knight.setHealth(7.0F);

        helper.startSequence()
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertFalse(GuardRetreatGameTests.says(knight, RETREATING) || GuardRetreatGameTests.says(knight, RECOVERING),
                            "7 of 20 stays on duty: " + knight.statusText().getString());
                    GuardRetreatGameTests.teleport(helper, knight, FAR);
                    knight.setHealth(6.0F);
                })
                .thenExecuteAfter(2, () -> {
                    helper.assertTrue(GuardRetreatGameTests.says(knight, RETREATING), "6 of 20 retreats: " + knight.statusText().getString());
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /**
     * A hit from the front is blocked one time in four at level 1 and every other time at level 100: no damage, and the shield
     * wears as a player's does. Arrows and creeper explosions count; nothing is blocked from behind, without a shield or by a
     * Guard that holds one.
     */
    private static void blocksFromTheFront(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = scene(helper);
        Settler knight = scene.performer();
        KnightProfile profile = new KnightProfile();
        helper.assertTrue(profile.blockChance(1) == 0.25 && profile.blockChance(100) == 0.5, "25 % at level 1, 50 % at level 100");
        knight.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.SHIELD));
        Zombie ahead = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, new BlockPos(2, 1, 4));
        face(knight, ahead, 2.0);
        DamageSource melee = level.damageSources().mobAttack(ahead);

        int atFirstLevel = blocked(helper, knight, melee, 400);
        helper.assertTrue(atFirstLevel > 65 && atFirstLevel < 135, "About 100 of 400 at level 1: " + atFirstLevel);
        skill(helper, knight, 100);
        int atTopLevel = blocked(helper, knight, melee, 400);
        helper.assertTrue(atTopLevel > 160 && atTopLevel < 240, "About 200 of 400 at level 100: " + atTopLevel);
        helper.assertValueEqual(shield(knight).getDamageValue(), 0, "Hits below 3 damage wear no shield");

        Arrow arrow = EntityTypes.ARROW.create(level, EntitySpawnReason.TRIGGERED);
        place(arrow, knight, 2.0);
        helper.assertTrue(blocked(helper, knight, level.damageSources().arrow(arrow, ahead), 100) > 0, "Arrows from the front");
        Creeper creeper = GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, new BlockPos(2, 1, 5));
        place(creeper, knight, 3.0);
        helper.assertTrue(blocked(helper, knight, level.damageSources().explosion(creeper, creeper), 100) > 0, "Creeper explosions");

        for (int hit = 0; hit < 100 && !shield(knight).isDamaged(); hit++) {
            hurt(helper, knight, melee, 5.0F);
        }
        helper.assertValueEqual(shield(knight).getDamageValue(), 6, "A blocked hit of 5 wears 6");
        helper.assertTrue(knight.getLastHurtByMob() == ahead, "A blocked attacker counts as one that hit");

        place(ahead, knight, -2.0);
        helper.assertValueEqual(blocked(helper, knight, level.damageSources().mobAttack(ahead), 100), 0, "Nothing from behind");
        place(ahead, knight, 2.0);
        knight.getInventory().setItem(Settler.OFFHAND, ItemStack.EMPTY);
        helper.assertValueEqual(blocked(helper, knight, melee, 100), 0, "Nothing without a shield");
        knight.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.SHIELD));
        knight.replaceJob(helper.absolutePos(POST), scene.job());
        helper.assertValueEqual(blocked(helper, knight, melee, 100), 0, "A Guard blocks nothing");
        ahead.discard();
        creeper.discard();
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    /**
     * A block raises the shield for a moment. While it is up the chance stays the Knight's: vanilla's own shield, which stops
     * every hit, does not count.
     */
    private static void raisesItsShield(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler knight = scene.performer();
        knight.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.SHIELD));
        Zombie ahead = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, new BlockPos(2, 1, 4));
        // A hit of its own would raise the shield again and blur when the first block ends.
        ahead.setNoAi(true);
        face(knight, ahead, 2.0);
        DamageSource melee = helper.getLevel().damageSources().mobAttack(ahead);
        for (int hit = 0; hit < 100 && !knight.isUsingItem(); hit++) {
            hurt(helper, knight, melee, 1.0F);
        }
        helper.assertTrue(knight.isUsingItem() && knight.getUsedItemHand() == InteractionHand.OFF_HAND, "The shield is up");

        helper.startSequence()
                .thenExecuteAfter(6, () -> {
                    helper.assertTrue(knight.isUsingItem(), "Still up");
                    face(knight, ahead, 2.0);
                    int blocked = blocked(helper, knight, melee, 200);
                    helper.assertTrue(blocked < 100, "About 50 of 200, not all of them: " + blocked);
                })
                .thenExecuteAfter(8, () -> {
                    helper.assertFalse(knight.isUsingItem(), "It lowers the shield again");
                    ahead.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /**
     * Without a shield it stays on duty with its weapon, shows a shield bubble and asks the Home Clerk for one shield; the
     * request ends with the Job.
     */
    private static void ordersAShield(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        ServerLevel level = helper.getLevel();
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        TestSettlements.setBlock(helper, CLERKS_POST, BuiltInRegistries.BLOCK.getValue(CivMod.id("guard_post")));
        BlockPos post = helper.absolutePos(CLERKS_POST);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.SHIELD), "Knight unlocked");
        Settler knight = ToolSupplyGameTests.worker(helper, SettlementData.get(level), settlement, post, post.offset(1, 0, 1), "Knight",
                CivModJobs.KNIGHT.get());
        knight.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_SWORD));
        knight.getWork().restoreToolNeeds(List.of());
        knight.getWork().decideNow(level);
        knight.getWork().decideNow(level);

        helper.assertTrue(knight.getWork().status(post) == JobStatus.GUARDING, "It stays on duty: " + knight.getWork().status(post));
        helper.assertTrue(bubbleForShield(knight), "The bubble shows a shield: " + knight.getWork().recentThoughts());
        helper.assertValueEqual(asked(settlement, knight), List.of(Items.SHIELD), "One request for a shield");
        knight.removeJob(post);
        helper.assertValueEqual(asked(settlement, knight), List.of(), "No request without the Job");
        ToolSupplyGameTests.finish(helper, knight);
    }

    /**
     * It fetches a shield and its weapon, an axe here, from the collect inventory; both stay with it when it becomes a Guard.
     */
    private static void fetchesAShield(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler knight = scene.performer();
        JobBlockEntity storage = helper.getBlockEntity(POST, JobBlockEntity.class);
        storage.setItem(0, new ItemStack(Items.SHIELD));
        storage.setItem(1, new ItemStack(Items.STONE_AXE));
        knight.getWork().decideNow(helper.getLevel());
        helper.assertTrue(bubbleForShield(knight), "No shield yet: " + knight.getWork().recentThoughts());

        helper.succeedWhen(() -> {
            helper.assertTrue(shield(knight).is(Items.SHIELD), "The shield is in the offhand slot: " + shield(knight));
            helper.assertTrue(knight.getOffhandItem().is(Items.SHIELD), "And on its arm: " + knight.getOffhandItem());
            helper.assertTrue(knight.getInventory().getItem(Settler.BELT_START).is(Items.STONE_AXE), "The axe is on its belt");
            knight.replaceJob(helper.absolutePos(POST), scene.job());
            knight.getWork().decideNow(helper.getLevel());
            helper.assertTrue(shield(knight).is(Items.SHIELD), "A Guard keeps the shield");
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    private static boolean bubbleForShield(Settler knight) {
        return knight.getWork().recentThoughts().stream()
                .anyMatch(show -> show.bubble() == ThoughtBubble.NO_TOOL && show.on() && show.icon() == Items.SHIELD);
    }

    private static List<Item> asked(Settlement settlement, Settler settler) {
        return settlement.requests().stream()
                .filter(request -> request.reservedFor().filter(ReservedFor.settler(settler.getUUID())::equals).isPresent())
                .map(request -> request.item().item()).toList();
    }

    private static void skill(GameTestHelper helper, Settler knight, int skill) {
        helper.getBlockEntity(POST, JobBlockEntity.class).setJobLevel(5);
        SettlementManager.setLevel(SettlementData.get(helper.getLevel()), helper.absolutePos(POST), 5, SettlementManager.Listener.NONE);
        knight.getSkills().set(CivModJobs.KNIGHT.get(), new SettlerSkills.Skill(skill, 0));
    }

    private static ItemStack shield(Settler settler) {
        return settler.getInventory().getItem(Settler.OFFHAND);
    }

    /** Puts something the given blocks south of the settler (negative: north of it). */
    private static void place(Entity entity, Settler settler, double blocksSouth) {
        entity.snapTo(settler.getX(), settler.getY(), settler.getZ() + blocksSouth);
    }

    /** Puts the attacker south of the settler and turns the settler's head there. */
    private static void face(Settler settler, Entity attacker, double blocksSouth) {
        place(attacker, settler, blocksSouth);
        settler.setYRot(0.0F);
        settler.setYHeadRot(0.0F);
        settler.setYBodyRot(0.0F);
    }

    /**
     * One hit on a settler in full health, outside the pause vanilla gives after a hit.
     *
     * @return whether it did no damage
     */
    private static boolean hurt(GameTestHelper helper, Settler settler, DamageSource source, float damage) {
        settler.setHealth(settler.getMaxHealth());
        settler.damageCooldownTime = 0;
        settler.hurtServer(helper.getLevel(), source, damage);
        // The knockback of many hits in one tick adds up and throws the settler off the floor. In a chunk the test does not force
        // it stops ticking, and its shield stays up.
        settler.setDeltaMovement(Vec3.ZERO);
        return settler.getHealth() == settler.getMaxHealth();
    }

    /** @return how many of the hits did no damage */
    private static int blocked(GameTestHelper helper, Settler settler, DamageSource source, int hits) {
        int blocked = 0;
        for (int hit = 0; hit < hits; hit++) {
            if (hurt(helper, settler, source, 1.0F)) {
                blocked++;
            }
        }
        settler.setHealth(settler.getMaxHealth());
        return blocked;
    }
}
