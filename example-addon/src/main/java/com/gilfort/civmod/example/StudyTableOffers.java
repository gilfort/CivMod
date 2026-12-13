package com.gilfort.civmod.example;

import java.util.ArrayList;
import java.util.List;

import com.gilfort.civmod.api.TableOffer;
import com.gilfort.civmod.api.TableOfferProvider;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * Offers of the Study Table, a table block of the addon with its own rules. The base mod cannot read such a table, so the addon
 * registers this provider ({@code CivModApi.registerOfferProvider}) and says which tables are its own: the Study Table, and no
 * other. An Enchanter working at one reads these offers; at an enchanting table it keeps the base mod's.
 * <p>
 * The Study Table ignores bookshelves. Its three slots cost 5, 10 and 15 levels and enchant at rank 1, 2 and 3 with one of three
 * enchantments, chosen from the seed. (The block is plain; a real addon's table opens a menu of its own.)
 */
final class StudyTableOffers implements TableOfferProvider {

    private static final List<ResourceKey<Enchantment>> POOL = List.of(Enchantments.UNBREAKING, Enchantments.EFFICIENCY, Enchantments.PROTECTION);

    @Override
    public boolean declares(ServerLevel level, BlockPos table) {
        return level.getBlockState(table).is(CivModExample.STUDY_TABLE.get());
    }

    @Override
    public List<TableOffer> offers(ServerLevel level, BlockPos table, long seed) {
        Holder<Enchantment> enchantment = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(POOL.get(Math.floorMod(seed, POOL.size())));
        List<TableOffer> offers = new ArrayList<>();
        for (int slot = 0; slot < 3; slot++) {
            offers.add(new TableOffer(5 * (slot + 1), List.of(new EnchantmentInstance(enchantment, slot + 1))));
        }
        return offers;
    }
}
