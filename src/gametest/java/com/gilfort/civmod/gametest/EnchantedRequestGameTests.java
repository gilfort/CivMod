package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.menu.ClerkTabData;
import com.gilfort.civmod.menu.ClerkTabData.TaskRow;
import com.gilfort.civmod.menu.ClerkTabData.TaskStatus;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.StockTab;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.OneTimeOrders;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the mark "enchanted" on a request (vault {@code Jobs/Enchanter.md}, spec #503, ticket #505): the four values
 * and how they are saved and shown, which stored pieces fulfil a marked request, the player's one-time order through the
 * Stock tab, and that no pattern producer claims a marked request while no Enchanter works.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class EnchantedRequestGameTests {

    private EnchantedRequestGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "enchanted_request_fulfilled_by_enchanted_piece", EnchantedRequestGameTests::fulfilledByEnchantedPiece);
            TestFunctions.register(helper, "enchanted_request_saves_all_marks", EnchantedRequestGameTests::savesAllMarks);
            TestFunctions.register(helper, "enchanted_request_posted_with_mark", EnchantedRequestGameTests::postedWithMark);
            TestFunctions.register(helper, "enchanted_request_one_time_order", EnchantedRequestGameTests::oneTimeOrder);
            TestFunctions.register(helper, "enchanted_request_stays_open_without_enchanter", EnchantedRequestGameTests::staysOpenWithoutEnchanter);
        });
    }

    private static final ItemKey PICKAXE = ItemKey.of(Items.DIAMOND_PICKAXE);

    private static ItemKey enchanted(GameTestHelper helper, net.minecraft.world.item.Item item, net.minecraft.resources.ResourceKey<net.minecraft.world.item.enchantment.Enchantment> enchantment) {
        return ItemKey.of(GuardEnchantmentGameTests.enchanted(helper, item, enchantment, 1));
    }

    /** A stored piece of the asked item with an enchantment fulfils the mark; a plain piece, a curse only, another item or a book do not. */
    private static void fulfilledByEnchantedPiece(GameTestHelper helper) {
        ItemKey sharp = enchanted(helper, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY);
        ItemKey cursed = enchanted(helper, Items.DIAMOND_PICKAXE, Enchantments.VANISHING_CURSE);
        ItemStack mixed = GuardEnchantmentGameTests.enchanted(helper, Items.DIAMOND_PICKAXE, Enchantments.VANISHING_CURSE, 1);
        mixed.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING), 2);
        ItemKey other = enchanted(helper, Items.IRON_PICKAXE, Enchantments.EFFICIENCY);
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        book.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.EFFICIENCY), 1);

        for (EnchantMark mark : List.of(EnchantMark.FROM_PLAYER, EnchantMark.TIER_4, EnchantMark.TIER_5)) {
            Request request = marked(mark);
            helper.assertTrue(request.fulfilledBy(sharp), mark + ": an enchanted piece of the item fulfils it");
            helper.assertTrue(request.fulfilledBy(ItemKey.of(mixed)), mark + ": a curse beside a real enchantment still counts");
            helper.assertFalse(request.fulfilledBy(PICKAXE), mark + ": a plain piece does not");
            helper.assertFalse(request.fulfilledBy(cursed), mark + ": a piece with only curses does not");
            helper.assertFalse(request.fulfilledBy(other), mark + ": an enchanted piece of another item does not");
            helper.assertFalse(request.fulfilledBy(ItemKey.of(book)), mark + ": a book does not");
        }
        Request plain = marked(EnchantMark.NONE);
        helper.assertTrue(plain.fulfilledBy(PICKAXE), "Without a mark the plain piece fulfils the request");
        helper.assertFalse(plain.fulfilledBy(sharp), "and an enchanted piece is another kind (spec #503, ticket #504)");
        helper.assertTrue(plain.servedByPattern(PICKAXE) && !marked(EnchantMark.TIER_4).servedByPattern(PICKAXE), "Only a plain request is served by a pattern");
        helper.succeed();
    }

    private static Request marked(EnchantMark mark) {
        return new Request(UUID.randomUUID(), PICKAXE, 1, 0, Optional.empty(), Optional.empty(), Optional.empty(), List.of(), List.of(), Optional.empty(),
                false, mark);
    }

    /** Each of the four marks keeps its value in a save; a save without the field reads as no mark. */
    private static void savesAllMarks(GameTestHelper helper) {
        RegistryOps<Tag> ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        for (EnchantMark mark : EnchantMark.values()) {
            Request request = marked(mark);
            helper.assertTrue(roundTrip(Request.CODEC, ops, request).equals(request), mark + " survives a save: " + roundTrip(Request.CODEC, ops, request));
        }
        helper.assertTrue(EnchantMark.values().length == 4, "Four values: none, from the player, need tier 4, need tier 5");
        Tag saved = Request.CODEC.encodeStart(ops, marked(EnchantMark.NONE)).getOrThrow();
        helper.assertFalse(saved.toString().contains("tier") || saved.toString().contains("player"), "No mark writes no value: " + saved);
        helper.succeed();
    }

    private static <T> T roundTrip(Codec<T> codec, RegistryOps<Tag> ops, T value) {
        Tag saved = codec.encodeStart(ops, value).getOrThrow();
        return codec.parse(ops, saved).getOrThrow();
    }

    /** The API for later tickets: a reserved request for a tier posts with its mark and the plain piece; the mark is not lost on a claim. */
    private static void postedWithMark(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        UUID settler = UUID.randomUUID();

        Request tier4 = Requests.postReserved(data, settlement, enchanted(helper, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY), 1, clerk,
                ReservedFor.settler(settler), EnchantMark.TIER_4);

        helper.assertTrue(tier4.mark() == EnchantMark.TIER_4 && tier4.item().equals(PICKAXE), "The request asks for the plain piece with the mark: " + tier4);
        helper.assertTrue(tier4.reservedFor().isPresent() && tier4.target().equals(Optional.of(clerk)), "and is held for the settler at the Clerk");
        Request claimed = Requests.get(settlement, tier4.id()).orElseThrow().withClaim(settler, "Enna", 1);
        helper.assertTrue(claimed.mark() == EnchantMark.TIER_4 && claimed.withDeliveredInFull(settler).mark() == EnchantMark.TIER_4, "Every change keeps the mark");
        helper.assertTrue(Requests.postReserved(data, settlement, PICKAXE, 1, clerk, ReservedFor.settler(settler)).mark() == EnchantMark.NONE,
                "The plain overload posts no mark");
        TestAssignments.unassign(data, clerk);
        helper.succeed();
    }

    private static StockTab stockTab(GameTestHelper helper, BlockPos clerk) {
        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        player.snapTo(clerk.getX() + 0.5, clerk.getY() + 1, clerk.getZ() + 0.5);
        JobBlockEntity entity = (JobBlockEntity) helper.getLevel().getBlockEntity(clerk);
        JobBlockMenu menu = new JobBlockMenu(1, player.getInventory(), entity, JobBlockInfo.of(ModJobs.CLERK.get(), entity.getJobLevel()));
        return menu.tab(StockTab.class).orElseThrow();
    }

    /** The box "enchanted" of the Stock tab's one-time order: the order is marked "from the player" and asks for the plain piece. */
    private static void oneTimeOrder(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        StockTab tab = stockTab(helper, clerk);

        tab.order(PICKAXE, 2, EnchantMark.FROM_PLAYER);
        tab.order(PICKAXE, 1, EnchantMark.NONE);
        tab.order(enchanted(helper, Items.IRON_SWORD, Enchantments.SHARPNESS), 1, EnchantMark.FROM_PLAYER);
        tab.order(ItemKey.of(Items.TORCH), 1, EnchantMark.FROM_PLAYER);

        List<Request> orders = Requests.oneTime(settlement, clerk);
        helper.assertTrue(orders.size() == 3, "Three orders: the torch cannot be enchanted: " + orders);
        Request enchantedOrder = orders.stream().filter(order -> order.item().equals(PICKAXE) && order.marked()).findFirst().orElseThrow();
        helper.assertTrue(enchantedOrder.mark() == EnchantMark.FROM_PLAYER && enchantedOrder.amount() == 2 && enchantedOrder.oneTime(),
                "The box posts a one-time order from the player: " + enchantedOrder);
        helper.assertTrue(orders.stream().anyMatch(order -> order.item().equals(PICKAXE) && order.mark() == EnchantMark.NONE), "Without the box the order stays plain");
        helper.assertTrue(orders.stream().anyMatch(order -> order.item().equals(ItemKey.of(Items.IRON_SWORD)) && order.mark() == EnchantMark.FROM_PLAYER),
                "An item that already carries enchantments asks for the plain piece");
        helper.assertTrue(OneTimeOrders.place(data, clerk, ItemKey.of(Items.BEDROCK), 1, EnchantMark.FROM_PLAYER).isEmpty(), "An item that cannot be enchanted is refused");
        TestAssignments.unassign(data, clerk);
        helper.succeed();
    }

    /**
     * With no Enchanter the order stays open and the Tasks tab shows what is missing; a Craftsperson who knows the plain
     * piece does not claim it, while it works a plain request for the same item.
     */
    private static void staysOpenWithoutEnchanter(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        ItemKey stonePickaxe = ItemKey.of(Items.STONE_PICKAXE);
        StockTab tab = stockTab(helper, clerk);
        tab.order(stonePickaxe, 1, EnchantMark.FROM_PLAYER);
        Request order = Requests.oneTime(settlement, clerk).getFirst();

        TaskRow row = ClerkTabData.of(level, clerk).tasks().getFirst();
        helper.assertTrue(row.status() == TaskStatus.BLOCKED, "Blocked while nobody enchants: " + row.status());
        helper.assertTrue(mentions(row.text(), "civmod.gui.clerk.request.enchanted"), "The line says enchanted: " + row.text());
        helper.assertTrue(row.details().stream().anyMatch(line -> mentions(line, "civmod.gui.clerk.request.no_enchanter")), "and what is missing: " + row.details());

        BlockPos craft = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 5));
        CraftspersonGameTests.define(helper, craft, 0, Items.STONE_PICKAXE);
        Settler settler = CraftspersonGameTests.craftsperson(helper, craft, new BlockPos(2, 1, 7), "Cora");
        settler.getWork().decideNow(level);
        Request untouched = Requests.get(settlement, order.id()).orElseThrow();
        helper.assertTrue(untouched.claims().isEmpty() && untouched.missing().isEmpty() && untouched.amount() == 1,
                "The Craftsperson leaves the marked order alone: " + untouched);

        tab.order(stonePickaxe, 1, EnchantMark.NONE);
        settler.getWork().decideNow(level);
        Request plain = Requests.oneTime(settlement, clerk).stream().filter(found -> !found.marked()).findFirst().orElseThrow();
        helper.assertTrue(!plain.missing().isEmpty() || !plain.claims().isEmpty(), "while the plain order for the same item is worked on: " + plain);
        Request stillUntouched = Requests.get(settlement, order.id()).orElseThrow();
        helper.assertTrue(stillUntouched.claims().isEmpty() && stillUntouched.missing().isEmpty(), "and the marked one stays open: " + stillUntouched);
        TestAssignments.unassign(data, clerk);
        settler.discard();
        helper.succeed();
    }

    private static boolean mentions(Component component, String key) {
        return ComponentSerialization.CODEC.encodeStart(JsonOps.INSTANCE, component).getOrThrow().toString().contains(key);
    }
}
