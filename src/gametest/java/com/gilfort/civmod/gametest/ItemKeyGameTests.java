package com.gilfort.civmod.gametest;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the item identity (#267): the relevant-component key, pure functions without a world.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ItemKeyGameTests {

    private ItemKeyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "item_key_identity", ItemKeyGameTests::identity);
            TestFunctions.register(helper, "item_key_codec", ItemKeyGameTests::codec);
            TestFunctions.register(helper, "item_key_prototype", ItemKeyGameTests::prototype);
            TestFunctions.register(helper, "item_key_enchantments", ItemKeyGameTests::enchantments);
            TestFunctions.register(helper, "item_key_enchantments_stock", ItemKeyGameTests::enchantmentsStock);
        });
    }

    /** A potion stack of the one item {@code minecraft:potion}. */
    static ItemStack potion(Holder<Potion> type) {
        return PotionContents.createItemStack(Items.POTION, type);
    }

    /** Components a stack only has as the item's prototype defaults are no part of its key. */
    private static void prototype(GameTestHelper helper) {
        helper.assertTrue(ItemKey.of(new ItemStack(Items.POTION)).equals(ItemKey.of(Items.POTION)), "A bare potion stack is the plain potion key");
        helper.assertTrue(ItemKey.of(new ItemStack(Items.POTION)).components().isEmpty(), "No components from prototype defaults");
        ItemStack reset = new ItemStack(Items.POTION);
        reset.set(DataComponents.POTION_CONTENTS, PotionContents.EMPTY);
        helper.assertTrue(ItemKey.of(reset).equals(ItemKey.of(Items.POTION)), "Potion contents equal to the prototype's are dropped");
        helper.assertTrue(!ItemKey.of(potion(Potions.WATER)).equals(ItemKey.of(Items.POTION)), "A water bottle still differs from the bare potion");
        helper.succeed();
    }

    /** Potions of different types differ, a custom name does not matter, a plain item has no components. */
    private static void identity(GameTestHelper helper) {
        ItemStack healing = potion(Potions.HEALING);
        ItemStack water = potion(Potions.WATER);
        helper.assertTrue(!ItemKey.of(healing).equals(ItemKey.of(water)), "Healing and water bottle are different keys");
        helper.assertTrue(ItemKey.of(healing).equals(ItemKey.of(potion(Potions.HEALING))), "Two Potions of Healing are one key");
        ItemStack renamed = healing.copy();
        renamed.set(DataComponents.CUSTOM_NAME, Component.literal("Elixir"));
        helper.assertTrue(ItemKey.of(renamed).equals(ItemKey.of(healing)), "A custom name is ignored");
        helper.assertTrue(ItemKey.of(healing).matches(renamed), "matches() ignores the custom name");
        helper.assertTrue(!ItemKey.of(healing).matches(water), "A water bottle is not a Potion of Healing");
        helper.assertTrue(ItemKey.of(new ItemStack(Items.STICK)).equals(ItemKey.of(Items.STICK)), "A plain stack is its item key");
        helper.assertTrue(ItemKey.of(ItemStack.EMPTY).isEmpty() && ItemKey.of(Items.AIR).equals(ItemKey.EMPTY), "Empty is EMPTY");
        ItemStack back = ItemKey.of(healing).toStack(3);
        helper.assertTrue(back.getCount() == 3 && ItemKey.of(back).equals(ItemKey.of(healing)), "toStack keeps the relevant components");
        helper.succeed();
    }

    /** The save codec round-trips a potion key and a plain item key; the plain item id of older saves is not read. */
    private static void codec(GameTestHelper helper) {
        ItemKey healing = ItemKey.of(potion(Potions.HEALING));
        JsonElement json = ItemKey.CODEC.encodeStart(JsonOps.INSTANCE, healing).getOrThrow();
        helper.assertTrue(ItemKey.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().equals(healing), "Round trip: " + json);
        ItemKey stick = ItemKey.of(Items.STICK);
        JsonElement plain = ItemKey.CODEC.encodeStart(JsonOps.INSTANCE, stick).getOrThrow();
        helper.assertTrue(ItemKey.CODEC.parse(JsonOps.INSTANCE, plain).getOrThrow().equals(stick), "Plain item round trip: " + plain);
        helper.assertTrue(ItemKey.CODEC.parse(JsonOps.INSTANCE, new JsonPrimitive("minecraft:stick")).result().isEmpty(),
                "A plain item id is no longer read");
        helper.succeed();
    }

    private static ItemStack enchanted(ServerLevel level, Item item, ResourceKey<Enchantment> enchantment, int rank) {
        ItemStack stack = new ItemStack(item);
        stack.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment), rank);
        return stack;
    }

    private static ItemStack book(ServerLevel level, ResourceKey<Enchantment> enchantment, int rank) {
        ItemStack stack = new ItemStack(Items.ENCHANTED_BOOK);
        stack.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment), rank);
        return stack;
    }

    /** Enchantments tell pieces and books apart; damage, a custom name and an empty enchantment list do not. */
    private static void enchantments(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemKey plain = ItemKey.of(new ItemStack(Items.DIAMOND_PICKAXE));
        ItemKey sharp = ItemKey.of(enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3));
        helper.assertTrue(!plain.equals(sharp), "An enchanted pickaxe and a plain one are two keys");
        helper.assertTrue(sharp.enchanted() && !plain.enchanted() && ItemKey.of(book(level, Enchantments.SHARPNESS, 1)).enchanted(), "Only enchanted keys say so");
        helper.assertTrue(!plain.matches(enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3)), "A plain key does not match an enchanted piece");
        helper.assertTrue(sharp.matches(enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3)), "The enchanted key matches an equal piece");
        helper.assertTrue(!sharp.equals(ItemKey.of(enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 4))), "Another rank is another key");
        helper.assertTrue(!sharp.equals(ItemKey.of(enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.UNBREAKING, 3))), "Another enchantment is another key");
        ItemStack worn = enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3);
        worn.setDamageValue(40);
        worn.set(DataComponents.CUSTOM_NAME, Component.literal("Old Faithful"));
        helper.assertTrue(ItemKey.of(worn).equals(sharp), "Damage and a custom name are ignored");
        ItemStack emptied = new ItemStack(Items.DIAMOND_PICKAXE);
        emptied.set(DataComponents.ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY);
        helper.assertTrue(ItemKey.of(emptied).equals(plain), "An empty enchantment list is the plain piece");
        ItemKey sharpness = ItemKey.of(book(level, Enchantments.SHARPNESS, 3));
        helper.assertTrue(!sharpness.equals(ItemKey.of(book(level, Enchantments.PROTECTION, 3))), "A Sharpness book and a Protection book are two keys");
        helper.assertTrue(!sharpness.equals(ItemKey.of(book(level, Enchantments.SHARPNESS, 4))), "Two ranks of one book are two keys");
        helper.assertTrue(sharpness.equals(ItemKey.of(book(level, Enchantments.SHARPNESS, 3))), "Two equal books are one key");
        helper.assertTrue(!sharpness.equals(ItemKey.of(new ItemStack(Items.ENCHANTED_BOOK))), "A book with an enchantment differs from the bare book");
        ItemStack back = sharp.toStack(2);
        helper.assertTrue(back.getCount() == 2 && ItemKey.of(back).equals(sharp) && back.getEnchantments().size() == 1, "toStack keeps the enchantments");
        var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        JsonElement json = ItemKey.CODEC.encodeStart(ops, sharpness).getOrThrow();
        helper.assertTrue(ItemKey.CODEC.parse(ops, json).getOrThrow().equals(sharpness), "The book key round-trips: " + json);
        helper.succeed();
    }

    /** A store counts an enchanted pickaxe and a plain one as two kinds, and the books by enchantment. */
    private static void enchantmentsStock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos chest = new BlockPos(1, 1, 1);
        helper.setBlock(chest, Blocks.CHEST);
        Container container = (ChestBlockEntity) helper.getBlockEntity(chest, ChestBlockEntity.class);
        container.setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
        container.setItem(1, enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3));
        container.setItem(2, enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3));
        container.setItem(3, book(level, Enchantments.SHARPNESS, 3));
        container.setItem(4, book(level, Enchantments.PROTECTION, 3));
        container.setItem(5, book(level, Enchantments.SHARPNESS, 3));
        var stock = ClerkStorage.stock(level, helper.absolutePos(chest), true);
        ItemKey plain = ItemKey.of(Items.DIAMOND_PICKAXE);
        helper.assertTrue(stock.count(plain) == 1, "One plain pickaxe: " + stock.count(plain));
        helper.assertTrue(stock.count(ItemKey.of(enchanted(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3))) == 2, "Two enchanted pickaxes");
        helper.assertTrue(stock.count(ItemKey.of(book(level, Enchantments.SHARPNESS, 3))) == 2, "Two Sharpness III books");
        helper.assertTrue(stock.count(ItemKey.of(book(level, Enchantments.PROTECTION, 3))) == 1, "One Protection III book");
        helper.assertTrue(stock.counts().size() == 4, "Four kinds in the store: " + stock.counts().size());
        helper.succeed();
    }
}
