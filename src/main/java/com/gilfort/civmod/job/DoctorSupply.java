package com.gilfort.civmod.job;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.StreamSupport;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/**
 * The Doctor's stock (vault {@code Jobs/Doctor.md}, spec #368): water bottles, kelp, Potions of Healing and Potions of
 * Regeneration of any strength, up to the numbers of {@code civmod_jobs/doctor.json} times the Infirmary level, kept in the
 * collect inventory of the Infirmary and fetched through the Home Clerk ({@link ConsumableOrders}). Splash and lingering
 * potions and potions without a healing effect are never asked for and never taken.
 * <p>
 * The stock belongs to the Infirmary, so its Doctors share one order per kind: whoever works moves on the order that runs,
 * also when another Doctor of the Infirmary started it.
 */
final class DoctorSupply {

    /** The kinds of the stock. */
    private enum Kind {
        WATER_BOTTLES, KELP, HEALING_POTIONS, REGENERATION_POTIONS;

        boolean matches(ItemKey key) {
            return switch (this) {
                case WATER_BOTTLES -> key.equals(waterBottle());
                case KELP -> key.is(Items.KELP);
                case HEALING_POTIONS -> gives(key, MobEffects.INSTANT_HEALTH);
                // A potion with both effects counts once, as a Potion of Healing.
                case REGENERATION_POTIONS -> gives(key, MobEffects.REGENERATION) && !gives(key, MobEffects.INSTANT_HEALTH);
            };
        }

        /** What is asked for, vanilla's plain potion before its stronger and longer ones (the order of the registry). */
        List<ItemKey> preferred() {
            return switch (this) {
                case WATER_BOTTLES -> List.of(waterBottle());
                case KELP -> List.of(ItemKey.of(Items.KELP));
                case HEALING_POTIONS, REGENERATION_POTIONS -> BuiltInRegistries.POTION.listElements()
                        .map(potion -> ItemKey.of(PotionContents.createItemStack(Items.POTION, potion)))
                        .filter(this::matches).toList();
            };
        }

        int perLevel(DoctorNumbers.Stock stock) {
            return switch (this) {
                case WATER_BOTTLES -> stock.waterBottles();
                case KELP -> stock.kelp();
                case HEALING_POTIONS -> stock.healingPotions();
                case REGENERATION_POTIONS -> stock.regenerationPotions();
            };
        }
    }

    private DoctorSupply() {
    }

    /**
     * Fills up the supplies of the Doctor's Infirmary: takes over what was made for it, takes from the Home Clerk's store and
     * asks for the rest. A request for a kind whose stock is full ends.
     *
     * @param who the Doctor and its Job
     */
    static void fill(ConsumableOrders.Worker who) {
        Optional<BlockPos> home = ToolOrders.supplyClerk(who.site());
        BlockPos collect = who.site().collect();
        // An unloaded inventory reads as empty: nothing may be ordered for that.
        if (home.isEmpty() || !who.level().isLoaded(collect) || !who.level().isLoaded(home.get())) {
            return;
        }
        DoctorNumbers.Stock perLevel = JobBalancing.of(who.job().jobType()).doctor().orElse(DoctorNumbers.NONE).stockPerLevelOrDefault();
        Map<ItemKey, Integer> atHand = ClerkStorage.stock(who.level(), collect, true).counts();
        for (Kind kind : Kind.values()) {
            int missing = kind.perLevel(perLevel) * who.site().level() - count(atHand, kind::matches);
            Optional<ReservedFor> orderer = orderer(who.site(), kind::matches);
            if (missing <= 0) {
                orderer.ifPresent(found -> ToolOrders.cancel(who.level(), found.id(), kind::matches));
            } else {
                ConsumableOrders.fetch(who, orderer.orElse(ReservedFor.settler(who.settler().getUUID())), home.get(),
                        new ConsumableOrders.Wanted(kind::matches, kind.preferred(), missing));
            }
        }
    }

    /**
     * Uses up one dose of the stock: a water bottle and kelp. The empty glass bottle goes into the Doctor's buffer and from
     * there to the drop-off point.
     *
     * @param level the level
     * @param shell the Doctor's Settler Shell
     * @param site  its Infirmary
     * @return whether both were there
     */
    static boolean useDose(ServerLevel level, SettlerWork shell, JobBlockSite site) {
        Stock atHand = ClerkStorage.stock(level, site.collect(), true);
        ItemKey kelp = ItemKey.of(Items.KELP);
        if (atHand.count(waterBottle()) == 0 || atHand.count(kelp) == 0) {
            return false;
        }
        atHand.take(waterBottle(), 1);
        atHand.take(kelp, 1);
        shell.workplace(site.pos()).buffer().add(new ItemStack(Items.GLASS_BOTTLE));
        return true;
    }

    /** @return whether the thing is of one of the kinds the Doctor is supplied with */
    static boolean isSupply(ItemKey key) {
        return Arrays.stream(Kind.values()).anyMatch(kind -> kind.matches(key));
    }

    private static int count(Map<ItemKey, Integer> stock, Predicate<ItemKey> kind) {
        return stock.entrySet().stream().filter(entry -> kind.test(entry.getKey())).mapToInt(Map.Entry::getValue).sum();
    }

    /** The Doctor of the Infirmary a request or held stock of the kind is reserved for, if there is one. */
    private static Optional<ReservedFor> orderer(JobBlockSite site, Predicate<ItemKey> kind) {
        return site.block().assignees().stream()
                .filter(assignee -> assignee.job() == ModJobs.DOCTOR.get())
                .map(assignee -> ReservedFor.settler(assignee.id()))
                .filter(doctor -> waitsFor(site, doctor, kind))
                .findFirst();
    }

    /** Whether a request or held stock of the kind is reserved for the Doctor. */
    private static boolean waitsFor(JobBlockSite site, ReservedFor doctor, Predicate<ItemKey> kind) {
        boolean asked = site.settlement().requests().stream()
                .anyMatch(request -> request.reservedFor().filter(doctor::equals).isPresent() && kind.test(request.item()));
        return asked || Holds.heldFor(site.settlement(), doctor).values().stream().anyMatch(held -> held.keySet().stream().anyMatch(kind));
    }

    private static ItemKey waterBottle() {
        return ItemKey.of(PotionContents.createItemStack(Items.POTION, Potions.WATER));
    }

    /** Whether the thing is a drinkable potion with the effect. */
    private static boolean gives(ItemKey key, Holder<MobEffect> effect) {
        return key.item() == Items.POTION && StreamSupport
                .stream(key.toStack().getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects().spliterator(), false)
                .anyMatch(instance -> instance.is(effect));
    }
}
