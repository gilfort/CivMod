package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.mission.EquipmentRules;
import com.gilfort.civmod.mission.MissionOdds;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.neoforged.neoforge.common.Tags;

/**
 * The equipment a settler with a Mission Job has on a mission (vault {@code Systems/Mission Jobs.md}): the armor it wears
 * and one weapon from its tool belt. Armor counts whatever its tier, as a Guard wears it; a weapon above the tier the skill
 * allows is ignored, and of the others the one worth most counts. Both lower the death chance and wear on the mission; what
 * they are worth comes from {@link EquipmentRules}.
 */
public final class MissionEquipment {

    private static final TagKey<Enchantment> PROTECTION = TagKey.create(Registries.ENCHANTMENT, CivMod.id("mission_protection"));
    private static final TagKey<Enchantment> DAMAGE = TagKey.create(Registries.ENCHANTMENT, CivMod.id("mission_weapon"));

    private MissionEquipment() {
    }

    /**
     * @param settler a settler
     * @param job     its Mission Job
     * @return what its equipment changes about its chances on a mission
     */
    public static MissionOdds odds(Settler settler, SettlerJob job) {
        EquipmentRules rules = EquipmentRules.get();
        double armor = 0.0;
        int protection = 0;
        for (ItemStack piece : armor(settler)) {
            armor += rules.armorPerPiece() * tierFactor(rules, piece);
            protection += levels(piece, PROTECTION);
        }
        double weapon = weapon(settler, job).map(stack -> share(rules, stack)).orElse(0.0);
        return new MissionOdds(armor * (1.0 + protection * rules.enchantmentPerLevel()) + weapon, rules.deathFloor(), 0.0);
    }

    /**
     * Wears the counted weapon and every armor piece by the days of a mission, by vanilla's durability rule (so Unbreaking
     * counts). A piece that breaks leaves the inventory.
     *
     * @param settler the settler back from its mission
     * @param job     its Mission Job
     * @param days    the days the mission took
     */
    static void wear(Settler settler, SettlerJob job, int days) {
        int durability = EquipmentRules.get().wearPerDay() * days;
        weapon(settler, job).ifPresent(stack -> stack.hurtAndBreak(durability, settler, EquipmentSlot.MAINHAND));
        for (ItemStack piece : armor(settler)) {
            ClothingRules.slotOf(piece).ifPresent(slot -> piece.hurtAndBreak(durability, settler, slot));
        }
        // The stacks changed in place: tell the inventory, as for any change of a container.
        settler.getInventory().setChanged();
    }

    private static List<ItemStack> armor(Settler settler) {
        SimpleContainer inventory = settler.getInventory();
        return IntStream.range(0, ClothingRules.SLOTS.size()).mapToObj(i -> inventory.getItem(Settler.ARMOR_START + i))
                .filter(GuardArmor::isArmor).toList();
    }

    /** The counted weapon: the allowed one on the tool belt that is worth most. */
    private static Optional<ItemStack> weapon(Settler settler, SettlerJob job) {
        EquipmentRules rules = EquipmentRules.get();
        ToolStaircase.Rule rule = settler.getWork().toolRule(job, MissionWeaponSupply.SWORD);
        return SettlerTools.belt(settler).stream().filter(stack -> MissionWeaponSupply.isWeapon(stack) && rule.allows(stack))
                .max(Comparator.comparingDouble((ItemStack stack) -> share(rules, stack)));
    }

    private static double share(EquipmentRules rules, ItemStack weapon) {
        return rules.weaponShare() * weaponFactor(rules, weapon) * (1.0 + levels(weapon, DAMAGE) * rules.enchantmentPerLevel());
    }

    private static double weaponFactor(EquipmentRules rules, ItemStack weapon) {
        if (weapon.is(Tags.Items.TOOLS_TRIDENT)) {
            return rules.tridentFactor();
        }
        if (weapon.is(Tags.Items.TOOLS_BOW)) {
            return rules.bowFactor();
        }
        return weapon.is(Tags.Items.TOOLS_CROSSBOW) ? rules.crossbowFactor() : tierFactor(rules, weapon);
    }

    private static double tierFactor(EquipmentRules rules, ItemStack stack) {
        return rules.tierFactors().get(ToolTiers.tier(stack));
    }

    /** The levels of all enchantments of a tag on a stack. */
    private static int levels(ItemStack stack, TagKey<Enchantment> tag) {
        return stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).entrySet().stream()
                .filter(entry -> entry.getKey().is(tag)).mapToInt(entry -> entry.getIntValue()).sum();
    }
}
