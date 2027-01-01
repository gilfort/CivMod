package com.gilfort.civmod.mission;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.RulesLoader;
import com.gilfort.civmod.job.ToolTiers;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * What equipment and provisions are worth on a mission (vault {@code Systems/Mission Jobs.md}), from
 * {@code data/<namespace>/civmod_mission/equipment.json}; files of all packs are merged, later values override, missing
 * values keep the {@link #FALLBACK}. Which enchantments count is decided by the enchantment tags
 * {@code civmod:mission_protection} and {@code civmod:mission_weapon}.
 *
 * @param armorPerPiece       share of the death chance one armor piece of the top tier takes away
 * @param weaponShare         share a weapon of the top tier takes away
 * @param tierFactors         what each tier 0 to 4 is worth of the top tier
 * @param bowFactor           what a bow is worth, whatever its tier
 * @param crossbowFactor      the same for a crossbow
 * @param tridentFactor       the same for a trident
 * @param enchantmentPerLevel by how much one enchantment level raises the armor or weapon share
 * @param deathFloor          a death chance equipment pushed below this counts as 0
 * @param wearPerDay          durability the weapon and each armor piece lose per mission day
 * @param provisionBonus      what full provisions add to the success chance
 * @param foodPerDay          food items full provisions are, per mission day
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record EquipmentRules(double armorPerPiece, double weaponShare, List<Double> tierFactors, double bowFactor,
        double crossbowFactor, double tridentFactor, double enchantmentPerLevel, double deathFloor, int wearPerDay,
        double provisionBonus, int foodPerDay) {

    /** Reload listener id. */
    public static final Identifier ID = CivMod.id("mission_equipment");
    /** Values used when no file is loaded. */
    public static final EquipmentRules FALLBACK = new EquipmentRules(0.10, 0.10, List.of(0.2, 0.4, 0.6, 0.8, 1.0), 0.6, 0.6, 1.0,
            0.01, 0.01, 10, 0.10, 1);

    /** One factor per gear tier. */
    private static final int TIERS = ToolTiers.MAX_TIER + 1;
    private static final int MAX_WEAR_PER_DAY = 10_000;
    private static final int MAX_FOOD_PER_DAY = 64;

    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_mission");
    private static EquipmentRules current = FALLBACK;

    private record Part(Optional<Double> armorPerPiece, Optional<Double> weaponShare, Optional<List<Double>> tierFactors,
            Optional<Double> bowFactor, Optional<Double> crossbowFactor, Optional<Double> tridentFactor,
            Optional<Double> enchantmentPerLevel, Optional<Double> deathFloor, Optional<Integer> wearPerDay,
            Optional<Double> provisionBonus, Optional<Integer> foodPerDay) {

        private static final Codec<Double> FRACTION = Codec.doubleRange(0.0, 1.0);

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                FRACTION.optionalFieldOf("armor_per_piece").forGetter(Part::armorPerPiece),
                FRACTION.optionalFieldOf("weapon_share").forGetter(Part::weaponShare),
                FRACTION.listOf(TIERS, TIERS).optionalFieldOf("tier_factors").forGetter(Part::tierFactors),
                FRACTION.optionalFieldOf("bow_factor").forGetter(Part::bowFactor),
                FRACTION.optionalFieldOf("crossbow_factor").forGetter(Part::crossbowFactor),
                FRACTION.optionalFieldOf("trident_factor").forGetter(Part::tridentFactor),
                FRACTION.optionalFieldOf("enchantment_per_level").forGetter(Part::enchantmentPerLevel),
                FRACTION.optionalFieldOf("death_floor").forGetter(Part::deathFloor),
                Codec.intRange(0, MAX_WEAR_PER_DAY).optionalFieldOf("wear_per_day").forGetter(Part::wearPerDay),
                FRACTION.optionalFieldOf("provision_bonus").forGetter(Part::provisionBonus),
                Codec.intRange(0, MAX_FOOD_PER_DAY).optionalFieldOf("food_per_day").forGetter(Part::foodPerDay)
        ).apply(instance, Part::new));
    }

    /**
     * @return the loaded rules
     */
    public static EquipmentRules get() {
        return current;
    }

    /**
     * @return what full provisions add to the success chance; 0 if no food is taken
     */
    public double offeredProvisionBonus() {
        return foodPerDay > 0 ? provisionBonus : 0.0;
    }

    /**
     * Merges JSON files in order (later values override).
     *
     * @param files parsed JSON files
     * @return the merged rules
     */
    public static EquipmentRules merge(List<JsonElement> files) {
        EquipmentRules merged = FALLBACK;
        for (JsonElement file : files) {
            Part part = Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            merged = new EquipmentRules(part.armorPerPiece().orElse(merged.armorPerPiece()), part.weaponShare().orElse(merged.weaponShare()),
                    part.tierFactors().orElse(merged.tierFactors()), part.bowFactor().orElse(merged.bowFactor()),
                    part.crossbowFactor().orElse(merged.crossbowFactor()), part.tridentFactor().orElse(merged.tridentFactor()),
                    part.enchantmentPerLevel().orElse(merged.enchantmentPerLevel()), part.deathFloor().orElse(merged.deathFloor()),
                    part.wearPerDay().orElse(merged.wearPerDay()), part.provisionBonus().orElse(merged.provisionBonus()),
                    part.foodPerDay().orElse(merged.foodPerDay()));
        }
        return merged;
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new RulesLoader<>(FILES, "mission equipment rules", EquipmentRules::merge, FALLBACK, rules -> current = rules)
                .reading("equipment"));
    }
}
