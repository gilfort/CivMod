package com.gilfort.civmod.job;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

/**
 * What a Fire Resistance potion a Netherminer drank still holds off (vault {@code Jobs/Netherminer.md}): the next
 * {@code hits} hits of the day, of each of which the share {@code damageTaken} still hurts. What is left at the end of the
 * day is lost.
 *
 * @param day         the day the potion was drunk
 * @param hits        the hits still covered
 * @param damageTaken the share of a covered hit that gets through
 */
public record FireWard(long day, int hits, float damageTaken) {

    /** The hits a normal potion covers. */
    public static final int HITS = 3;
    /** The hits a long potion covers. */
    public static final int LONG_HITS = 8;
    /** The hits a potion of Fire Resistance II cancels. */
    public static final int LEVEL_II_HITS = 3;

    /** Save codec. */
    public static final Codec<FireWard> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.LONG.fieldOf("day").forGetter(FireWard::day),
            Codec.intRange(0, LONG_HITS).fieldOf("hits").forGetter(FireWard::hits),
            Codec.floatRange(0.0F, 1.0F).fieldOf("damage_taken").forGetter(FireWard::damageTaken)
    ).apply(instance, FireWard::new));

    private static final float HALVED = 0.5F;
    private static final float CANCELLED = 0.0F;
    /** The duration of vanilla's plain potion in ticks: a longer one is a long potion. */
    private static final int PLAIN_DURATION = 3600;

    /**
     * @param stack a thing
     * @param day   the day it is drunk
     * @return what it holds off from then on; empty unless it is a potion to drink with Fire Resistance
     */
    static Optional<FireWard> of(ItemStack stack, long day) {
        if (!stack.is(Items.POTION)) {
            return Optional.empty();
        }
        for (MobEffectInstance effect : stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects()) {
            if (effect.is(MobEffects.FIRE_RESISTANCE)) {
                if (effect.getAmplifier() > 0) {
                    return Optional.of(new FireWard(day, LEVEL_II_HITS, CANCELLED));
                }
                return Optional.of(new FireWard(day, effect.getDuration() > PLAIN_DURATION ? LONG_HITS : HITS, HALVED));
            }
        }
        return Optional.empty();
    }

    /** @return whether it still holds off a hit on that day */
    boolean covers(long onDay) {
        return day == onDay && hits > 0;
    }

    /** @return the ward after one more hit */
    FireWard afterHit() {
        return new FireWard(day, hits - 1, damageTaken);
    }
}
