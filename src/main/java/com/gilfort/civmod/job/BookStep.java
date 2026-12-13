package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.enchanting.BookPrice;
import com.gilfort.civmod.enchanting.TableOffer;
import com.gilfort.civmod.enchanting.TableOffers;
import com.gilfort.civmod.enchanting.XpPayment;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.settlement.BookSwitch;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The Enchanter's own step that makes enchanted books (vault {@code Jobs/Enchanter.md}). With no request, as long as the
 * switch at the JobBlock is on, it first combines equal books ({@link BookCombining}). Then, while the Home Clerk store holds
 * fewer than {@code book_cap} enchanted books, it takes the topmost offer of its enchanting table for a plain book, pays the
 * offer's price in XP items and a plain book from the store and makes a book with what the offer enchants. A round makes one
 * book: the price (with the skill's discount roll) and the enchantment come from one seed drawn when the round is planned, and
 * every book draws its own.
 */
final class BookStep implements OwnStep {

    /** Operations one book takes. */
    private static final double BOOK_WORK_TIME = 1.0;

    @Override
    public boolean claims(ServerLevel level, Request request) {
        return false;
    }

    @Override
    public Plan plan(Context context, Request request, Map<ItemKey, Integer> have) {
        throw new IllegalStateException("The book step claims no request, so it plans none: " + request);
    }

    @Override
    public Optional<Plan> idle(Context context, Map<ItemKey, Integer> have) {
        if (!BookSwitch.isOn(context.level(), context.jobBlock())) {
            return Optional.empty();
        }
        // A pair is combined first; it lowers the number of books, so the cap does not stop it.
        Optional<Plan> combine = BookCombining.plan(have);
        if (combine.isPresent()) {
            return combine;
        }
        if (enchantedBooks(have) >= EnchanterNumbers.currentBookCap()) {
            return Optional.empty();
        }
        long seed = context.random().nextLong();
        Optional<TableOffer> offer = TableOffers.topmost(context.level(), context.station(), seed);
        if (offer.isEmpty()) {
            return Optional.empty();
        }
        XpPayment.Payment payment = XpPayment.choose(priceOf(context, offer.get(), seed), have);
        List<ItemKey> inputs = new ArrayList<>();
        inputs.add(ItemKey.of(Items.BOOK));
        inputs.addAll(payment.items());
        return Optional.of(new Plan(stack -> stack.is(Items.ENCHANTED_BOOK), inputs, 1, BOOK_WORK_TIME, seed));
    }

    @Override
    public List<ItemStack> execute(Context context, Plan plan, BlockPos station, List<ItemStack> consumed) {
        if (BookCombining.isCombine(consumed)) {
            return BookCombining.combine(consumed);
        }
        Optional<TableOffer> offer = TableOffers.topmost(context.level(), station, plan.seed());
        if (offer.isEmpty()) {
            // The table changed since the round was planned: nothing is made and nothing is lost.
            return consumed;
        }
        ItemStack plainBook = consumed.getFirst();
        return List.of(plainBook.getItem().applyEnchantments(plainBook, offer.get().enchantments()));
    }

    /**
     * What the offer costs in XP points; the one place the price of a book is decided. The skill of the Enchanter rolls a
     * discount from the seed of the round, once per book; catch-up pays the mean instead.
     */
    private static int priceOf(Context context, TableOffer offer, long seed) {
        int points = BookPrice.points(offer.level());
        return context.catchUp() ? BookPrice.mean(points, context.skill()) : BookPrice.rolled(points, context.skill(), seed);
    }

    private static int enchantedBooks(Map<ItemKey, Integer> have) {
        return have.entrySet().stream().filter(entry -> entry.getKey().item() == Items.ENCHANTED_BOOK).mapToInt(Map.Entry::getValue).sum();
    }
}
