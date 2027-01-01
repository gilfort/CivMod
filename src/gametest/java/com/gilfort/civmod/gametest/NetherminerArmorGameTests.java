package com.gilfort.civmod.gametest;

import static com.gilfort.civmod.gametest.GuardArmorGameTests.check;
import static com.gilfort.civmod.gametest.GuardArmorGameTests.today;
import static com.gilfort.civmod.gametest.GuardArmorGameTests.wear;
import static com.gilfort.civmod.gametest.GuardArmorGameTests.worn;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.job.GuardArmor;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Producers;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModClothing;
import com.gilfort.civmod.registry.ModClothing.ClothSet;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestAssignments;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.ArmorType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for what a Netherminer wears: cloth or armor, the armor supply. */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class NetherminerArmorGameTests {

    /** Skill 30 is need tier 2: armor of T1 (copper, chainmail) or better, allowed up to T2. */
    private static final int TIER_2_SKILL = 30;
    private static final int TIER_4_SKILL = 70;
    private static final int TOP_LEVEL = 5;

    private NetherminerArmorGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "netherminer_armor_or_cloth", NetherminerArmorGameTests::armorOrCloth);
            TestFunctions.register(helper, "netherminer_armor_supply", NetherminerArmorGameTests::supply);
            TestFunctions.register(helper, "netherminer_armor_ordered", NetherminerArmorGameTests::ordered);
            TestFunctions.register(helper, "netherminer_armor_enchanted", NetherminerArmorGameTests::enchanted);
            TestFunctions.register(helper, "netherminer_armor_wear", NetherminerArmorGameTests::dailyWear);
        });
    }

    /** A Netherminer of need tier 2 whose Home Clerk is the working Clerk, wearing nothing. */
    private static Settler netherminer(GameTestHelper helper) {
        Settler settler = NetherminerGameTests.netherminer(helper, new BlockPos(1, 1, 13), "Delver");
        // The level-1 block would cap the skill below tier 2.
        SettlementManager.setLevel(SettlementData.get(helper.getLevel()), ToolSupplyGameTests.jobBlock(settler), TOP_LEVEL, SettlementManager.Listener.NONE);
        settler.getSkills().set(ModJobs.NETHERMINER.get(), new SettlerSkills.Skill(TIER_2_SKILL, 0));
        wear(settler);
        return settler;
    }

    private static ItemStack[] cloth() {
        return List.of(ArmorType.HELMET, ArmorType.CHESTPLATE, ArmorType.LEGGINGS, ArmorType.BOOTS).stream()
                .map(type -> new ItemStack(ModClothing.piece(ClothSet.HIGH, type).get())).toArray(ItemStack[]::new);
    }

    private static ItemStack[] iron() {
        return new ItemStack[] {new ItemStack(Items.IRON_HELMET), new ItemStack(Items.IRON_CHESTPLATE), new ItemStack(Items.IRON_LEGGINGS),
                new ItemStack(Items.IRON_BOOTS)};
    }

    private static List<Request> requests(Settlement settlement, Settler settler) {
        return settlement.requests().stream()
                .filter(request -> request.reservedFor().filter(ReservedFor.settler(settler.getUUID())::equals).isPresent())
                .filter(request -> ClothingRules.slotOf(request.item().toStack()).isPresent())
                .toList();
    }

    /**
     * Cloth or armor meets the need, armor replaces cloth, cloth never replaces armor, and the player can give either by hand.
     */
    private static void armorOrCloth(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler settler = netherminer(helper);
        helper.assertFalse(settler.getClothing().meets(2), "Naked");
        wear(settler, cloth());
        helper.assertTrue(settler.getClothing().meets(2), "Cloth meets the need");
        wear(settler, iron());
        helper.assertTrue(settler.getClothing().meets(2), "Armor meets the need");
        wear(settler, cloth());
        Container chest = GuardArmorGameTests.collectChest(helper, settler);
        chest.setItem(0, new ItemStack(Items.IRON_CHESTPLATE));
        check(helper, settler, today(level));
        helper.assertTrue(worn(settler, EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE), "Armor replaces cloth: " + worn(settler, EquipmentSlot.CHEST));
        helper.assertTrue(chest.hasAnyMatching(ClothingRules::isClothing), "The cloth goes back");
        wear(settler, iron());
        chest.clearContent();
        chest.setItem(0, cloth()[1]);
        check(helper, settler, today(level) + 1);
        helper.assertTrue(worn(settler, EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE), "Cloth never replaces armor");
        helper.assertTrue(settler.getClothing().accepts(cloth()[0]) && settler.getClothing().accepts(new ItemStack(Items.IRON_HELMET)),
                "Both by hand");
        ToolSupplyGameTests.finish(helper, settler);
    }

    /**
     * With nobody who makes armor, a Netherminer asks for cloth where it wears nothing and for nothing where it wears cloth;
     * a fitting piece of armor in the store is taken over cloth.
     */
    private static void supply(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.COPPER_HELMET)));
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = netherminer(helper);
        GuardArmorGameTests.collectChest(helper, settler);
        check(helper, settler, today(level));
        helper.assertTrue(worn(settler, EquipmentSlot.HEAD).is(Items.COPPER_HELMET), "Armor from the store: " + worn(settler, EquipmentSlot.HEAD));
        List<Request> asked = requests(settlement, settler);
        helper.assertTrue(asked.size() == 3 && asked.stream().allMatch(request -> ClothingRules.isClothing(request.item().toStack())),
                "Cloth for the other three: " + asked);
        wear(settler, cloth());
        check(helper, settler, today(level) + 1);
        helper.assertTrue(requests(settlement, settler).stream().noneMatch(request -> GuardArmor.isArmor(request.item().toStack())),
                "No armor nobody makes is ordered over cloth: " + requests(settlement, settler));
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** Armor somebody can make is ordered, over cloth too, as for a Guard. */
    private static void ordered(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = netherminer(helper);
        BlockPos shop = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        Item helmet = Items.COPPER_HELMET;
        helper.assertTrue(Patterns.setOutput(level, shop, ModJobs.CRAFTSPERSON.get(), 0, ItemKey.of(helmet)).orElseThrow().checked(), "Pattern");
        TestAssignments.assign(SettlementData.get(level), shop, UUID.randomUUID(), "Cora", settlement.id(), List.of());
        helper.assertTrue(Producers.canMake(level, settlement, ItemKey.of(helmet)), "Someone makes the helmet");
        wear(settler, cloth());
        check(helper, settler, today(level));
        List<Request> asked = requests(settlement, settler);
        helper.assertTrue(asked.size() == 1 && asked.getFirst().item().item() == helmet, "Only what can be made, over cloth: " + asked);
        TestAssignments.unassign(SettlementData.get(level), shop);
        ToolSupplyGameTests.finish(helper, settler);
    }

    /**
     * At need tier 4 armor is ordered enchanted: without someone who can enchant, an empty slot gets cloth although
     * somebody makes the plain piece.
     */
    private static void enchanted(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = netherminer(helper);
        settler.getSkills().set(ModJobs.NETHERMINER.get(), new SettlerSkills.Skill(TIER_4_SKILL, 0));
        BlockPos shop = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        Item helmet = GuardArmor.OUTFIT.itemsFor(GuardArmor.OUTFIT.requiredRank(4), EquipmentSlot.HEAD).getFirst();
        helper.assertTrue(Patterns.setOutput(level, shop, ModJobs.CRAFTSPERSON.get(), 0, ItemKey.of(helmet)).orElseThrow().checked(), "Pattern");
        TestAssignments.assign(SettlementData.get(level), shop, UUID.randomUUID(), "Cora", settlement.id(), List.of());
        check(helper, settler, today(level));
        List<Request> asked = requests(settlement, settler);
        helper.assertTrue(asked.size() == 4 && asked.stream().allMatch(request -> ClothingRules.isClothing(request.item().toStack())),
                "Cloth while nobody enchants: " + asked);
        BlockPos table = EnchanterGameTests.workshop(helper, new BlockPos(1, 1, 7), false);
        TestAssignments.assign(SettlementData.get(level), table, UUID.randomUUID(), "Ench", settlement.id(), List.of(), ModJobs.ENCHANTER.get());
        check(helper, settler, today(level) + 1);
        helper.assertTrue(requests(settlement, settler).stream().anyMatch(request -> request.item().item() == helmet && request.marked()),
                "Enchanted armor once somebody enchants: " + requests(settlement, settler));
        TestAssignments.unassign(SettlementData.get(level), shop);
        TestAssignments.unassign(SettlementData.get(level), table);
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** Cloth wears by the day, armor only by hits. */
    private static void dailyWear(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler settler = netherminer(helper);
        wear(settler, new ItemStack(Items.IRON_HELMET), cloth()[1]);
        check(helper, settler, today(level));
        check(helper, settler, today(level) + 1);
        helper.assertTrue(worn(settler, EquipmentSlot.HEAD).getDamageValue() == 0, "Armor does not wear by the day");
        helper.assertTrue(worn(settler, EquipmentSlot.CHEST).getDamageValue() > 0, "Cloth does");
        ToolSupplyGameTests.finish(helper, settler);
    }
}
