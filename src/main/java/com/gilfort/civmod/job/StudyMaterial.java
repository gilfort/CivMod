package com.gilfort.civmod.job;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * One thing a Researcher can study, from a file in {@code data/<namespace>/civmod_study_materials/} (vault
 * {@code Jobs/Researcher.md}).
 *
 * @param item           the item; only an unchanged one is studied, so a book and quill with writing in it stays
 * @param exp            the Researcher EXP one item gives, from 1 to {@link #MAX_EXP}, not multiplied by the JobBlock level
 * @param keepChance     the chance that the item is not used up
 * @param order          materials with a lower number are studied first
 * @param stock          how many the Researcher's desk is kept stocked with
 * @param surpriseChance the chance that studying one item brings a surprise, from 0 to 1
 */
public record StudyMaterial(Item item, int exp, KeepChance keepChance, int order, int stock, double surpriseChance) {

    /** The most EXP a file may give an item: the share multiplies it by a percentage, which has to stay within an int. */
    public static final int MAX_EXP = 100_000;

    /** The surprise chance of a material whose file names none. */
    public static final double SURPRISE_CHANCE = 0.01;

    /**
     * The chance to keep an item, rising linearly with the Researcher's level.
     *
     * @param atSkill1   the chance at level 1, from 0 to 1
     * @param atSkill100 the chance at the highest level
     */
    public record KeepChance(double atSkill1, double atSkill100) {

        private static final Codec<KeepChance> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.doubleRange(0.0, 1.0).fieldOf("at_skill_1").forGetter(KeepChance::atSkill1),
                Codec.doubleRange(0.0, 1.0).fieldOf("at_skill_100").forGetter(KeepChance::atSkill100)
        ).apply(instance, KeepChance::new));
    }

    /** File codec. */
    public static final Codec<StudyMaterial> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BuiltInRegistries.ITEM.byNameCodec().fieldOf("item").forGetter(StudyMaterial::item),
            Codec.intRange(1, MAX_EXP).fieldOf("exp").forGetter(StudyMaterial::exp),
            KeepChance.CODEC.fieldOf("keep_chance").forGetter(StudyMaterial::keepChance),
            Codec.INT.fieldOf("order").forGetter(StudyMaterial::order),
            ExtraCodecs.POSITIVE_INT.fieldOf("stock").forGetter(StudyMaterial::stock),
            Codec.doubleRange(0.0, 1.0).optionalFieldOf("surprise_chance", SURPRISE_CHANCE).forGetter(StudyMaterial::surpriseChance)
    ).apply(instance, StudyMaterial::new));

    /**
     * @param level the Researcher's level
     * @return the chance that the item is kept, from 0 to 1
     */
    public double keepChance(int level) {
        int clamped = Math.clamp(level, 1, SkillRules.MAX_LEVEL);
        return keepChance.atSkill1() + (keepChance.atSkill100() - keepChance.atSkill1()) * (clamped - 1) / (SkillRules.MAX_LEVEL - 1);
    }

    /** @return the item as it has to lie in the inventory to be studied: without any changed component */
    ItemResource resource() {
        return ItemResource.of(item);
    }
}
