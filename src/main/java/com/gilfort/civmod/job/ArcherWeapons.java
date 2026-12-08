package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

import net.minecraft.SharedConstants;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ConditionalEffect;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.effects.EnchantmentValueEffect;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemEntityPropertyCondition;
import net.neoforged.neoforge.common.Tags;
import org.apache.commons.lang3.mutable.MutableFloat;

/**
 * The weapons of an Archer (vault {@code Jobs/Archer.md}): bows ({@code #c:tools/bow}) and crossbows
 * ({@code #c:tools/crossbow}), so modded ones count when a mod tags them. Pure rules; the attacks apply them
 * ({@link ShootingAttack}).
 */
final class ArcherWeapons {

    /** The numbers of one of the two kinds of weapon, at skill 0 and without enchantments. */
    enum Launcher {
        /** The speed of the arrow is the one of a fully drawn vanilla bow. */
        BOW(6.0, 2 * SharedConstants.TICKS_PER_SECOND, 3.0F, SoundEvents.ARROW_SHOOT),
        /** The speed of the arrow is the one of a vanilla crossbow. */
        CROSSBOW(9.0, 3 * SharedConstants.TICKS_PER_SECOND, 3.15F, SoundEvents.CROSSBOW_SHOOT);

        private final double damage;
        private final int baseShotTicks;
        private final float arrowSpeed;
        private final SoundEvent shotSound;

        Launcher(double damage, int baseShotTicks, float arrowSpeed, SoundEvent shotSound) {
            this.damage = damage;
            this.baseShotTicks = baseShotTicks;
            this.arrowSpeed = arrowSpeed;
            this.shotSound = shotSound;
        }

        /**
         * @param weapon a weapon of an Archer
         * @return its kind
         */
        static Launcher of(ItemStack weapon) {
            return weapon.is(Tags.Items.TOOLS_CROSSBOW) ? CROSSBOW : BOW;
        }

        /** @return what a shot does */
        double damage() {
            return damage;
        }

        /** @return the speed of its arrows, in blocks per tick */
        float arrowSpeed() {
            return arrowSpeed;
        }

        /** @return the sound of a shot */
        SoundEvent shotSound() {
            return shotSound;
        }

        /**
         * @param weapon a weapon of this kind
         * @return the ticks between two shots with it: Quick Charge takes its time off the crossbow's 3 seconds, as it does off
         *         vanilla's loading time
         */
        int shotTicks(ItemStack weapon) {
            if (this == BOW) {
                return baseShotTicks;
            }
            MutableFloat seconds = new MutableFloat((float) baseShotTicks / SharedConstants.TICKS_PER_SECOND);
            // Vanilla's effects take a random source; a fixed seed keeps the answer the same from one look to the next.
            RandomSource random = RandomSource.create(0L);
            EnchantmentHelper.runIterationOnItem(weapon,
                    (enchantment, level) -> enchantment.value().modifyCrossbowChargeTime(random, level, seconds));
            return Math.max(0, Math.round(seconds.floatValue() * SharedConstants.TICKS_PER_SECOND));
        }
    }

    /** A bow is fetched and asked for before a crossbow. */
    static final Comparator<ItemStack> BOW_FIRST = Comparator.comparing(Launcher::of);

    private ArcherWeapons() {
    }

    /**
     * @param stack an item stack
     * @return whether it is a bow or a crossbow
     */
    static boolean isWeapon(ItemStack stack) {
        return stack.is(Tags.Items.TOOLS_BOW) || stack.is(Tags.Items.TOOLS_CROSSBOW);
    }

    /**
     * @param stacks the stacks of the belt
     * @param rule   what the Archer's skill allows
     * @param isTool which stacks are weapons of the Archer
     * @param skill  the level it shoots at, asked only when there are two to compare
     * @return the weapon that meets the requirement of the skill, among those the one with the higher damage per second at that
     *         level, then the bow. When none meets it, the allowed one with the higher damage per second.
     */
    static Optional<ItemStack> best(Iterable<ItemStack> stacks, ToolStaircase.Rule rule, Predicate<ItemStack> isTool,
            IntSupplier skill) {
        return ToolStaircase.best(stacks, rule, isTool, Comparator.<ItemStack>comparingInt(stack -> rule.meets(stack) ? 1 : 0)
                .thenComparingDouble(stack -> damagePerTick(stack, skill.getAsInt()))
                .thenComparing(BOW_FIRST.reversed())
                .thenComparingInt(rule::rank));
    }

    /**
     * What a weapon does to one target per tick, without the faster shooting of the level, which is the same for every weapon.
     * Counted are Quick Charge and the damage enchantments that hold for every shot (Power); the extra arrows of Multishot do
     * not add to the damage on one target.
     */
    private static double damagePerTick(ItemStack weapon, int skill) {
        Launcher launcher = Launcher.of(weapon);
        // Enchantments act on the arrow's base damage, which vanilla multiplies with its speed.
        float base = (float) (GuardCombat.damage(launcher.damage(), skill) / launcher.arrowSpeed());
        double damage = GuardCombat.enchantedDamage(weapon, base, ArcherWeapons::holdsForEveryShot) * launcher.arrowSpeed();
        return damage / Math.max(GuardCombat.MIN_HIT_INTERVAL_TICKS, launcher.shotTicks(weapon));
    }

    /** An effect without a condition, or with one on the arrow itself: Power asks that the direct attacker is an arrow. */
    private static boolean holdsForEveryShot(ConditionalEffect<EnchantmentValueEffect> effect) {
        return effect.requirements().map(condition -> condition.value() instanceof LootItemEntityPropertyCondition entity
                && entity.entityTarget() == LootContext.EntityTarget.DIRECT_ATTACKER).orElse(true);
    }
}
