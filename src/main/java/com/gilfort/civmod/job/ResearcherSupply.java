package com.gilfort.civmod.job;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.improvement.StudyShare;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * The material of a Researcher (vault {@code Jobs/Researcher.md}): of every switched-on material a stock of
 * {@link StudyMaterial#stock} in the collect inventory of its desk, fetched through the Home Clerk like the Doctor's
 * stock ({@link ConsumableOrders}). Only unchanged stacks count, at the desk and in the store: a renamed book is not
 * studied, so it is not fetched either. A material is fetched once less than half of its stock is left, then up to the full
 * number. A switched-off one ({@link StudyMaterialSwitch}) is not asked for.
 */
final class ResearcherSupply {

    private ResearcherSupply() {
    }

    /**
     * Keeps the desk stocked while something is left to research; with nothing left, what is on order is given up.
     *
     * @param who the Researcher and its Job
     */
    static void fill(ConsumableOrders.Worker who) {
        if (!StudyShare.hasTarget(who.settler())) {
            ToolOrders.cancel(who.level(), who.settler().getUUID(), ResearcherSupply::isSupply);
            return;
        }
        Optional<BlockPos> home = ToolOrders.supplyClerk(who.site());
        BlockPos collect = who.site().collect();
        // An unloaded inventory reads as empty: nothing may be ordered for that.
        if (home.isEmpty() || !who.level().isLoaded(collect) || !who.level().isLoaded(home.get())) {
            return;
        }
        Map<ItemResource, Long> atHand = ClerkStorage.stock(who.level(), collect, true).entries();
        for (StudyMaterial material : StudyMaterials.all()) {
            if (who.site().block().studies(material.item())) {
                fill(who, home.get(), material, atHand.getOrDefault(material.resource(), 0L));
            }
        }
    }

    /**
     * @param key a thing
     * @return whether it is a study material
     */
    static boolean isSupply(ItemKey key) {
        return StudyMaterials.all().stream().anyMatch(material -> key.equals(ItemKey.of(material.item())));
    }

    private static void fill(ConsumableOrders.Worker who, BlockPos home, StudyMaterial material, long there) {
        ItemKey item = ItemKey.of(material.item());
        ReservedFor me = ReservedFor.settler(who.settler().getUUID());
        if (there >= material.stock()) {
            ToolOrders.cancel(who.level(), who.settler().getUUID(), item::equals);
        } else if (2 * there < material.stock() || ConsumableOrders.waitsFor(who.site(), me, item::equals)) {
            // An order that runs goes on until the stock is full, also past the half.
            ConsumableOrders.fetch(who, me, home,
                    new ConsumableOrders.Wanted(item::equals, List.of(item), (int) (material.stock() - there), ConsumableOrders.Rest.AT_ONCE,
                            ConsumableOrders.Stacks.UNCHANGED));
        }
    }
}
