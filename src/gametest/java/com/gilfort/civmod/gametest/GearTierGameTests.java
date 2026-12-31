package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.GuardArmor;
import com.gilfort.civmod.job.ToolStaircase;
import com.gilfort.civmod.job.ToolTiers;
import com.gilfort.civmod.logistics.EnchantMark;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.Repairable;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the gear tier rule (vault {@code Jobs/Guard.md}, "Tiers of weapons and armor", "How an item gets its tier"): the
 * tier values of the vanilla weapons, armor and tools, the order of the rule (item tag, mining level, repair material, tier 1) and
 * the bands of the staircase for weapons and armor. The seam is {@link ToolTiers#tier} and the rules of the staircase.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GearTierGameTests {

    private static final List<String> SLOTS = List.of("helmet", "chestplate", "leggings", "boots");
    private static final List<String> WEAPONS = List.of("sword", "axe", "spear");

    private GearTierGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "gear_tier_vanilla_values", GearTierGameTests::vanillaValues);
            register(helper, "gear_tier_rule_order", GearTierGameTests::ruleOrder);
            register(helper, "gear_tier_material_route", GearTierGameTests::materialRoute);
            register(helper, "gear_tier_golden", GearTierGameTests::golden);
            register(helper, "gear_tier_bands_weapons", GearTierGameTests::bandsWeapons);
            register(helper, "gear_tier_bands_armor", GearTierGameTests::bandsArmor);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        TestFunctions.register(helper, name, test);
    }

    private static Item item(String path) {
        return BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(path));
    }

    private static void expect(GameTestHelper helper, String material, List<String> kinds, int tier) {
        for (String kind : kinds) {
            ItemStack stack = new ItemStack(item(material + "_" + kind));
            helper.assertTrue(ToolTiers.tier(stack) == tier, material + "_" + kind + " is tier " + tier + " but is " + ToolTiers.tier(stack));
        }
    }

    private static ItemStack enchanted(ServerLevel level, Item item) {
        Holder<Enchantment> holder = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING);
        ItemStack stack = new ItemStack(item);
        stack.enchant(holder, 1);
        return stack;
    }

    /** A plain item with a repair material and nothing else: no item tag knows it. */
    private static ItemStack repairedWith(Item material) {
        return repairedWith(Items.STICK, material);
    }

    /** A modded {@code item} repaired with {@code material}, which gives it that material's tier. */
    static ItemStack repairedWith(Item item, Item material) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.REPAIRABLE, new Repairable(HolderSet.direct(BuiltInRegistries.ITEM.wrapAsHolder(material))));
        return stack;
    }

    private static Tool toolOf(TagKey<Block> incorrect) {
        return new Tool(List.of(Tool.Rule.deniesDrops(HolderSet.emptyNamed(BuiltInRegistries.BLOCK, incorrect))), 1.0F, 1, true);
    }

    // ---------------------------------------------------------------- the values

    /** The vanilla data: weapons wood / gold 0, stone / copper 1, iron 2, diamond 3, netherite 4; armor leather / gold 0, chain / copper 1, ... */
    private static void vanillaValues(GameTestHelper helper) {
        expect(helper, "wooden", WEAPONS, 0);
        expect(helper, "golden", WEAPONS, 0);
        expect(helper, "stone", WEAPONS, 1);
        expect(helper, "copper", WEAPONS, 1);
        expect(helper, "iron", WEAPONS, 2);
        expect(helper, "diamond", WEAPONS, 3);
        expect(helper, "netherite", WEAPONS, 4);
        expect(helper, "leather", SLOTS, 0);
        expect(helper, "golden", SLOTS, 0);
        expect(helper, "chainmail", SLOTS, 1);
        expect(helper, "copper", SLOTS, 1);
        expect(helper, "iron", SLOTS, 2);
        expect(helper, "diamond", SLOTS, 3);
        expect(helper, "netherite", SLOTS, 4);
        // Tools keep their values: the tags only add weapons and armor.
        List<String> tools = List.of("pickaxe", "shovel", "hoe");
        expect(helper, "wooden", tools, 0);
        expect(helper, "golden", tools, 0);
        expect(helper, "stone", tools, 1);
        expect(helper, "copper", tools, 1);
        expect(helper, "iron", tools, 2);
        expect(helper, "diamond", tools, 3);
        expect(helper, "netherite", tools, 4);
        helper.assertTrue(ToolTiers.tier(new ItemStack(Items.TURTLE_HELMET)) == 0, "The turtle helmet is no ladder piece: tier 0");
        helper.assertTrue(ToolTiers.tier(new ItemStack(Items.STICK)) == 1 && ToolTiers.tier(new ItemStack(Items.SHEARS)) == 1, "An item nothing knows is tier 1");
        helper.succeed();
    }

    // ---------------------------------------------------------------- the order of the rule

    /** The item tag beats the mining level, the mining level beats the repair material, and without either it is tier 1. */
    private static void ruleOrder(GameTestHelper helper) {
        ItemStack tagged = new ItemStack(Items.IRON_AXE);
        tagged.set(DataComponents.TOOL, toolOf(BlockTags.INCORRECT_FOR_WOODEN_TOOL));
        helper.assertTrue(ToolTiers.tier(tagged) == 2, "The item tag (iron, 2) beats the mining level of wood: " + ToolTiers.tier(tagged));

        ItemStack mining = repairedWith(Items.DIAMOND);
        mining.set(DataComponents.TOOL, toolOf(BlockTags.INCORRECT_FOR_STONE_TOOL));
        helper.assertTrue(ToolTiers.tier(mining) == 1, "The mining level of stone beats the diamond repair material: " + ToolTiers.tier(mining));

        ItemStack unknownLevel = repairedWith(Items.DIAMOND);
        unknownLevel.set(DataComponents.TOOL, toolOf(TagKey.create(Registries.BLOCK, CivMod.id("incorrect_for_steel_tool"))));
        helper.assertTrue(ToolTiers.tier(unknownLevel) == 3, "A mining level the mod does not know falls through to the material: " + ToolTiers.tier(unknownLevel));

        helper.assertTrue(ToolTiers.tier(repairedWith(Items.AMETHYST_SHARD)) == 1, "A repair material no tag knows: tier 1");
        helper.succeed();
    }

    /** A modded tool repaired with a material of {@code material_tier/3} counts as T3; every vanilla material lands in its tier. */
    private static void materialRoute(GameTestHelper helper) {
        // The diamond stands in for a pack's steel: the tag material_tier/3 lists its tag.
        helper.assertTrue(ToolTiers.tier(repairedWith(Items.DIAMOND)) == 3, "Repaired with a material of material_tier/3: T3");
        ItemStack pickaxe = repairedWith(Items.DIAMOND);
        pickaxe.set(DataComponents.TOOL, toolOf(TagKey.create(Registries.BLOCK, CivMod.id("incorrect_for_steel_tool"))));
        helper.assertTrue(ToolTiers.tier(pickaxe) == 3, "A modded steel pickaxe is T3");
        List<Item> byTier = List.of(Items.OAK_PLANKS, Items.COBBLESTONE, Items.IRON_INGOT, Items.DIAMOND, Items.NETHERITE_INGOT);
        for (int tier = 0; tier < byTier.size(); tier++) {
            helper.assertTrue(ToolTiers.tier(repairedWith(byTier.get(tier))) == tier, byTier.get(tier) + " repairs tier " + tier + " but gives " + ToolTiers.tier(repairedWith(byTier.get(tier))));
        }
        helper.assertTrue(ToolTiers.tier(repairedWith(Items.GOLD_INGOT)) == 0 && ToolTiers.tier(repairedWith(Items.LEATHER)) == 0
                && ToolTiers.tier(repairedWith(Items.COPPER_INGOT)) == 1, "Gold and leather are tier 0, copper tier 1");
        helper.succeed();
    }

    /** Golden gear is recognised by its mining level or its repair material: weapons and armor too. */
    private static void golden(GameTestHelper helper) {
        for (Item gold : List.of(Items.GOLDEN_PICKAXE, Items.GOLDEN_SWORD, Items.GOLDEN_AXE, Items.GOLDEN_SPEAR, Items.GOLDEN_HELMET, Items.GOLDEN_BOOTS)) {
            helper.assertTrue(ToolTiers.isGolden(new ItemStack(gold)), gold + " is golden");
        }
        for (Item other : List.of(Items.WOODEN_SWORD, Items.IRON_PICKAXE, Items.STONE_AXE, Items.LEATHER_HELMET, Items.IRON_CHESTPLATE)) {
            helper.assertFalse(ToolTiers.isGolden(new ItemStack(other)), other + " is not golden");
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- the bands

    /** Weapons follow the bands of the tool staircase: what a skill allows, requires, and the enchantment from band 4. */
    private static void bandsWeapons(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack wood = new ItemStack(Items.WOODEN_SWORD);
        ItemStack stone = new ItemStack(Items.STONE_SPEAR);
        ItemStack iron = new ItemStack(Items.IRON_SWORD);
        ItemStack diamond = new ItemStack(Items.DIAMOND_AXE);
        ItemStack netherite = new ItemStack(Items.NETHERITE_SWORD);
        ToolStaircase.Rule one = ToolStaircase.forSkill(20);
        helper.assertTrue(one.allows(wood) && one.allows(stone) && !one.allows(iron), "Skill 20 allows up to stone");
        helper.assertTrue(one.meets(wood), "Skill 20 requires nothing");
        ToolStaircase.Rule two = ToolStaircase.forSkill(21);
        helper.assertTrue(!two.meets(wood) && two.meets(stone) && two.meets(iron) && !two.allows(diamond), "Skill 21 requires T1 and allows up to T2");
        ToolStaircase.Rule three = ToolStaircase.forSkill(41);
        helper.assertTrue(!three.meets(stone) && three.meets(iron) && three.meets(diamond) && !three.allows(netherite), "Skill 41 requires T2 and allows up to T3");
        ToolStaircase.Rule four = ToolStaircase.forSkill(61);
        helper.assertTrue(!four.meets(diamond) && four.meets(enchanted(level, Items.DIAMOND_AXE)) && !four.meets(enchanted(level, Items.IRON_SWORD))
                && four.allows(netherite), "Skill 61 requires an enchanted T3 and allows T4");
        ToolStaircase.Rule five = ToolStaircase.forSkill(81);
        helper.assertTrue(!five.meets(enchanted(level, Items.DIAMOND_AXE)) && five.meets(enchanted(level, Items.NETHERITE_SWORD)) && !five.meets(netherite),
                "Skill 81 requires an enchanted T4");
        helper.succeed();
    }

    /** Armor: the need tier asks the tier of its band, enchanted from tier 4; a piece of a higher tier satisfies a lower tier. */
    private static void bandsArmor(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        GuardArmor armor = GuardArmor.OUTFIT;
        ItemStack leather = new ItemStack(Items.LEATHER_HELMET);
        ItemStack chain = new ItemStack(Items.CHAINMAIL_HELMET);
        ItemStack iron = new ItemStack(Items.IRON_HELMET);
        ItemStack diamond = new ItemStack(Items.DIAMOND_HELMET);
        ItemStack pumpkin = new ItemStack(Items.CARVED_PUMPKIN);
        helper.assertTrue(armor.requiredRank(1) == 0 && armor.requiredRank(2) == 2 && armor.requiredRank(3) == 3 && armor.requiredRank(4) == 4
                && armor.requiredRank(5) == 5, "A tier asks for the piece of its band: rank is tier + 1");
        helper.assertTrue(armor.rank(leather) == 1 && armor.rank(chain) == 2 && armor.rank(iron) == 3 && armor.rank(pumpkin) == 0, "Rank is the tier plus one, a pumpkin is no armor");
        helper.assertTrue(!armor.meets(leather, 2) && armor.meets(chain, 2) && armor.meets(iron, 2) && armor.meets(diamond, 2), "Tier 2 asks T1 or better");
        helper.assertTrue(!armor.meets(chain, 3) && armor.meets(iron, 3) && armor.meets(diamond, 3), "Tier 3 asks T2 or better");
        helper.assertTrue(!armor.meets(iron, 4) && !armor.meets(diamond, 4) && armor.meets(enchanted(level, Items.DIAMOND_HELMET), 4)
                && armor.meets(enchanted(level, Items.NETHERITE_HELMET), 4) && !armor.meets(enchanted(level, Items.IRON_HELMET), 4), "Tier 4 asks an enchanted T3 or better");
        helper.assertTrue(!armor.meets(enchanted(level, Items.DIAMOND_HELMET), 5) && armor.meets(enchanted(level, Items.NETHERITE_HELMET), 5)
                && !armor.meets(new ItemStack(Items.NETHERITE_HELMET), 5), "Tier 5 asks an enchanted T4");
        helper.assertTrue(armor.enchantMark(3) == EnchantMark.NONE && armor.enchantMark(4) == EnchantMark.TIER_4 && armor.enchantMark(5) == EnchantMark.TIER_5,
                "The enchanted tiers order enchanted pieces with the mark of their need tier");
        Optional<Item> first = armor.itemsFor(armor.requiredRank(3), net.minecraft.world.entity.EquipmentSlot.HEAD).stream().findFirst();
        helper.assertTrue(first.isPresent() && first.get() == Items.IRON_HELMET && armor.itemsFor(armor.requiredRank(2), net.minecraft.world.entity.EquipmentSlot.FEET)
                .containsAll(List.of(Items.CHAINMAIL_BOOTS, Items.COPPER_BOOTS)), "The ladder lists the pieces of exactly that tier, the iron helmet for T2");
        helper.succeed();
    }
}
