package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModEntityTypes;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of healing a settler by hand (vault {@code Systems/Health.md}, spec #357, ticket #360): a right click with a Potion
 * of Healing, a Potion of Regeneration or a golden apple.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class HandHealingGameTests {

    private static final BlockPos SPOT = new BlockPos(2, 1, 2);
    private static final Vec3 PLAYER_AT = new Vec3(2.5, 1.0, 3.5);
    /** A settler at this health is hurt but above the severe injury line (30 % of 20). */
    private static final float HURT = 8.0F;
    /** A settler at this health is severely injured: below 30 % of 20. */
    private static final float SEVERE = 2.0F;
    /** What a Potion of Healing gives back: 4 health. */
    private static final float HEALING_POTION = 4.0F;
    /** Regeneration heals once every 50 ticks at its first level; this leaves room for it. */
    private static final int REGENERATION_WAIT_TICKS = 80;

    private HandHealingGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "hand_healing_potion_of_healing", HandHealingGameTests::healingPotion);
            register(helper, "hand_healing_golden_apple_is_not_fed", HandHealingGameTests::goldenApple);
            register(helper, "hand_healing_severely_injured", HandHealingGameTests::severelyInjured);
            register(helper, "hand_healing_regeneration_potion", HandHealingGameTests::regenerationPotion);
            register(helper, "hand_healing_creative_keeps_the_item", HandHealingGameTests::creativeKeepsItem);
            register(helper, "hand_healing_healthy_settler_keeps_the_potion", HandHealingGameTests::healthyKeepsPotion);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A homeless settler that stands still, hurt down to the given health. */
    private static Settler hurtSettler(GameTestHelper helper, float health) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 at = Vec3.atBottomCenterOf(helper.absolutePos(SPOT));
        settler.snapTo(at.x, at.y, at.z, 0.0F, 0.0F);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.setHealth(health);
        return settler;
    }

    private static ServerPlayer player(GameTestHelper helper) {
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(PLAYER_AT));
        player.setGameMode(GameType.SURVIVAL);
        return player;
    }

    private static ItemStack potion(Holder<Potion> type, int count) {
        ItemStack stack = PotionContents.createItemStack(Items.POTION, type);
        stack.setCount(count);
        return stack;
    }

    private static void rightClick(ServerPlayer player, Settler settler, ItemStack held) {
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        player.interactOn(settler, InteractionHand.MAIN_HAND, settler.position());
    }

    /** What is left in the main hand: the stack the test gave the player may have been copied on the way. */
    private static int handCount(ServerPlayer player) {
        return player.getItemInHand(InteractionHand.MAIN_HAND).getCount();
    }

    private static void finish(GameTestHelper helper, Settler settler, ServerPlayer player) {
        settler.discard();
        TestPlayers.remove(player);
        helper.succeed();
    }

    // ---------------------------------------------------------------- tests

    /** A Potion of Healing heals 4 health, one potion is used up and the empty bottle goes back to the player. */
    private static void healingPotion(GameTestHelper helper) {
        Settler settler = hurtSettler(helper, HURT);
        ServerPlayer player = player(helper);
        ItemStack held = potion(Potions.HEALING, 2);
        rightClick(player, settler, held);
        helper.assertTrue(settler.getHealth() == HURT + HEALING_POTION, "The potion healed 4 health: " + settler.getHealth());
        helper.assertTrue(handCount(player) == 1, "One potion was used up: " + handCount(player));
        helper.assertTrue(player.getInventory().contains(stack -> stack.is(Items.GLASS_BOTTLE)), "The empty bottle went back to the player");
        finish(helper, settler, player);
    }

    /** A golden apple heals like in vanilla and is not eaten as food: the hunger of the settler stays as it was. */
    private static void goldenApple(GameTestHelper helper) {
        Settler settler = hurtSettler(helper, HURT);
        settler.getFood().setLevel(0);
        ServerPlayer player = player(helper);
        ItemStack held = new ItemStack(Items.GOLDEN_APPLE, 2);
        rightClick(player, settler, held);
        helper.assertTrue(settler.hasEffect(MobEffects.REGENERATION), "The golden apple gave Regeneration");
        helper.assertTrue(settler.hasEffect(MobEffects.ABSORPTION), "The golden apple gave Absorption");
        helper.assertTrue(handCount(player) == 1, "One apple was used up: " + handCount(player));
        helper.assertTrue(settler.getFood().level() == 0, "The apple was not fed as food: " + settler.getFood().level());
        finish(helper, settler, player);
    }

    /** A severely injured settler (below 30 %) is healed by hand too. */
    private static void severelyInjured(GameTestHelper helper) {
        Settler settler = hurtSettler(helper, SEVERE);
        ServerPlayer player = player(helper);
        rightClick(player, settler, potion(Potions.HEALING, 1));
        helper.assertTrue(settler.getHealth() == SEVERE + HEALING_POTION, "The severe injury was healed: " + settler.getHealth());
        finish(helper, settler, player);
    }

    /** A Potion of Regeneration puts the effect on the settler and the effect heals it over time. */
    private static void regenerationPotion(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // The effect heals on the settler's own ticks.
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = hurtSettler(helper, HURT);
        ServerPlayer player = player(helper);
        rightClick(player, settler, potion(Potions.REGENERATION, 1));
        helper.assertTrue(settler.hasEffect(MobEffects.REGENERATION), "The settler has Regeneration");
        helper.runAfterDelay(REGENERATION_WAIT_TICKS, () -> {
            helper.assertTrue(settler.getHealth() > HURT, "Regeneration healed it over time: " + settler.getHealth());
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
            finish(helper, settler, player);
        });
    }

    /** A creative player keeps the potion and gets no bottle, as in vanilla. */
    private static void creativeKeepsItem(GameTestHelper helper) {
        Settler settler = hurtSettler(helper, HURT);
        ServerPlayer player = player(helper);
        player.setGameMode(GameType.CREATIVE);
        ItemStack held = potion(Potions.HEALING, 2);
        rightClick(player, settler, held);
        helper.assertTrue(settler.getHealth() == HURT + HEALING_POTION, "The potion healed: " + settler.getHealth());
        helper.assertTrue(handCount(player) == 2, "The creative player keeps the potion: " + handCount(player));
        helper.assertFalse(player.getInventory().contains(stack -> stack.is(Items.GLASS_BOTTLE)), "No bottle for a creative player");
        finish(helper, settler, player);
    }

    /** A settler at full health does not waste the potion. */
    private static void healthyKeepsPotion(GameTestHelper helper) {
        Settler settler = hurtSettler(helper, 20.0F);
        ServerPlayer player = player(helper);
        ItemStack held = potion(Potions.HEALING, 1);
        try {
            rightClick(player, settler, held);
        } catch (RuntimeException e) {
            // The test player's connection cannot open the settler window; the potion is untouched either way.
        }
        helper.assertTrue(handCount(player) == 1, "The potion was not used: " + handCount(player));
        finish(helper, settler, player);
    }
}
