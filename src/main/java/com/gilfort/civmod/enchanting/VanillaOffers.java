package com.gilfort.civmod.enchanting;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.OfferProvider;
import com.gilfort.civmod.api.TableOffer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.neoforged.neoforge.event.EventHooks;

/**
 * The calculation of the vanilla enchanting menu, rebuilt for a plain book without a player: the shelf sum through the
 * enchant power bonus of every block in the ring ({@code getEnchantPowerBonus}, so modded shelves count), the cost of each
 * slot, the NeoForge level event ({@link EventHooks#onEnchantmentLevelSet}, so mods that change costs count) and the table's
 * own choice of enchantments from the tag {@code in_enchanting_table}, which leaves out treasure such as Mending.
 */
public final class VanillaOffers implements OfferProvider {

    private static final int SLOTS = 3;

    @Override
    public List<TableOffer> offers(ServerLevel level, BlockPos table, long seed) {
        ItemStack book = new ItemStack(Items.BOOK);
        int shelves = (int) shelfPower(level, table);
        RandomSource random = RandomSource.create();
        random.setSeed(seed);
        int[] costs = new int[SLOTS];
        for (int slot = 0; slot < SLOTS; slot++) {
            costs[slot] = EnchantmentHelper.getEnchantmentCost(random, slot, shelves, book);
            if (costs[slot] < slot + 1) {
                costs[slot] = 0;
            }
            costs[slot] = EventHooks.onEnchantmentLevelSet(level, table, slot, shelves, book, costs[slot]);
        }
        List<TableOffer> offers = new ArrayList<>(SLOTS);
        for (int slot = 0; slot < SLOTS; slot++) {
            offers.add(new TableOffer(costs[slot], costs[slot] > 0 ? enchantments(level, book, seed, slot, costs[slot]) : List.of()));
        }
        return offers;
    }

    /** The sum of the enchant power of the valid shelves in the ring around the table. */
    private static float shelfPower(ServerLevel level, BlockPos table) {
        float power = 0;
        for (BlockPos offset : EnchantingTableBlock.BOOKSHELF_OFFSETS) {
            if (EnchantingTableBlock.isValidBookShelf(level, table, offset)) {
                power += level.getBlockState(table.offset(offset)).getEnchantPowerBonus(level, table.offset(offset));
            }
        }
        return power;
    }

    /** What the menu would apply for a click on the slot: the table's selection, one enchantment less than two for a book. */
    private static List<EnchantmentInstance> enchantments(ServerLevel level, ItemStack book, long seed, int slot, int cost) {
        Optional<HolderSet.Named<Enchantment>> pool = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .get(EnchantmentTags.IN_ENCHANTING_TABLE);
        if (pool.isEmpty()) {
            return List.of();
        }
        RandomSource random = RandomSource.create();
        random.setSeed(seed + slot);
        List<EnchantmentInstance> selected = EnchantmentHelper.selectEnchantment(random, book, cost, pool.get().stream());
        if (selected.size() > 1) {
            selected.remove(random.nextInt(selected.size()));
        }
        return selected;
    }
}
