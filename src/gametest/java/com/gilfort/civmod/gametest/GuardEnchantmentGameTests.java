package com.gilfort.civmod.gametest;

import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.job.GuardCombat;
import com.gilfort.civmod.job.JobBuffer;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the enchantments on a Guard's weapon (vault {@code Jobs/Guard.md}, spec #425, ticket #428): they act in the hit
 * and in the loot as in vanilla, with the bonus of the level on top, there is no sweeping attack, and the pick of the belt
 * rates the damage they add against every target.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardEnchantmentGameTests {

    private static final BlockPos IN_SIGHT = new BlockPos(8, 1, 2);
    /** The lowest skill that may use an iron sword and still adds no damage. */
    private static final int NO_BONUS_SKILL = 21;
    /** The skill whose bonus is 4 points of damage. */
    private static final int TOP_SKILL = 100;
    /** The share of a hit the 2 armor points of a zombie let through, at the damage of these tests. */
    private static final float ZOMBIE_ARMOR_LETS_THROUGH = 0.984F;
    private static final Identifier OTHER_RACE = CivMod.id("other_race_for_tests");
    /** Ticks after which the armor in the body's slots has given its attributes. */
    private static final int EQUIP_TICKS = 5;
    /** The Thorns level at which vanilla's chance to strike back is certain. */
    private static final int CERTAIN_THORNS = 7;

    private GuardEnchantmentGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "guard_enchant_sharpness_raises_damage", GuardEnchantmentGameTests::sharpness);
            register(helper, "guard_enchant_level_bonus_on_top", GuardEnchantmentGameTests::levelBonusOnTop);
            register(helper, "guard_enchant_smite_against_undead", GuardEnchantmentGameTests::smite);
            register(helper, "guard_enchant_smite_not_against_spiders", GuardEnchantmentGameTests::smiteOnSpider);
            register(helper, "guard_enchant_bane_against_arthropods", GuardEnchantmentGameTests::bane);
            register(helper, "guard_enchant_fire_aspect", GuardEnchantmentGameTests::fireAspect);
            register(helper, "guard_enchant_knockback", GuardEnchantmentGameTests::knockback);
            register(helper, "guard_enchant_looting_in_buffer", GuardEnchantmentGameTests::looting);
            register(helper, "guard_enchant_looting_hand_changed", GuardEnchantmentGameTests::lootingAfterHandChanged);
            register(helper, "guard_enchant_no_sweeping", GuardEnchantmentGameTests::noSweeping);
            register(helper, "guard_enchant_rating", GuardEnchantmentGameTests::rating);
            register(helper, "guard_enchant_belt_pick", GuardEnchantmentGameTests::beltPick);
            register(helper, "guard_enchant_armor_human", test -> protection(test, Races.HUMAN));
            register(helper, "guard_enchant_armor_other_race", test -> protection(test, OTHER_RACE));
            register(helper, "guard_enchant_thorns_human", test -> thorns(test, Races.HUMAN));
            register(helper, "guard_enchant_thorns_other_race", test -> thorns(test, OTHER_RACE));
            register(helper, "guard_enchant_thorns_kill", GuardEnchantmentGameTests::thornsKill);
            register(helper, "guard_enchant_burn_kill", GuardEnchantmentGameTests::burnKill);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A stack of the item with one enchantment. */
    static ItemStack enchanted(GameTestHelper helper, Item item, ResourceKey<Enchantment> enchantment, int level) {
        ItemStack stack = new ItemStack(item);
        stack.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment), level);
        return stack;
    }

    /** A Guard of the given skill with the weapon on its belt. */
    private static ServiceGameTests.Scene armed(GameTestHelper helper, ItemStack weapon, int skill) {
        ServiceGameTests.Scene scene = GuardCombatGameTests.scene(helper, weapon);
        GuardCombatGameTests.skill(helper, scene.performer(), skill);
        return scene;
    }

    /** Runs the check once, right after the first hit on the mob, and ends the test. */
    private static void afterFirstHit(GameTestHelper helper, ServiceGameTests.Scene scene, Mob mob, Consumer<Float> check) {
        float full = mob.getHealth();
        helper.onEachTick(() -> {
            if (mob.getHealth() < full) {
                check.accept(full - mob.getHealth());
                mob.discard();
                ServiceGameTests.cleanUp(helper.getLevel(), scene);
                helper.succeed();
            }
        });
    }

    private static void firstHitDoes(GameTestHelper helper, ItemStack weapon, int skill, EntityType<? extends Mob> victim, float expected) {
        ServiceGameTests.Scene scene = armed(helper, weapon, skill);
        Mob mob = GuardCombatGameTests.spawn(helper, victim, IN_SIGHT);
        afterFirstHit(helper, scene, mob, damage -> helper.assertTrue(Math.abs(damage - expected) < 0.1F,
                "The hit does " + expected + ": " + damage));
    }

    // ---------------------------------------------------------------- damage

    /** Sharpness V adds 3 to the 6 of an iron sword. */
    private static void sharpness(GameTestHelper helper) {
        firstHitDoes(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.SHARPNESS, 5), NO_BONUS_SKILL, EntityTypes.ZOMBIE,
                9.0F * ZOMBIE_ARMOR_LETS_THROUGH);
    }

    /** At level 100 the 4 points of the level come on top of Sharpness: 6 + 3 + 4. */
    private static void levelBonusOnTop(GameTestHelper helper) {
        firstHitDoes(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.SHARPNESS, 5), TOP_SKILL, EntityTypes.ZOMBIE,
                13.0F * ZOMBIE_ARMOR_LETS_THROUGH);
    }

    /** Smite I adds 2.5 against a zombie. */
    private static void smite(GameTestHelper helper) {
        firstHitDoes(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.SMITE, 1), NO_BONUS_SKILL, EntityTypes.ZOMBIE,
                8.5F * ZOMBIE_ARMOR_LETS_THROUGH);
    }

    /** A spider is not undead: Smite adds nothing. */
    private static void smiteOnSpider(GameTestHelper helper) {
        firstHitDoes(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.SMITE, 1), NO_BONUS_SKILL, EntityTypes.SPIDER, 6.0F);
    }

    /** Bane of Arthropods I adds 2.5 against a spider and slows it, as in vanilla. */
    private static void bane(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armed(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.BANE_OF_ARTHROPODS, 1), NO_BONUS_SKILL);
        Mob spider = GuardCombatGameTests.spawn(helper, EntityTypes.SPIDER, IN_SIGHT);
        afterFirstHit(helper, scene, spider, damage -> {
            helper.assertTrue(Math.abs(damage - 8.5F) < 0.1F, "The hit does 8.5: " + damage);
            helper.assertTrue(spider.hasEffect(MobEffects.SLOWNESS), "The spider is slowed");
        });
    }

    private static void fireAspect(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armed(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.FIRE_ASPECT, 1), NO_BONUS_SKILL);
        Zombie zombie = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
        afterFirstHit(helper, scene, zombie, damage -> helper.assertTrue(zombie.getRemainingFireTicks() > 0, "The zombie burns"));
    }

    /** Knockback II throws the mob far away from the Guard; the plain push of a hit is about 0.4. */
    private static void knockback(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armed(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.KNOCKBACK, 2), NO_BONUS_SKILL);
        Zombie zombie = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
        afterFirstHit(helper, scene, zombie, damage -> {
            Vec3 push = zombie.getDeltaMovement().horizontal();
            Vec3 away = zombie.position().subtract(scene.performer().position()).horizontal().normalize();
            helper.assertTrue(push.dot(away) > 0.8, "Pushed hard away from the Guard: " + push.dot(away));
        });
    }

    // ---------------------------------------------------------------- loot and sweeping

    /** The test loot table gives one diamond and one more per level of Looting. */
    private static void looting(GameTestHelper helper) {
        lootingKill(helper, guard -> { });
    }

    /**
     * Vanilla reads Looting off the hand. Something else can change what the hand shows during a fight (a Guard that a help
     * call pulled from its meal), so the strike has to show its weapon again.
     */
    private static void lootingAfterHandChanged(GameTestHelper helper) {
        lootingKill(helper, guard -> guard.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BREAD)));
    }

    /** A kill with Looting III; {@code everyTick} runs on the Guard while the zombie lives. */
    private static void lootingKill(GameTestHelper helper, Consumer<Settler> everyTick) {
        ServiceGameTests.Scene scene = armed(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.LOOTING, 3), NO_BONUS_SKILL);
        ServerLevel level = helper.getLevel();
        Zombie zombie = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
        lootTable(helper, zombie);
        zombie.setHealth(1.0F);
        Settler guard = scene.performer();
        helper.onEachTick(() -> {
            if (zombie.isAlive()) {
                everyTick.accept(guard);
            } else {
                JobBuffer buffer = guard.getWork().buffer(helper.absolutePos(ServiceGameTests.JOB_BLOCK));
                int diamonds = buffer.stacks().stream().filter(stack -> stack.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum();
                helper.assertTrue(diamonds == 4, "Looting III: 1 + 3 diamonds in the buffer: " + buffer.stacks());
                ServiceGameTests.cleanUp(level, scene);
                helper.succeed();
            }
        });
    }

    /** Gives a mob the loot table of the Looting test, the way a spawn command does. */
    private static void lootTable(GameTestHelper helper, Mob mob) {
        ServerLevel level = helper.getLevel();
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        mob.saveWithoutId(output);
        CompoundTag tag = output.buildResult();
        tag.putString("DeathLootTable", CivMod.id("entities/gametest_looting").toString());
        mob.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
    }

    /** Sweeping Edge on the sword changes nothing: the mob next to the target is not touched. */
    private static void noSweeping(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armed(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.SWEEPING_EDGE, 3), NO_BONUS_SKILL);
        Zombie first = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
        Zombie second = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT.south());
        helper.onEachTick(() -> {
            boolean firstHurt = first.getHealth() < first.getMaxHealth();
            boolean secondHurt = second.getHealth() < second.getMaxHealth();
            if (firstHurt || secondHurt) {
                helper.assertFalse(firstHurt && secondHurt, "One hit hurt both zombies");
                first.discard();
                second.discard();
                ServiceGameTests.cleanUp(helper.getLevel(), scene);
                helper.succeed();
            }
        });
    }

    // ---------------------------------------------------------------- the pick of the belt

    /** Damage against every target counts in the rating; damage against some targets does not. */
    private static void rating(GameTestHelper helper) {
        double plain = GuardCombat.weaponRating(new ItemStack(Items.STONE_SWORD));
        double sharp = GuardCombat.weaponRating(enchanted(helper, Items.STONE_SWORD, Enchantments.SHARPNESS, 5));
        double smite = GuardCombat.weaponRating(enchanted(helper, Items.STONE_SWORD, Enchantments.SMITE, 5));
        double bane = GuardCombat.weaponRating(enchanted(helper, Items.STONE_SWORD, Enchantments.BANE_OF_ARTHROPODS, 5));
        helper.assertTrue(Math.abs(plain - 8.0) < 1.0E-6, "A stone sword rates 5 x 1.6: " + plain);
        helper.assertTrue(Math.abs(sharp - 12.8) < 1.0E-6, "Sharpness V rates (5 + 3) x 1.6: " + sharp);
        helper.assertTrue(smite == plain && bane == plain, "Smite and Bane add nothing to the rating: " + smite + ", " + bane);
        helper.succeed();
    }

    /**
     * A stone sword with Sharpness V (12.8) is picked over a plain iron sword (9.6): it hits and it wears. Smite V on the
     * stone sword does not count, so the iron sword is picked then.
     */
    private static void beltPick(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armed(helper, new ItemStack(Items.IRON_SWORD), NO_BONUS_SKILL);
        Settler guard = scene.performer();
        guard.getInventory().setItem(Settler.BELT_START + 1, enchanted(helper, Items.STONE_SWORD, Enchantments.SHARPNESS, 5));
        ItemStack iron = guard.getInventory().getItem(Settler.BELT_START);
        Zombie[] zombie = {GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT)};
        boolean[] second = new boolean[1];
        helper.onEachTick(() -> {
            if (zombie[0].getHealth() >= zombie[0].getMaxHealth()) {
                return;
            }
            ItemStack stone = guard.getInventory().getItem(Settler.BELT_START + 1);
            if (!second[0]) {
                helper.assertTrue(guard.getMainHandItem().is(Items.STONE_SWORD) && stone.getDamageValue() > 0 && iron.getDamageValue() == 0,
                        "The sharp stone sword fights: " + guard.getMainHandItem());
                second[0] = true;
                guard.getInventory().setItem(Settler.BELT_START + 1, enchanted(helper, Items.STONE_SWORD, Enchantments.SMITE, 5));
                zombie[0].discard();
                zombie[0] = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
                return;
            }
            helper.assertTrue(guard.getMainHandItem().is(Items.IRON_SWORD) && iron.getDamageValue() > 0,
                    "The iron sword fights, Smite is not rated: " + guard.getMainHandItem());
            zombie[0].discard();
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- armor

    /** A Guard of the race in full iron, each piece enchanted; it stands still, so that nothing but the test happens to it. */
    private static ServiceGameTests.Scene armored(GameTestHelper helper, Identifier race, ResourceKey<Enchantment> enchantment, int level) {
        ServiceGameTests.Scene scene = GuardCombatGameTests.scene(helper, new ItemStack(Items.STONE_SWORD));
        Settler guard = scene.performer();
        guard.setNoAi(true);
        guard.setRace(race);
        Item[] iron = {Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS};
        for (int i = 0; i < iron.length; i++) {
            guard.getInventory().setItem(Settler.ARMOR_START + i, enchanted(helper, iron[i], enchantment, level));
        }
        return scene;
    }

    private static int wearOf(Settler guard, EquipmentSlot slot) {
        return guard.getClothing().worn(slot).getDamageValue();
    }

    /**
     * Protection IV on all four pieces: of a hit of 10, iron lets 6 through and the enchantment 36 % of that. Each piece in the
     * inventory wears by 2, once.
     */
    private static void protection(GameTestHelper helper, Identifier race) {
        ServiceGameTests.Scene scene = armored(helper, race, Enchantments.PROTECTION, 4);
        Settler guard = scene.performer();
        Zombie zombie = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
        helper.runAfterDelay(EQUIP_TICKS, () -> {
            guard.hurtServer(helper.getLevel(), helper.getLevel().damageSources().mobAttack(zombie), 10.0F);
            float lost = guard.getMaxHealth() - guard.getHealth();
            helper.assertTrue(Math.abs(lost - 2.16F) < 0.05F, "Armor and Protection leave 2.16 of 10: " + lost);
            for (EquipmentSlot slot : ClothingRules.SLOTS) {
                helper.assertTrue(wearOf(guard, slot) == 2, "The " + slot + " piece wore by 2: " + wearOf(guard, slot));
            }
            zombie.discard();
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
            helper.succeed();
        });
    }

    /** Thorns strikes back and costs the piece in the inventory 2 durability on top of the 1 of the hit. */
    private static void thorns(GameTestHelper helper, Identifier race) {
        ServiceGameTests.Scene scene = armored(helper, race, Enchantments.THORNS, CERTAIN_THORNS);
        Settler guard = scene.performer();
        Zombie zombie = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
        helper.runAfterDelay(EQUIP_TICKS, () -> {
            zombie.doHurtTarget(helper.getLevel(), guard);
            helper.assertTrue(zombie.getHealth() < zombie.getMaxHealth(), "Thorns hurt the zombie");
            int total = ClothingRules.SLOTS.stream().mapToInt(slot -> wearOf(guard, slot)).sum();
            // Four pieces wear by the hit; vanilla picks one of the enchanted pieces for each Thorns strike.
            helper.assertTrue(total >= 4 + 2, "The pieces in the inventory carry the wear of Thorns: " + total);
        });
        // The shown pieces catch up with the inventory, and nothing takes the wear back.
        helper.runAfterDelay(2 * EQUIP_TICKS, () -> {
            for (EquipmentSlot slot : ClothingRules.SLOTS) {
                helper.assertTrue(guard.getItemBySlot(slot).getDamageValue() == wearOf(guard, slot),
                        "Body and inventory agree on the " + slot + " piece");
            }
            zombie.discard();
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
            helper.succeed();
        });
    }

    // ---------------------------------------------------------------- kills the Guard's hit did not finish

    /** A mob that dies of the Guard's Thorns is its kill: the loot and the EXP are the Guard's. */
    private static void thornsKill(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armored(helper, Races.HUMAN, Enchantments.THORNS, CERTAIN_THORNS);
        Settler guard = scene.performer();
        Zombie zombie = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
        lootTable(helper, zombie);
        zombie.setHealth(0.5F);
        int before = GuardCombatGameTests.totalExp(guard);
        helper.runAfterDelay(EQUIP_TICKS, () -> {
            zombie.doHurtTarget(helper.getLevel(), guard);
            assertGuardsKill(helper, guard, zombie, before);
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
            helper.succeed();
        });
    }

    /** A mob that burns to death from the Guard's Fire Aspect is its kill too. */
    private static void burnKill(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armed(helper, enchanted(helper, Items.IRON_SWORD, Enchantments.FIRE_ASPECT, 2), NO_BONUS_SKILL);
        Settler guard = scene.performer();
        Zombie zombie = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT);
        lootTable(helper, zombie);
        // The hit takes 5.9 and leaves less than one burn takes.
        zombie.setHealth(6.4F);
        int before = GuardCombatGameTests.totalExp(guard);
        helper.onEachTick(() -> {
            if (zombie.isAlive() && zombie.getHealth() < 6.0F) {
                // No second hit: the fire finishes it.
                guard.setNoAi(true);
            }
            if (!zombie.isAlive()) {
                helper.assertTrue(guard.isNoAi(), "The first hit did not kill");
                assertGuardsKill(helper, guard, zombie, before);
                ServiceGameTests.cleanUp(helper.getLevel(), scene);
                helper.succeed();
            }
        });
    }

    /** The loot is in the buffer, and the kill was paid once: half of 20 health times the post level of the scene. */
    private static void assertGuardsKill(GameTestHelper helper, Settler guard, Zombie zombie, int expBefore) {
        helper.assertTrue(!zombie.isAlive(), "The zombie is dead: " + zombie.getHealth());
        JobBuffer buffer = guard.getWork().buffer(helper.absolutePos(ServiceGameTests.JOB_BLOCK));
        helper.assertTrue(buffer.stacks().stream().anyMatch(stack -> stack.is(Items.DIAMOND)), "The loot is in the buffer: " + buffer.stacks());
        int perKill = 10 * helper.getBlockEntity(ServiceGameTests.JOB_BLOCK, JobBlockEntity.class).getJobLevel();
        int gained = GuardCombatGameTests.totalExp(guard) - expBefore;
        helper.assertTrue(gained >= perKill && gained < 2 * perKill, "One kill of " + perKill + " EXP: " + gained);
    }
}
