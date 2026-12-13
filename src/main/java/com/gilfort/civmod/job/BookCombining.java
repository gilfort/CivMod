package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.logistics.ItemKey;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * The Enchanter's combining (vault {@code Jobs/Enchanter.md}): two enchanted books with the same single enchantment at the same
 * rank become one book of the next rank, for free, as long as the rank is below the enchantment's own maximum (the game's, or
 * a mod's). A book with several enchantments is not combined. {@link BookStep} plans it before the next new book.
 */
final class BookCombining {

    /** Operations one combine takes. */
    private static final double COMBINE_WORK_TIME = 1.0;

    private BookCombining() {
    }

    /** The one enchantment of a book and its rank. */
    private record Single(Holder<Enchantment> enchantment, int level) {
        boolean mayRise() {
            return level < enchantment.value().getMaxLevel();
        }
    }

    /**
     * @param have what the settler can reach, by thing
     * @return the plan that combines the pairs of the lowest rank first (of one rank by the enchantment's id, to stay stable), empty
     *         if no pair can be combined
     */
    static Optional<OwnStep.Plan> plan(Map<ItemKey, Integer> have) {
        return have.entrySet().stream()
                .filter(entry -> entry.getValue() >= 2)
                .flatMap(entry -> single(entry.getKey().toStack(1)).filter(Single::mayRise).map(single -> new Pairs(entry.getKey(), single, entry.getValue() / 2)).stream())
                .min(Comparator.<Pairs>comparingInt(pairs -> pairs.single().level()).thenComparing(pairs -> pairs.single().enchantment().getRegisteredName()))
                .map(pairs -> new OwnStep.Plan(product(pairs.single().enchantment(), pairs.single().level() + 1), List.of(pairs.key(), pairs.key()),
                        pairs.count(), COMBINE_WORK_TIME));
    }

    /** Books of one kind that can be combined: how many pairs there are. */
    private record Pairs(ItemKey key, Single single, int count) {
    }

    /** @return whether the inputs taken for an execution are books to combine (a new book starts from a plain book) */
    static boolean isCombine(List<ItemStack> consumed) {
        return !consumed.isEmpty() && consumed.getFirst().is(Items.ENCHANTED_BOOK);
    }

    /**
     * @param consumed the two books taken
     * @return the one book of the next rank; the books themselves if they are not an equal pair that may still be combined
     */
    static List<ItemStack> combine(List<ItemStack> consumed) {
        Optional<Single> single = single(consumed.getFirst());
        if (consumed.size() != 2 || single.isEmpty() || !single.get().mayRise() || !ItemKey.of(consumed.get(1)).equals(ItemKey.of(consumed.getFirst()))) {
            return consumed;
        }
        return List.of(book(single.get().enchantment(), single.get().level() + 1));
    }

    /** @return the enchantment and rank of an enchanted book that carries exactly one enchantment */
    private static Optional<Single> single(ItemStack stack) {
        ItemEnchantments stored = stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (!stack.is(Items.ENCHANTED_BOOK) || stored.size() != 1) {
            return Optional.empty();
        }
        Holder<Enchantment> enchantment = stored.keySet().iterator().next();
        return Optional.of(new Single(enchantment, stored.getLevel(enchantment)));
    }

    private static Predicate<ItemStack> product(Holder<Enchantment> enchantment, int level) {
        return stack -> single(stack).filter(single -> single.enchantment().equals(enchantment) && single.level() == level).isPresent();
    }

    private static ItemStack book(Holder<Enchantment> enchantment, int level) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        EnchantmentHelper.updateEnchantments(book, enchantments -> enchantments.set(enchantment, level));
        return book;
    }
}
