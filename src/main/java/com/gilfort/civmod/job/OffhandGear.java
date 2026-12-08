package com.gilfort.civmod.job;

import java.util.function.Predicate;
import java.util.function.Supplier;

import com.gilfort.civmod.logistics.ItemKey;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * What a Guard Job holds in its offhand slot and how it is supplied ({@link GuardSpecializationProfile#offhandGear},
 * {@link GuardOffhand}).
 *
 * @param fits        which items count
 * @param ordered     what is asked for at the Home Clerk, also the icon of the bubble while the slot holds none
 * @param refillBelow a supply is due while the slot holds fewer than this
 * @param fillTo      how many the slot is filled up to then
 */
record OffhandGear(Predicate<ItemStack> fits, Supplier<Item> ordered, int refillBelow, int fillTo) {

    /**
     * @param held what the offhand slot holds
     * @return how many the slot is to be supplied with, 0 while no supply is due
     */
    int missing(ItemStack held) {
        int count = fits.test(held) ? held.getCount() : 0;
        return count < refillBelow ? fillTo - count : 0;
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
}
