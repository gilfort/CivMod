package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModJobs;
import com.gilfort.civmod.enchanting.TableOffers;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.ToolStaircase;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the supply of enchanted gear (#515, spec #503, vault {@code Systems/Needs.md}): a settler whose need tier asks
 * for an enchanted piece orders it through the Home Clerk with the mark of its tier, a Guard orders each missing piece of
 * armor, an Archer its bow, and the piece runs through a producer (a Craftsperson: diamond gear is outside the Smith's metal domain) and
 * the Enchanter to the settler.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class EnchantedSupplyGameTests {

    /** Miner skill 61 to 80 is need tier 4: an enchanted tool of tier 3. */
    private static final int TIER_4_SKILL = 70;
    /** Miner skill 81 to 100 is need tier 5: an enchanted tool of tier 4. */
    private static final int TIER_5_SKILL = 90;
    private static final long WORK_TICKS = 6000L;
    /** Longer than the retry of a blocked job step (600 ticks). */
    private static final int WAIT = 650;
    /** Most rounds of Enchanter and producer a request needs: claim and ask for the piece, make it, enchant it. */
    private static final int MAX_PASSES = 6;
    private static final BlockPos ENCHANTER_BLOCK = new BlockPos(1, 1, 5);
    private static final BlockPos PRODUCER_BLOCK = new BlockPos(1, 1, 9);
    private static final BlockPos USER_BLOCK = new BlockPos(1, 1, 13);

    private EnchantedSupplyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "enchanted_supply_tool_marks", EnchantedSupplyGameTests::toolMarks);
            TestFunctions.register(helper, "enchanted_supply_tool_store_first", EnchantedSupplyGameTests::toolStoreFirst);
            TestFunctions.register(helper, "enchanted_supply_tool_switch_off", EnchantedSupplyGameTests::toolSwitchOff);
            TestFunctions.register(helper, "enchanted_supply_tool_no_enchanter", EnchantedSupplyGameTests::toolNoEnchanter);
            TestFunctions.register(helper, "enchanted_supply_tool_end_to_end", EnchantedSupplyGameTests::toolEndToEnd);
            TestFunctions.register(helper, "enchanted_supply_armor_marks", EnchantedSupplyGameTests::armorMarks);
            TestFunctions.register(helper, "enchanted_supply_armor_store_first", EnchantedSupplyGameTests::armorStoreFirst);
            TestFunctions.register(helper, "enchanted_supply_armor_end_to_end", EnchantedSupplyGameTests::armorEndToEnd);
            TestFunctions.register(helper, "enchanted_supply_bow_marks", EnchantedSupplyGameTests::bowMarks);
            TestFunctions.register(helper, "enchanted_supply_bow_end_to_end", EnchantedSupplyGameTests::bowEndToEnd);
        });
    }

    // ---------------------------------------------------------------- layout

    private static ItemStack enchanted(ServerLevel level, Item item) {
        ItemStack stack = new ItemStack(item);
        stack.enchant(holder(level, Enchantments.UNBREAKING), 1);
        return stack;
    }

    private static Holder<Enchantment> holder(ServerLevel level, ResourceKey<Enchantment> key) {
        return level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
    }

    private static ItemStack book(ServerLevel level, ResourceKey<Enchantment> enchantment, int rank) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        EnchantmentHelper.updateEnchantments(book, enchantments -> enchantments.set(holder(level, enchantment), rank));
        return book;
    }

    /** Three books that fit a pickaxe, a bow or armor: Unbreaking fits all of them, the others fit by kind. */
    private static List<ItemStack> books(ServerLevel level, ResourceKey<Enchantment> kind) {
        return List.of(book(level, kind, 3), book(level, Enchantments.UNBREAKING, 2), book(level, Enchantments.UNBREAKING, 1));
    }

    /** The Home Clerk with its store and the Enchanter at a workshop with a table. */
    private record Scene(EnchanterGameTests.Setup setup, BlockPos enchanterBlock, Settler enchanter) {

        BlockPos clerk() {
            return setup.clerk();
        }

        Settlement settlement() {
            return setup.settlement();
        }
    }

    private static Scene scene(GameTestHelper helper, List<ItemStack> stock) {
        EnchanterGameTests.Setup setup = EnchanterGameTests.setup(helper, stock);
        BlockPos craft = EnchanterGameTests.workshop(helper, ENCHANTER_BLOCK, true);
        StationTypeGameTests.setLevel(helper, ENCHANTER_BLOCK, 5);
        Settler enchanter = EnchanterGameTests.enchanterAt(helper, setup, craft);
        enchanter.getSkills().set(ModJobs.ENCHANTER.get(), new SettlerSkills.Skill(40, 0));
        return new Scene(setup, craft, enchanter);
    }

    /** A Craftsperson with a checked pattern for the output, at a crafting table. */
    private static Settler craftsperson(GameTestHelper helper, Scene scene, Item output) {
        BlockPos crafterBlock = CraftspersonGameTests.craftsperson(helper, PRODUCER_BLOCK);
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 9));
        CraftspersonGameTests.define(helper, crafterBlock, 0, output);
        return EnchanterGameTests.worker(helper, scene.setup(), crafterBlock, new BlockPos(2, 1, 11), "Carl", CraftspersonGameTests.craftJob());
    }

    private static List<Request> askedOf(Settlement settlement, Settler settler) {
        return ToolSupplyGameTests.requestsOf(settlement, settler);
    }

    /** The marks and items of what a settler asked for, as {@code "item:mark"}. */
    private static Set<String> asked(Settlement settlement, Settler settler) {
        return askedOf(settlement, settler).stream().map(request -> request.item().item() + ":" + request.mark().getSerializedName()).collect(Collectors.toSet());
    }

    private static boolean enchantedOnBelt(Settler settler, Item item) {
        for (int i = 0; i < Settler.BELT_SIZE; i++) {
            ItemStack stack = settler.getInventory().getItem(Settler.BELT_START + i);
            if (stack.is(item) && ToolStaircase.isEnchanted(stack)) {
                return true;
            }
        }
        return false;
    }

    private static boolean heldFor(Settlement settlement, BlockPos clerk, Settler settler, Request request) {
        return Holds.heldFor(settlement, ReservedFor.settler(settler.getUUID())).getOrDefault(clerk, Map.of()).keySet().stream()
                .anyMatch(key -> request.fulfilledBy(key) && key.enchantedPiece());
    }

    /** The Enchanter and the producer work in turns until the request is done. */
    private static void produce(GameTestHelper helper, Scene scene, Settler producer, UUID request) {
        ServerLevel level = helper.getLevel();
        for (int pass = 0; pass < MAX_PASSES && Requests.get(scene.settlement(), request).isPresent(); pass++) {
            CraftspersonGameTests.catchUp(level, scene.enchanter(), WORK_TICKS);
            CraftspersonGameTests.catchUp(level, producer, WORK_TICKS);
        }
    }

    /** Cleans the scene up; the test calls {@code helper.succeed()} (or ends its sequence) itself. */
    private static void end(GameTestHelper helper, Scene scene, Settler... settlers) {
        TableOffers.useVanilla();
        SettlementData data = scene.setup().data();
        TestAssignments.unassign(data, scene.clerk());
        TestAssignments.unassign(data, scene.enchanterBlock());
        TestAssignments.unassign(data, helper.absolutePos(PRODUCER_BLOCK));
        scene.enchanter().discard();
        ToolSupplyGameTests.cleanUp(helper, settlers);
    }

    // ---------------------------------------------------------------- tools

    /**
     * Skill 61 to 80 (need tier 4) orders an enchanted tool of tier 3 with the mark of tier 4, skill 81 to 100 (need tier 5) one
     * of tier 4 with the mark of tier 5. The request names the plain piece.
     */
    private static void toolMarks(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler tierFour = ToolSupplyGameTests.miner(helper, USER_BLOCK, TIER_4_SKILL);
        Settler tierFive = ToolSupplyGameTests.miner(helper, new BlockPos(1, 1, 17), TIER_5_SKILL);

        ToolSupplyGameTests.ask(helper, tierFour);
        ToolSupplyGameTests.ask(helper, tierFive);
        helper.assertValueEqual(asked(settlement, tierFour), Set.of("minecraft:diamond_pickaxe:tier_4"), "Tier 4 asks for the diamond pickaxe");
        helper.assertValueEqual(asked(settlement, tierFive), Set.of("minecraft:netherite_pickaxe:tier_5"), "Tier 5 asks for the netherite pickaxe");
        Request request = askedOf(settlement, tierFour).getFirst();
        helper.assertTrue(request.item().equals(ItemKey.of(Items.DIAMOND_PICKAXE)) && request.target().equals(Optional.of(clerk)),
                "A plain piece for the Home Clerk: " + request);

        ToolSupplyGameTests.ask(helper, tierFour);
        helper.assertTrue(askedOf(settlement, tierFour).size() == 1, "The same need posts no second request: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, tierFour, tierFive);
    }

    /**
     * An enchanted piece in the store is held for the settler and carried to its collect inventory, nothing is ordered; a plain
     * one of the same item does not count, so a settler with only that one in the store orders.
     */
    private static void toolStoreFirst(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.DIAMOND_PICKAXE), enchanted(level, Items.DIAMOND_PICKAXE)));
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler first = ToolSupplyGameTests.toolWorker(helper, USER_BLOCK, ModJobs.MINER.get(), TIER_4_SKILL, ItemStack.EMPTY);
        Container chest = collectChest(helper, first, new BlockPos(3, 1, 13));

        ToolSupplyGameTests.ask(helper, first);
        helper.assertTrue(askedOf(settlement, first).isEmpty(), "Nothing is ordered: " + settlement.requests());
        helper.assertTrue(chest.hasAnyMatching(stack -> stack.is(Items.DIAMOND_PICKAXE) && ToolStaircase.isEnchanted(stack)), "The enchanted pickaxe is in the chest");
        helper.assertTrue(ToolSupplyGameTests.free(level, clerk, Items.DIAMOND_PICKAXE) == 1, "The plain pickaxe stays in the store");

        Settler second = ToolSupplyGameTests.miner(helper, new BlockPos(1, 1, 17), TIER_4_SKILL);
        ToolSupplyGameTests.ask(helper, second);
        helper.assertValueEqual(asked(settlement, second), Set.of("minecraft:diamond_pickaxe:tier_4"), "The plain piece does not count, the second orders");
        ToolSupplyGameTests.finish(helper, first, second);
    }

    /** A chest next to the settler's JobBlock becomes its collect inventory. */
    private static Container collectChest(GameTestHelper helper, Settler settler, BlockPos relative) {
        helper.setBlock(relative, Blocks.CHEST);
        BlockPos chest = helper.absolutePos(relative);
        helper.assertTrue(JobAssignments.cyclePoint(SettlementData.get(helper.getLevel()), ToolSupplyGameTests.jobBlock(settler), chest, false, true)
                == JobAssignments.PointResult.COLLECT, "The chest is the collect inventory");
        return (Container) helper.getLevel().getBlockEntity(chest);
    }

    /** The switch "Auto supply" of the Home Clerk turns the order off, and on again it comes. */
    private static void toolSwitchOff(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        SettlementData data = SettlementData.get(helper.getLevel());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler off = ToolSupplyGameTests.miner(helper, USER_BLOCK, TIER_4_SKILL);
        Settler on = ToolSupplyGameTests.miner(helper, new BlockPos(1, 1, 17), TIER_4_SKILL);

        JobAssignments.setAutoSupply(data, clerk, false);
        ToolSupplyGameTests.ask(helper, off);
        helper.assertTrue(settlement.requests().isEmpty(), "No request while the supply is off: " + settlement.requests());
        JobAssignments.setAutoSupply(data, clerk, true);
        ToolSupplyGameTests.ask(helper, on);
        helper.assertTrue(asked(settlement, on).equals(Set.of("minecraft:diamond_pickaxe:tier_4")), "On again, it is ordered: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, off, on);
    }

    /**
     * No Enchanter: a producer cannot serve a marked request, so it stays open untouched (no step down to a lower tier), and the
     * Miner has no piece.
     */
    private static void toolNoEnchanter(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.DIAMOND, 3), new ItemStack(Items.STICK, 2)));
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        EnchanterGameTests.Setup setup = new EnchanterGameTests.Setup(clerk, SettlementData.get(helper.getLevel()), settlement);
        Scene scene = new Scene(setup, helper.absolutePos(ENCHANTER_BLOCK), null);
        Settler crafter = craftsperson(helper, scene, Items.DIAMOND_PICKAXE);
        Settler miner = ToolSupplyGameTests.miner(helper, USER_BLOCK, TIER_4_SKILL);

        ToolSupplyGameTests.ask(helper, miner);
        UUID id = askedOf(settlement, miner).getFirst().id();
        CraftspersonGameTests.catchUp(helper.getLevel(), crafter, WORK_TICKS);
        ToolSupplyGameTests.ask(helper, miner);
        helper.assertTrue(askedOf(settlement, miner).size() == 1 && askedOf(settlement, miner).getFirst().id().equals(id),
                "The same request stays open: " + settlement.requests());
        helper.assertTrue(askedOf(settlement, miner).getFirst().amount() == 1 && askedOf(settlement, miner).getFirst().claims().isEmpty(),
                "Nobody works on it: " + askedOf(settlement, miner));
        helper.assertTrue(ToolSupplyGameTests.free(helper.getLevel(), clerk, Items.DIAMOND_PICKAXE) == 0, "No plain pickaxe is made on its own");
        TestAssignments.unassign(setup.data(), helper.absolutePos(PRODUCER_BLOCK));
        TestAssignments.unassign(setup.data(), clerk);
        ToolSupplyGameTests.finish(helper, crafter, miner);
    }

    /**
     * A Miner of skill 70 asks for an enchanted diamond pickaxe. The Enchanter claims the request and asks for the plain piece, a
     * producer makes it, the Enchanter enchants it; the piece waits in the Clerk for the Miner, and the Miner's next search carries it
     * into its collect chest, which ends the request.
     */
    private static void toolEndToEnd(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ItemStack> stock = new ArrayList<>(List.of(new ItemStack(Items.DIAMOND, 3), new ItemStack(Items.STICK, 2)));
        stock.addAll(books(level, Enchantments.EFFICIENCY));
        Scene scene = scene(helper, stock);
        Settler crafter = craftsperson(helper, scene, Items.DIAMOND_PICKAXE);
        Settler miner = ToolSupplyGameTests.toolWorker(helper, USER_BLOCK, ModJobs.MINER.get(), TIER_4_SKILL, ItemStack.EMPTY);
        Container chest = collectChest(helper, miner, new BlockPos(3, 1, 13));

        ToolSupplyGameTests.ask(helper, miner);
        helper.assertTrue(askedOf(scene.settlement(), miner).size() == 1, "The Miner asked: " + scene.settlement().requests());
        Request request = askedOf(scene.settlement(), miner).getFirst();
        produce(helper, scene, crafter, request.id());
        helper.assertTrue(Requests.get(scene.settlement(), request.id()).isEmpty(), "The request is done: " + scene.settlement().requests()
                + ", Enchanter " + scene.enchanter().getWork().status(scene.enchanterBlock()));
        helper.assertTrue(heldFor(scene.settlement(), scene.clerk(), miner, request), "The enchanted piece waits for the Miner: "
                + Holds.heldFor(scene.settlement(), ReservedFor.settler(miner.getUUID())));

        // A Miner without a work place plans again after half a minute.
        helper.startSequence().thenIdle(WAIT).thenExecute(() -> {
            ToolSupplyGameTests.ask(helper, miner);
            helper.assertTrue(chest.hasAnyMatching(stack -> stack.is(Items.DIAMOND_PICKAXE) && ToolStaircase.isEnchanted(stack)) || enchantedOnBelt(miner, Items.DIAMOND_PICKAXE),
                    "The Miner has the enchanted pickaxe: chest " + chest.getItem(0) + ", belt " + miner.getInventory().getItem(Settler.BELT_START));
            helper.assertTrue(askedOf(scene.settlement(), miner).isEmpty() && Holds.heldFor(scene.settlement(), ReservedFor.settler(miner.getUUID())).isEmpty(),
                    "The order ended with the piece at its collect inventory: " + scene.settlement().requests());
            end(helper, scene, crafter, miner);
        }).thenSucceed();
    }

    // ---------------------------------------------------------------- armor

    /** A Guard of need tier 4 orders each missing piece enchanted with the mark of tier 4, one of need tier 5 with the mark of tier 5. */
    private static void armorMarks(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler tierFour = GuardArmorGameTests.guardAt(helper, USER_BLOCK, 65);
        Settler tierFive = GuardArmorGameTests.guardAt(helper, new BlockPos(1, 1, 17), 90);

        GuardArmorGameTests.check(helper, tierFour, GuardArmorGameTests.today(helper.getLevel()));
        GuardArmorGameTests.check(helper, tierFive, GuardArmorGameTests.today(helper.getLevel()));
        helper.assertValueEqual(GuardArmorGameTests.armorRequests(settlement, tierFour).stream()
                .map(request -> request.item().item() + ":" + request.mark().getSerializedName()).collect(Collectors.toSet()),
                Set.of("minecraft:diamond_helmet:tier_4", "minecraft:diamond_chestplate:tier_4", "minecraft:diamond_leggings:tier_4",
                        "minecraft:diamond_boots:tier_4"), "Each missing piece of tier 3, enchanted, mark of tier 4");
        helper.assertValueEqual(GuardArmorGameTests.armorRequests(settlement, tierFive).stream()
                .map(request -> request.item().item() + ":" + request.mark().getSerializedName()).collect(Collectors.toSet()),
                Set.of("minecraft:netherite_helmet:tier_5", "minecraft:netherite_chestplate:tier_5", "minecraft:netherite_leggings:tier_5",
                        "minecraft:netherite_boots:tier_5"), "Each missing piece of tier 4, enchanted, mark of tier 5");
        ToolSupplyGameTests.finish(helper, tierFour, tierFive);
    }

    /** An enchanted piece in the store is held and put on; a plain one does not count, so that slot is ordered. */
    private static void armorStoreFirst(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(enchanted(level, Items.DIAMOND_HELMET), new ItemStack(Items.DIAMOND_CHESTPLATE)));
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler guard = GuardArmorGameTests.guardAt(helper, USER_BLOCK, 65);
        GuardArmorGameTests.collectChest(helper, guard);

        GuardArmorGameTests.check(helper, guard, GuardArmorGameTests.today(level));
        ItemStack helmet = GuardArmorGameTests.worn(guard, EquipmentSlot.HEAD);
        helper.assertTrue(helmet.is(Items.DIAMOND_HELMET) && ToolStaircase.isEnchanted(helmet), "The enchanted helmet from the store is on: " + helmet);
        helper.assertTrue(GuardArmorGameTests.worn(guard, EquipmentSlot.CHEST).isEmpty(), "The plain chestplate is not put on");
        Set<Item> asked = GuardArmorGameTests.armorRequests(settlement, guard).stream().map(request -> request.item().item()).collect(Collectors.toSet());
        helper.assertValueEqual(asked, Set.of(Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS),
                "The other three are ordered, the helmet is not");
        helper.assertTrue(ToolSupplyGameTests.free(level, clerk, Items.DIAMOND_CHESTPLATE) == 1, "The plain chestplate stays in the store");
        ToolSupplyGameTests.finish(helper, guard);
    }

    /**
     * A Guard of need tier 4 in three enchanted diamond pieces orders the helmet. A Craftsperson makes it from the diamonds in the
     * store, the Enchanter enchants it, the Guard carries it to its chest and puts it on.
     */
    private static void armorEndToEnd(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ItemStack> stock = new ArrayList<>(List.of(new ItemStack(Items.DIAMOND, 5)));
        stock.addAll(books(level, Enchantments.PROTECTION));
        Scene scene = scene(helper, stock);
        Settler crafter = craftsperson(helper, scene, Items.DIAMOND_HELMET);
        Settler guard = GuardArmorGameTests.guardAt(helper, USER_BLOCK, 65);
        GuardArmorGameTests.collectChest(helper, guard);
        // A weapon that meets the tier keeps the sword order, which the Enchanter would serve as well, out of this test.
        guard.getInventory().setItem(Settler.BELT_START, enchanted(level, Items.DIAMOND_SWORD));
        GuardArmorGameTests.wear(guard, ItemStack.EMPTY, enchanted(level, Items.DIAMOND_CHESTPLATE), enchanted(level, Items.DIAMOND_LEGGINGS),
                enchanted(level, Items.DIAMOND_BOOTS));
        long day = GuardArmorGameTests.today(level);

        GuardArmorGameTests.check(helper, guard, day);
        helper.assertTrue(GuardArmorGameTests.armorRequests(scene.settlement(), guard).size() == 1, "One request, for the helmet: " + scene.settlement().requests());
        Request request = GuardArmorGameTests.armorRequests(scene.settlement(), guard).getFirst();
        helper.assertTrue(request.item().equals(ItemKey.of(Items.DIAMOND_HELMET)) && request.mark() == EnchantMark.TIER_4, "A diamond helmet, tier 4: " + request);
        produce(helper, scene, crafter, request.id());
        helper.assertTrue(Requests.get(scene.settlement(), request.id()).isEmpty(), "The request is done: " + scene.settlement().requests()
                + ", Enchanter " + scene.enchanter().getWork().status(scene.enchanterBlock()));
        helper.assertTrue(heldFor(scene.settlement(), scene.clerk(), guard, request), "The enchanted helmet waits for the Guard: "
                + Holds.heldFor(scene.settlement(), ReservedFor.settler(guard.getUUID())));

        for (int round = 1; round <= 3 && GuardArmorGameTests.worn(guard, EquipmentSlot.HEAD).isEmpty(); round++) {
            GuardArmorGameTests.check(helper, guard, day + round);
        }
        ItemStack helmet = GuardArmorGameTests.worn(guard, EquipmentSlot.HEAD);
        helper.assertTrue(helmet.is(Items.DIAMOND_HELMET) && ToolStaircase.isEnchanted(helmet), "The Guard wears the enchanted helmet: " + helmet);
        helper.assertTrue(GuardArmorGameTests.armorRequests(scene.settlement(), guard).isEmpty() && Holds.heldFor(scene.settlement(), ReservedFor.settler(guard.getUUID())).isEmpty(),
                "The order ended: " + scene.settlement().requests());
        TestAssignments.unassign(scene.setup().data(), scene.clerk());
        end(helper, scene, crafter, guard);
        helper.succeed();
    }

    // ---------------------------------------------------------------- bows

    /** An Archer from skill 61 orders an enchanted bow with the mark of its need tier; below skill 61 a plain bow. */
    private static void bowMarks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler plain = archer(helper, USER_BLOCK, 60);
        Settler tierFour = archer(helper, new BlockPos(1, 1, 17), 65);
        Settler tierFive = archer(helper, new BlockPos(1, 1, 21), 90);

        for (Settler archer : List.of(plain, tierFour, tierFive)) {
            archer.getWork().restoreToolNeeds(List.of());
            archer.getWork().decideNow(level);
            archer.getWork().decideNow(level);
        }
        helper.assertTrue(asked(settlement, plain).contains("minecraft:bow:none"), "Skill 60 orders a plain bow: " + asked(settlement, plain));
        helper.assertTrue(asked(settlement, tierFour).contains("minecraft:bow:tier_4"), "Skill 65 orders an enchanted bow, tier 4: " + asked(settlement, tierFour));
        helper.assertTrue(asked(settlement, tierFive).contains("minecraft:bow:tier_5"), "Skill 90 orders an enchanted bow, tier 5: " + asked(settlement, tierFive));
        ToolSupplyGameTests.finish(helper, plain, tierFour, tierFive);
    }

    /** An Archer of the given skill at a Guard Post of top level, with a sword and no bow. */
    private static Settler archer(GameTestHelper helper, BlockPos relative, int skill) {
        TestSettlements.setBlock(helper, relative, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(relative);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.BOW), "Archer unlocked");
        SettlementData data = SettlementData.get(helper.getLevel());
        SettlementManager.setLevel(data, post, 5, SettlementManager.Listener.NONE);
        Settlement settlement = data.settlementAt(post).orElseThrow();
        Settler archer = ToolSupplyGameTests.worker(helper, data, settlement, post, post.offset(1, 0, 1), "Archer", CivModJobs.ARCHER.get());
        archer.getSkills().set(CivModJobs.ARCHER.get(), new SettlerSkills.Skill(skill, 0));
        archer.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.IRON_SWORD));
        return archer;
    }

    /**
     * An Archer of skill 65 orders an enchanted bow. A Craftsperson makes the bow from the sticks and string in the store, the
     * Enchanter enchants it, and it waits for the Archer, which carries it to its chest.
     */
    private static void bowEndToEnd(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ItemStack> stock = new ArrayList<>(List.of(new ItemStack(Items.STICK, 3), new ItemStack(Items.STRING, 3)));
        stock.addAll(books(level, Enchantments.POWER));
        Scene scene = scene(helper, stock);
        Settler crafter = craftsperson(helper, scene, Items.BOW);
        Settler archer = archer(helper, USER_BLOCK, 65);
        helper.setBlock(new BlockPos(3, 1, 13), Blocks.CHEST);
        BlockPos chest = helper.absolutePos(new BlockPos(3, 1, 13));
        helper.assertTrue(JobAssignments.cyclePoint(scene.setup().data(), helper.absolutePos(USER_BLOCK), chest, false, true) == JobAssignments.PointResult.COLLECT,
                "The chest is the collect inventory");

        archer.getWork().restoreToolNeeds(List.of());
        archer.getWork().decideNow(level);
        archer.getWork().decideNow(level);
        List<Request> bows = askedOf(scene.settlement(), archer).stream().filter(request -> request.item().is(Items.BOW)).toList();
        helper.assertTrue(bows.size() == 1 && bows.getFirst().mark() == EnchantMark.TIER_4, "The Archer asked for an enchanted bow: " + scene.settlement().requests());
        Request request = bows.getFirst();
        produce(helper, scene, crafter, request.id());
        helper.assertTrue(Requests.get(scene.settlement(), request.id()).isEmpty(), "The request is done: " + scene.settlement().requests()
                + ", Enchanter " + scene.enchanter().getWork().status(scene.enchanterBlock()));
        helper.assertTrue(heldFor(scene.settlement(), scene.clerk(), archer, request), "The enchanted bow waits for the Archer: "
                + Holds.heldFor(scene.settlement(), ReservedFor.settler(archer.getUUID())));

        for (int round = 0; round < 3 && !enchantedOnBelt(archer, Items.BOW); round++) {
            archer.getWork().restoreToolNeeds(List.of());
            archer.getWork().decideNow(level);
        }
        boolean inChest = ((Container) level.getBlockEntity(chest)).hasAnyMatching(stack -> stack.is(Items.BOW) && ToolStaircase.isEnchanted(stack));
        helper.assertTrue(enchantedOnBelt(archer, Items.BOW) || inChest, "The Archer has the enchanted bow: belt " + archer.getInventory().getItem(Settler.BELT_START)
                + ", " + archer.getInventory().getItem(Settler.BELT_START + 1));
        helper.assertTrue(askedOf(scene.settlement(), archer).stream().noneMatch(found -> found.item().is(Items.BOW))
                && Holds.heldFor(scene.settlement(), ReservedFor.settler(archer.getUUID())).isEmpty(), "The order for the bow ended: " + scene.settlement().requests());
        TestAssignments.unassign(scene.setup().data(), scene.clerk());
        end(helper, scene, crafter, archer);
        helper.succeed();
    }
}
