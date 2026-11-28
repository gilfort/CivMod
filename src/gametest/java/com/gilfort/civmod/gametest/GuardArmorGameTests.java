package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.job.GuardArmor;
import com.gilfort.civmod.job.NeedsReport;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.ToolTiers;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModClothing;
import com.gilfort.civmod.registry.ModClothing.ClothSet;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the armor of a Guard (vault {@code Jobs/Guard.md}, "For Guards, armor replaces clothing", "Armor supply") and for
 * the weapon the staircase picks and orders: the clothing need counts armor for a Guard and not cloth, the Guard orders armor on
 * the clothing path (the store first, the tier of its band, nothing in the enchanted bands), puts on only what its tier allows and
 * its armor does not wear. The seam is the need check of the Guard and what it asks the settlement for.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardArmorGameTests {

    /** Skill 30 is tier 2: armor of T1 or better, allowed up to T2. */
    private static final int TIER_2_SKILL = 30;
    /** Skill 45 is tier 3: armor of T2 or better, allowed up to T3. */
    private static final int TIER_3_SKILL = 45;
    /** Skill 65 is tier 4: armor that is enchanted, and nothing orders it yet. */
    private static final int TIER_4_SKILL = 65;
    /** The Guard Post level whose skill cap lets a Guard reach level 100. */
    private static final int TOP_LEVEL = 5;
    private static final long DAY = 24000L;
    private static final List<EquipmentSlot> SLOTS = ClothingRules.SLOTS;

    private GuardArmorGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "guard_armor_meets_clothing_need", GuardArmorGameTests::meetsClothingNeed);
            register(helper, "guard_armor_cloth_does_not_count", GuardArmorGameTests::clothDoesNotCount);
            register(helper, "guard_armor_order_follows_band", GuardArmorGameTests::orderFollowsBand);
            register(helper, "guard_armor_enchanted_band_stays_manual", GuardArmorGameTests::enchantedBandStaysManual);
            register(helper, "guard_armor_store_first_and_ceiling", GuardArmorGameTests::storeFirstAndCeiling);
            register(helper, "guard_armor_replaces_cloth", GuardArmorGameTests::replacesCloth);
            register(helper, "guard_armor_asks_better_tier", GuardArmorGameTests::asksBetterTier);
            register(helper, "guard_armor_does_not_wear", GuardArmorGameTests::doesNotWear);
            register(helper, "guard_weapon_follows_staircase", GuardArmorGameTests::weaponFollowsStaircase);
            register(helper, "guard_weapon_order_follows_staircase", GuardArmorGameTests::weaponOrderFollowsStaircase);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        TestFunctions.register(helper, name, test);
    }

    // ---------------------------------------------------------------- layout

    /** A Guard of the given skill at a Guard Post of top level, with an iron sword and no armor; its Home Clerk is the working Clerk. */
    private static Settler guardAt(GameTestHelper helper, BlockPos at, int skill) {
        Settler guard = ToolSupplyGameTests.toolWorker(helper, at, ModJobs.GUARD.get(), skill, new ItemStack(Items.IRON_SWORD));
        SettlementManager.setLevel(SettlementData.get(helper.getLevel()), ToolSupplyGameTests.jobBlock(guard), TOP_LEVEL, SettlementManager.Listener.NONE);
        wear(guard);
        return guard;
    }

    private static Settler guard(GameTestHelper helper, int skill) {
        return guardAt(helper, new BlockPos(1, 1, 13), skill);
    }

    /** Puts the pieces on in the order head, chest, legs, feet; a missing one leaves its slot empty. */
    private static void wear(Settler settler, ItemStack... pieces) {
        for (int i = 0; i < SLOTS.size(); i++) {
            settler.getInventory().setItem(Settler.ARMOR_START + i, i < pieces.length ? pieces[i] : ItemStack.EMPTY);
        }
    }

    /** The four pieces of a vanilla armor material in the order head, chest, legs, feet. */
    private static ItemStack[] armor(Item helmet, Item chest, Item legs, Item boots) {
        return new ItemStack[] {new ItemStack(helmet), new ItemStack(chest), new ItemStack(legs), new ItemStack(boots)};
    }

    private static ItemStack[] iron() {
        return armor(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);
    }

    private static ItemStack[] chainmail() {
        return armor(Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS);
    }

    private static ItemStack[] leather() {
        return armor(Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS);
    }

    private static ItemStack worn(Settler settler, EquipmentSlot slot) {
        return settler.getClothing().worn(slot);
    }

    private static long today(ServerLevel level) {
        return Math.floorDiv(level.getOverworldClockTime(), DAY);
    }

    private static void check(GameTestHelper helper, Settler settler, long day) {
        settler.getWork().checkNeedsNow(helper.getLevel(), day);
    }

    /** What the Guard asked the settlement for in armor: its reserved requests for pieces of armor. */
    private static List<Request> armorRequests(Settlement settlement, Settler settler) {
        return settlement.requests().stream()
                .filter(request -> request.reservedFor().filter(ReservedFor.settler(settler.getUUID())::equals).isPresent()
                        && GuardArmor.isArmor(request.item().toStack()))
                .toList();
    }

    private static Set<Item> asked(Settlement settlement, Settler settler) {
        return armorRequests(settlement, settler).stream().map(request -> request.item().item()).collect(Collectors.toSet());
    }

    private static Optional<NeedsReport.Row> clothingRow(Settler settler, ServerLevel level, int tier) {
        return settler.getWork().needsReport(level).rows().stream()
                .filter(row -> row.tier() == tier && row.name().getContents() instanceof TranslatableContents contents && contents.getKey().equals("civmod.need.clothing"))
                .findFirst();
    }

    /** A chest next to the Guard Post becomes its collect inventory. */
    private static Container collectChest(GameTestHelper helper, Settler settler) {
        helper.setBlock(new BlockPos(3, 1, 13), Blocks.CHEST);
        BlockPos chest = helper.absolutePos(new BlockPos(3, 1, 13));
        helper.assertTrue(JobAssignments.cyclePoint(SettlementData.get(helper.getLevel()), ToolSupplyGameTests.jobBlock(settler), chest, false, true)
                == JobAssignments.PointResult.COLLECT, "The chest is the collect inventory");
        return (Container) helper.getLevel().getBlockEntity(chest);
    }

    private static ItemStack enchanted(ServerLevel level, Item item) {
        Holder<Enchantment> holder = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING);
        ItemStack stack = new ItemStack(item);
        stack.enchant(holder, 1);
        return stack;
    }

    // ---------------------------------------------------------------- the clothing need

    /** For a Guard the need counts when the armor fits the need level: chainmail for tier 2, iron for tier 3, nothing unenchanted for tier 4. */
    private static void meetsClothingNeed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler guard = guard(helper, TIER_2_SKILL);
        wear(guard, chainmail());
        helper.assertTrue(guard.getClothing().meets(2) && !guard.getClothing().meets(3), "Chainmail meets the clothing need of tier 2, not of tier 3");
        helper.assertTrue(clothingRow(guard, level, 2).orElseThrow().met() && !clothingRow(guard, level, 3).orElseThrow().met(), "The Needs tab rows say the same");
        wear(guard, iron());
        helper.assertTrue(guard.getClothing().meets(2) && guard.getClothing().meets(3) && !guard.getClothing().meets(4), "Iron meets tiers 2 and 3, not the enchanted tier 4");
        wear(guard, leather());
        helper.assertFalse(guard.getClothing().meets(2), "Leather is tier 0: it meets nothing");
        wear(guard, chainmail()[0], chainmail()[1], chainmail()[2]);
        helper.assertFalse(guard.getClothing().meets(2), "One empty slot is a missing piece");
        wear(guard, armor(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS));
        helper.assertTrue(guard.getClothing().meets(2) && guard.getClothing().meets(3), "A higher tier meets a lower tier");
        wear(guard, enchanted(level, Items.DIAMOND_HELMET), enchanted(level, Items.DIAMOND_CHESTPLATE), enchanted(level, Items.DIAMOND_LEGGINGS),
                enchanted(level, Items.DIAMOND_BOOTS));
        helper.assertTrue(guard.getClothing().meets(4) && !guard.getClothing().meets(5), "Enchanted diamond meets tier 4, not tier 5");
        ToolSupplyGameTests.finish(helper, guard);
    }

    /** Armor replaces clothing: a Guard in cloth still misses its pieces. */
    private static void clothDoesNotCount(GameTestHelper helper) {
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler guard = guard(helper, TIER_2_SKILL);
        ItemStack[] cloth = List.of(ArmorType.HELMET, ArmorType.CHESTPLATE, ArmorType.LEGGINGS, ArmorType.BOOTS).stream()
                .map(type -> new ItemStack(ModClothing.piece(ClothSet.HIGH, type).get())).toArray(ItemStack[]::new);
        wear(guard, cloth);
        helper.assertFalse(guard.getClothing().meets(2), "Highest clothing does not count for a Guard");
        helper.assertTrue(guard.getClothing().wants(2).size() == SLOTS.size(), "All four slots are wanted: " + guard.getClothing().wants(2));
        ToolSupplyGameTests.finish(helper, guard);
    }

    // ---------------------------------------------------------------- the order

    /** A Guard without armor asks the Home Clerk for the four pieces of the tier its band needs: T1 at tier 2, T2 at tier 3. */
    private static void orderFollowsBand(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler first = guard(helper, TIER_2_SKILL);
        Settler second = guardAt(helper, new BlockPos(1, 1, 17), TIER_3_SKILL);
        long day = today(level);

        check(helper, first, day);
        List<Request> asked = armorRequests(settlement, first);
        helper.assertTrue(asked.size() == 4, "One request per missing piece: " + settlement.requests());
        helper.assertTrue(asked.stream().allMatch(request -> ToolTiers.tier(request.item().toStack()) == 1 && !ToolTiers.isGolden(request.item().toStack())
                && request.amount() == 1 && request.target().equals(Optional.of(clerk))), "Armor of T1 for the Home Clerk: " + asked);
        Set<EquipmentSlot> slots = asked.stream().map(request -> ClothingRules.slotOf(request.item().toStack()).orElseThrow()).collect(Collectors.toSet());
        helper.assertTrue(slots.size() == 4, "One piece for each slot: " + slots);
        helper.assertTrue(settlement.requests().stream().noneMatch(request -> ClothingRules.isClothing(request.item().toStack())), "No cloth is ordered");

        check(helper, first, day);
        helper.assertTrue(armorRequests(settlement, first).size() == 4, "The same need posts no second request");

        check(helper, second, day);
        helper.assertTrue(asked(settlement, second).equals(Set.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS)),
                "Tier 3 asks for the iron set: " + asked(settlement, second));
        ToolSupplyGameTests.finish(helper, first, second);
    }

    /** A band that needs enchanted armor orders nothing, as the tool supply does: the player brings it. */
    private static void enchantedBandStaysManual(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler guard = guard(helper, TIER_4_SKILL);
        check(helper, guard, today(level));
        helper.assertTrue(armorRequests(settlement, guard).isEmpty(), "Nothing is ordered at tier 4: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, guard);
    }

    /**
     * A fitting piece in the Clerk's store is held and put on, one that is too weak does not fit, one above the tier the band allows is
     * not put on, and what is missing is ordered.
     */
    private static void storeFirstAndCeiling(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.IRON_HELMET), new ItemStack(Items.LEATHER_CHESTPLATE),
                new ItemStack(Items.NETHERITE_LEGGINGS)));
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler guard = guard(helper, TIER_2_SKILL);
        collectChest(helper, guard);

        check(helper, guard, today(level));
        helper.assertTrue(worn(guard, EquipmentSlot.HEAD).is(Items.IRON_HELMET), "The iron helmet from the store is on: " + worn(guard, EquipmentSlot.HEAD));
        helper.assertTrue(worn(guard, EquipmentSlot.CHEST).isEmpty() && worn(guard, EquipmentSlot.LEGS).isEmpty(),
                "Leather is too weak and netherite is above the band: " + worn(guard, EquipmentSlot.CHEST) + ", " + worn(guard, EquipmentSlot.LEGS));
        Set<Item> asked = asked(settlement, guard);
        helper.assertTrue(asked.size() == 3 && asked.stream().allMatch(item -> ToolTiers.tier(new ItemStack(item)) == 1), "The other three are ordered at T1: " + asked);
        helper.assertTrue(ToolSupplyGameTests.free(level, clerk, Items.NETHERITE_LEGGINGS) == 1 && ToolSupplyGameTests.free(level, clerk, Items.LEATHER_CHESTPLATE) == 1,
                "The pieces that do not fit stay in the store");
        ToolSupplyGameTests.finish(helper, guard);
    }

    /** Armor in the collect inventory replaces cloth, and the cloth goes back into it. */
    private static void replacesCloth(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler guard = guard(helper, TIER_2_SKILL);
        Container chest = collectChest(helper, guard);
        wear(guard, new ItemStack(ModClothing.piece(ClothSet.SIMPLE, ArmorType.HELMET).get()));
        chest.setItem(0, new ItemStack(Items.CHAINMAIL_HELMET));

        check(helper, guard, today(level));
        helper.assertTrue(worn(guard, EquipmentSlot.HEAD).is(Items.CHAINMAIL_HELMET), "The chainmail helmet is on: " + worn(guard, EquipmentSlot.HEAD));
        helper.assertTrue(chest.hasAnyMatching(stack -> stack.is(ModClothing.piece(ClothSet.SIMPLE, ArmorType.HELMET).get())), "The cloth helmet lies in the chest");
        ToolSupplyGameTests.finish(helper, guard);
    }

    /** A Guard in chainmail whose need rises to tier 3 asks for the iron pieces; its armor does not wear meanwhile. */
    private static void asksBetterTier(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler guard = guard(helper, TIER_3_SKILL);
        wear(guard, chainmail());
        check(helper, guard, today(level));
        helper.assertTrue(asked(settlement, guard).equals(Set.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS)),
                "A better tier is asked for: " + asked(settlement, guard));
        helper.assertTrue(guard.getClothing().wants(3).stream().allMatch(want -> want.minRank() == 3), "Each want asks rank 3, T2");
        ToolSupplyGameTests.finish(helper, guard);
    }

    /** Armor does not wear in step 1: days pass and the pieces stay as they were. */
    private static void doesNotWear(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler guard = guard(helper, TIER_2_SKILL);
        wear(guard, iron());
        long day = today(level);
        for (int i = 0; i < 5; i++) {
            check(helper, guard, day + i);
        }
        helper.assertTrue(SLOTS.stream().allMatch(slot -> worn(guard, slot).getDamageValue() == 0), "No piece lost durability");
        ToolSupplyGameTests.finish(helper, guard);
    }

    // ---------------------------------------------------------------- the weapon

    /** The weapon on the belt follows the staircase: allowed up to the band's tier, one that meets the requirement first, then the highest damage times speed. */
    private static void weaponFollowsStaircase(GameTestHelper helper) {
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler novice = guard(helper, 1);
        belt(novice, new ItemStack(Items.WOODEN_SWORD), new ItemStack(Items.IRON_SWORD), new ItemStack(Items.STONE_SWORD));
        helper.assertTrue(novice.getWork().tool(novice.getJobs().getFirst()).filter(tool -> tool.is(Items.STONE_SWORD)).isPresent(),
                "Skill 1 uses the stone sword, not the wooden one and not the iron one above its tier: " + novice.getWork().tool(novice.getJobs().getFirst()));

        Settler veteran = guardAt(helper, new BlockPos(1, 1, 17), TIER_3_SKILL);
        belt(veteran, new ItemStack(Items.STONE_AXE), new ItemStack(Items.IRON_SWORD));
        helper.assertTrue(veteran.getWork().tool(veteran.getJobs().getFirst()).filter(tool -> tool.is(Items.IRON_SWORD)).isPresent(),
                "Skill 45 requires T2: the iron sword goes before the harder stone axe: " + veteran.getWork().tool(veteran.getJobs().getFirst()));
        belt(veteran, new ItemStack(Items.STONE_AXE), new ItemStack(Items.IRON_SWORD), new ItemStack(Items.DIAMOND_SWORD));
        helper.assertTrue(veteran.getWork().tool(veteran.getJobs().getFirst()).filter(tool -> tool.is(Items.DIAMOND_SWORD)).isPresent(),
                "Of the weapons that meet it, the highest damage times speed");

        // Skill 30 requires T1: both meet it, and the iron sword (6 x 1.6) beats the stone axe (9 x 0.8) although the axe hits harder.
        Settler fighter = guardAt(helper, new BlockPos(1, 1, 21), TIER_2_SKILL);
        belt(fighter, new ItemStack(Items.STONE_AXE), new ItemStack(Items.IRON_SWORD));
        helper.assertTrue(fighter.getWork().tool(fighter.getJobs().getFirst()).filter(tool -> tool.is(Items.IRON_SWORD)).isPresent(),
                "The fast iron sword beats the slow stone axe: " + fighter.getWork().tool(fighter.getJobs().getFirst()));
        ToolSupplyGameTests.finish(helper, novice, veteran, fighter);
    }

    private static void belt(Settler settler, ItemStack... tools) {
        for (int i = 0; i < Settler.BELT_SIZE; i++) {
            settler.getInventory().setItem(Settler.BELT_START + i, i < tools.length ? tools[i] : ItemStack.EMPTY);
        }
    }

    /** A Guard without a weapon orders the highest tier its skill allows, never a wooden or golden one. */
    private static void weaponOrderFollowsStaircase(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler novice = postGuard(helper, new BlockPos(1, 1, 13), 1);
        Settler veteran = postGuard(helper, new BlockPos(1, 1, 17), TIER_3_SKILL);
        for (Settler guard : List.of(novice, veteran)) {
            guard.getWork().restoreToolNeeds(List.of());
            guard.getWork().decideNow(level);
        }
        int noviceTier = weaponRequestTier(settlement, novice);
        int veteranTier = weaponRequestTier(settlement, veteran);
        helper.assertTrue(noviceTier == 1, "Skill 1 orders a stone or copper weapon: tier " + noviceTier);
        helper.assertTrue(veteranTier == 3, "Skill 45 orders a diamond weapon: tier " + veteranTier);
        ToolSupplyGameTests.finish(helper, novice, veteran);
    }

    /** A Guard Post in the world with a Guard of the given skill and an empty belt. */
    private static Settler postGuard(GameTestHelper helper, BlockPos relative, int skill) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, relative, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(relative);
        helper.getBlockEntity(relative, JobBlockEntity.class).setJobLevel(TOP_LEVEL);
        SettlementData data = SettlementData.get(level);
        SettlementManager.setLevel(data, post, TOP_LEVEL, SettlementManager.Listener.NONE);
        Settlement settlement = data.settlementAt(post).orElseThrow();
        Settler guard = ToolSupplyGameTests.worker(helper, data, settlement, post, post.offset(1, 0, 1), "Guard", ModJobs.GUARD.get());
        guard.getSkills().set(ModJobs.GUARD.get(), new SettlerSkills.Skill(skill, 0));
        belt(guard);
        return guard;
    }

    private static int weaponRequestTier(Settlement settlement, Settler guard) {
        return settlement.requests().stream().filter(request -> request.reservedFor().filter(ReservedFor.settler(guard.getUUID())::equals).isPresent()
                && (request.item().toStack().is(ItemTags.SWORDS) || request.item().toStack().is(ItemTags.AXES) || request.item().toStack().is(ItemTags.SPEARS)))
                .map(request -> ToolTiers.tier(request.item().toStack())).findFirst().orElse(-1);
    }
}
