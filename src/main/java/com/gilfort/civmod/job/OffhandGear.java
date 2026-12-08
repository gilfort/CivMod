package com.gilfort.civmod.job;

import java.util.function.Predicate;
import java.util.function.Supplier;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.npc.ThoughtBubble;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * What a Guard Job holds in its offhand slot and how it is supplied ({@link GuardSpecializationProfile#offhandGear},
 * {@link GuardOffhand}).
 *
 * @param fits    which items count
 * @param ordered what is asked for at the Home Clerk, also the icon of the bubble while the slot holds none
 * @param amounts when a supply is due and how much it brings
 * @param special which of the items are never asked for nor taken from the Clerk's store. Where they lie in the collect
 *                inventory, a supply trip takes them first, and while the slot holds some, nothing else is added or asked for
 * @param bubble  the problem bubble while the slot holds none
 */
record OffhandGear(Predicate<ItemStack> fits, Supplier<Item> ordered, Amounts amounts, Predicate<ItemStack> special,
        ThoughtBubble bubble) {

    /**
     * @param refillBelow a supply is due while the slot holds fewer than this
     * @param fillTo      how many the slot is filled up to then
     */
    record Amounts(int refillBelow, int fillTo) {

        /** A single thing, supplied while the slot has none. */
        static final Amounts ONE = new Amounts(1, 1);
    }

    /**
     * @param held what the offhand slot holds
     * @return how many the slot is to be supplied with, 0 while no supply is due
     */
    int missing(ItemStack held) {
        if (!fits.test(held)) {
            return amounts.fillTo();
        }
        // A thing that stacks lower than the amounts is supplied up to its own stack.
        int most = Math.min(amounts.fillTo(), held.getMaxStackSize());
        return held.getCount() < Math.min(amounts.refillBelow(), most) ? most - held.getCount() : 0;
    }

    /**
     * @param held what the offhand slot holds
     * @return whether it holds some of the {@link #special} gear
     */
    boolean holdsSpecial(ItemStack held) {
        return fits.test(held) && special.test(held);
    }

    /**
     * @param held what the offhand slot holds
     * @return what may be added to it: more of the same where it holds some of the gear, else any of the gear
     */
    Predicate<ItemStack> toAddTo(ItemStack held) {
        return fits.test(held) ? stack -> ItemStack.isSameItemSameComponents(held, stack) : fits;
    }

    /**
     * @return the gear as stock and requests name it
     */
    Predicate<ItemKey> kind() {
        return key -> fits.test(key.toStack());
    }

    /**
     * @return the part of the gear the Home Clerk is asked for
     */
    Predicate<ItemKey> orderable() {
        return kind().and(key -> !special.test(key.toStack()));
    }
}
