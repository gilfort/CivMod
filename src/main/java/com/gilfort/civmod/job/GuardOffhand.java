package com.gilfort.civmod.job;

import java.util.Optional;
import java.util.function.Predicate;

import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.world.item.ItemStack;

/**
 * The offhand gear of a Guard Job ({@link GuardSpecializationProfile#offhandGear}): when the offhand slot holds none and the
 * collect inventory has one, the Guard takes it there ({@link GuardLoop}). What the slot held moves to the pockets; without a
 * free pocket it stays, and the Guard does not go. Nothing is ordered.
 */
final class GuardOffhand {

    private GuardOffhand() {
    }

    /**
     * @param settler        the Guard
     * @param specialization what its Job sets
     * @param collect        what it reaches at its collect inventory
     * @return whether its offhand gear waits there and it has room to take it
     */
    static boolean waits(Settler settler, GuardSpecializationProfile specialization, Stock collect) {
        return specialization.offhandGear().filter(gear -> wants(settler, gear)).flatMap(gear -> SettlerTools.find(collect, gear)).isPresent();
    }

    /**
     * Takes the offhand gear into the offhand slot, if the Guard wants it and the stock has it.
     *
     * @param shell          the Settler Shell of the Guard
     * @param specialization what its Job sets
     * @param stock          what it reaches at its collect inventory
     * @return whether it took one
     */
    static boolean take(SettlerWork shell, GuardSpecializationProfile specialization, Stock stock) {
        Settler settler = shell.settler();
        Optional<Predicate<ItemStack>> gear = specialization.offhandGear().filter(wanted -> wants(settler, wanted));
        Optional<Integer> index = gear.flatMap(wanted -> SettlerTools.find(stock, wanted));
        ItemStack taken = index.map(stock::takeOne).orElse(ItemStack.EMPTY);
        if (taken.isEmpty()) {
            return false;
        }
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        if (!held.isEmpty()) {
            shell.meals().addToPockets(held);
        }
        settler.getInventory().setItem(Settler.OFFHAND, taken);
        return true;
    }

    /** Whether the slot lacks the gear and what it holds instead has a free pocket to go to. */
    private static boolean wants(Settler settler, Predicate<ItemStack> gear) {
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        return !gear.test(held) && (held.isEmpty() || hasFreePocket(settler));
    }

    private static boolean hasFreePocket(Settler settler) {
        for (int slot = Settler.POCKETS_START; slot < Settler.POCKETS_START + Settler.POCKETS_SIZE; slot++) {
            if (settler.getInventory().getItem(slot).isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
