package com.gilfort.civmod.job;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerRevival;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.server.level.ServerLevel;

/**
 * The Totems of a Mortuary (vault {@code Jobs/Undertaker.md}): any item of the revival tag in the storage the Undertaker takes its
 * supplies from, which is the Mortuary's own unless another collect inventory is set. It does not matter how a Totem got there; the
 * Undertaker never orders one through the Home Clerk.
 */
final class MortuaryTotems {

    private MortuaryTotems() {
    }

    /**
     * @param level the level
     * @param site  a Mortuary
     * @return whether a Totem is in its storage; a storage in an unloaded chunk reads as empty
     */
    static boolean present(ServerLevel level, JobBlockSite site) {
        return storage(level, site).contains(SettlerRevival::isRevivalItem);
    }

    /**
     * Takes one Totem out of the storage.
     *
     * @param level the level
     * @param site  a Mortuary
     * @return whether there was one
     */
    static boolean take(ServerLevel level, JobBlockSite site) {
        Stock storage = storage(level, site);
        return storage.entries().keySet().stream().filter(resource -> SettlerRevival.isRevivalItem(resource.toStack())).findFirst()
                .map(resource -> !storage.take(resource, 1).isEmpty()).orElse(false);
    }

    /**
     * A revival is done: the Totem is used up unless the Undertaker's skill keeps it. The roll is the settler's own, so a test can seed it.
     *
     * @param level      the level
     * @param site       the Mortuary
     * @param undertaker the Undertaker that revived
     * @param skill      its skill level
     * @param numbers    the numbers of its job
     */
    static void spend(ServerLevel level, JobBlockSite site, Settler undertaker, int skill, UndertakerNumbers numbers) {
        double chance = UndertakerRules.keepChancePercent(skill, numbers);
        if (!UndertakerRules.keepsTotem(chance, undertaker.getRandom().nextDouble() * 100.0)) {
            take(level, site);
        }
    }

    private static Stock storage(ServerLevel level, JobBlockSite site) {
        return ClerkStorage.stock(level, site.collect(), true);
    }
}
