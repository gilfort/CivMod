package com.gilfort.civmod.clothing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.job.ArmorOrCloth;
import com.gilfort.civmod.job.ClothingOrders;
import com.gilfort.civmod.job.GuardArmor;
import com.gilfort.civmod.job.GuardDuty;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.ToolPreference;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * What a settler wears (vault {@code Systems/Needs.md}, decisions of 2026-11-21): the four armour slots of its inventory read as
 * clothing, putting pieces on, the daily wear and the questions the clothing need and the supply ask ({@link #pieces},
 * {@link #wants}). The pieces sit in the settler's inventory ({@link Settler#ARMOR_START}), so a piece that wears out or goes back
 * to the collect inventory is changed in one place. What counts as clothing is the settler's {@link Outfit}: cloth, armor while it
 * holds a Guard job, or either of the two while it holds the Netherminer job or a Mission Job.
 * <p>
 * Wear is one step per day: {@link #step} applies it at the first check of a day, in live play and in catch-up alike. Armor does
 * not wear by the day.
 */
public final class SettlerClothing {

    /** Marks "no day". */
    private static final long NO_DAY = Long.MIN_VALUE;

    /** How one slot stands for a tier. */
    public enum State {
        /** A piece of the needed rank or a higher one is worn and in good shape. */
        MET,
        /** A piece of the needed rank or higher is worn but below {@value ClothingRules#WORN_OUT_PERCENT} %: it still counts. */
        WORN_OUT,
        /** The slot is empty or holds a piece that is not clothing of the needed rank. */
        MISSING
    }

    /**
     * One slot as the need sees it.
     *
     * @param slot  the slot
     * @param stack what is worn there (live, empty for none)
     * @param state how the slot stands
     */
    public record Piece(EquipmentSlot slot, ItemStack stack, State state) {
    }

    /**
     * A piece the settler wants, to ask for it.
     *
     * @param slot      the slot
     * @param minRank   the lowest rank the replacement may have: the rank the tier needs, or that of the worn-out piece if higher
     * @param maxRank   the highest rank the settler puts on at its tier ({@link Outfit#maxRank})
     * @param mark      {@link EnchantMark#NONE} for a plain piece; for a tier that asks for enchanted armor, the mark of the need tier
     * @param outfit    the outfit the piece and its ranks belong to
     * @param otherwise empty if the piece is asked for in any case; else it is only asked for while the settlement can supply it
     */
    public record Want(EquipmentSlot slot, int minRank, int maxRank, EnchantMark mark, Outfit outfit, Optional<Otherwise> otherwise) {

        private Want of(Outfit other) {
            return new Want(slot, minRank, maxRank, mark, other, Optional.empty());
        }

        private Want ifAvailable(@Nullable Want instead) {
            return new Want(slot, minRank, maxRank, mark, outfit, Optional.of(new Otherwise(Optional.ofNullable(instead))));
        }
    }

    /**
     * What is asked for when the settlement cannot supply a {@link Want}.
     *
     * @param want the piece to ask for instead, empty for nothing
     */
    public record Otherwise(Optional<Want> want) {
    }

    /**
     * The days wear is counted by, saved with the settler.
     *
     * @param checkedDay  the day wear was last applied up to, {@link #NO_DAY} before the first check
     * @param missionFrom the first day of the last mission, {@link #NO_DAY} for none
     * @param missionTo   the last day of the last mission
     */
    private record WearDays(long checkedDay, long missionFrom, long missionTo) {

        static final WearDays START = new WearDays(NO_DAY, NO_DAY, NO_DAY);

        static final Codec<WearDays> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.LONG.optionalFieldOf("checked_day", NO_DAY).forGetter(WearDays::checkedDay),
                Codec.LONG.optionalFieldOf("mission_from", NO_DAY).forGetter(WearDays::missionFrom),
                Codec.LONG.optionalFieldOf("mission_to", NO_DAY).forGetter(WearDays::missionTo)
        ).apply(instance, WearDays::new));

        /**
         * @param day the day wear is applied up to
         * @return these days with the check day moved to {@code day}
         */
        WearDays checkedOn(long day) {
            return new WearDays(day, missionFrom, missionTo);
        }

        /**
         * @param first the first day
         * @param last  the last day
         * @return how many days of {@code first..last} the last mission covers
         */
        long missionDaysIn(long first, long last) {
            if (missionFrom == NO_DAY) {
                return 0;
            }
            return Math.max(0, Math.min(missionTo, last) - Math.max(missionFrom, first) + 1);
        }
    }

    private final Settler settler;
    private WearDays days = WearDays.START;
    /** The game time the collect inventory may be searched again (not saved). */
    private long searchAfter = Long.MIN_VALUE;

    /**
     * @param settler the settler that wears the clothing
     */
    public SettlerClothing(Settler settler) {
        this.settler = settler;
    }

    /**
     * @return what counts as the settler's clothing: armor while it holds a Guard job, armor or cloth while it holds the
     *         Netherminer job or a Mission Job, cloth otherwise
     */
    public Outfit outfit() {
        if (GuardDuty.holdsGuardJob(settler)) {
            return GuardArmor.OUTFIT;
        }
        return ArmorOrCloth.isFor(settler) ? ArmorOrCloth.OUTFIT : ClothOutfit.INSTANCE;
    }

    /**
     * @param slot a slot
     * @return what the settler wears there, empty for none
     */
    public ItemStack worn(EquipmentSlot slot) {
        return settler.getInventory().getItem(inventoryIndex(slot));
    }

    private void put(EquipmentSlot slot, ItemStack stack) {
        settler.getInventory().setItem(inventoryIndex(slot), stack);
    }

    /** The inventory index of a clothing slot. */
    private static int inventoryIndex(EquipmentSlot slot) {
        return Settler.ARMOR_START + ClothingRules.SLOTS.indexOf(slot);
    }

    /** Puts a piece on; what the settler asked for in that slot ends with it, unless the piece is of a lower rank than asked. */
    private void putOn(EquipmentSlot slot, ItemStack stack) {
        put(slot, stack);
        if (settler.level() instanceof ServerLevel level) {
            ClothingOrders.settled(level, settler, slot, outfit().rank(stack));
        }
    }

    /**
     * Server: puts what the settler wears on its body and lets its offhand show what its offhand slot holds. The entity's own
     * equipment slots are what vanilla sends to every player that tracks the settler and what the layers of the renderer read, so
     * no packet of our own is needed. They are also where vanilla looks for armor points and enchantments, so the body of every
     * race takes the very stacks of the inventory: whatever vanilla does to a worn piece (the wear of Thorns) happens to the one
     * the settler owns. Only Human settlers show their clothes ({@link Settler#showsClothes}); another race wears them unseen
     * until it gets a look of its own. The offhand holds a copy and shows for every race, as the main hand does. Called when the
     * inventory changes, when the race changes and after loading; it changes nothing for a slot that is up to date.
     */
    public void showWorn() {
        if (settler.level().isClientSide()) {
            return;
        }
        settler.setShowsClothes(Races.HUMAN.equals(settler.getRace()));
        for (EquipmentSlot slot : ClothingRules.SLOTS) {
            ItemStack worn = worn(slot);
            if (settler.getItemBySlot(slot) != worn) {
                settler.setItemSlot(slot, worn);
            }
        }
        ItemStack offhand = settler.getInventory().getItem(Settler.OFFHAND).copy();
        // Vanilla uses up a totem held in a hand. This is a copy for the look, so the totem in the inventory would stay.
        if (offhand.has(DataComponents.DEATH_PROTECTION)) {
            offhand.remove(DataComponents.DEATH_PROTECTION);
        }
        if (!ItemStack.matches(settler.getOffhandItem(), offhand)) {
            settler.setItemSlot(EquipmentSlot.OFFHAND, offhand);
        }
    }

    /**
     * @param tier a need tier
     * @return the four slots as that tier's need sees them, in the order of {@link ClothingRules#SLOTS}
     */
    public List<Piece> pieces(int tier) {
        return pieces(outfit(), tier);
    }

    private List<Piece> pieces(Outfit outfit, int tier) {
        List<Piece> pieces = new ArrayList<>(ClothingRules.SLOTS.size());
        for (EquipmentSlot slot : ClothingRules.SLOTS) {
            ItemStack stack = worn(slot);
            State state = !outfit.meets(stack, tier) ? State.MISSING : ClothingRules.isWornOut(stack) ? State.WORN_OUT : State.MET;
            pieces.add(new Piece(slot, stack, state));
        }
        return pieces;
    }

    /**
     * @param tier a need tier
     * @return whether every slot holds a piece of that tier's rank or a higher one; a worn-out piece counts
     */
    public boolean meets(int tier) {
        return pieces(tier).stream().noneMatch(piece -> piece.state() == State.MISSING);
    }

    /**
     * The pieces to ask for: one per slot that is empty or holds too low a rank, and one per worn-out piece, whose replacement must
     * be of the same or a higher rank. Nothing at tier 1. Where armor or cloth will do, armor is wanted over cloth while the
     * settlement can supply it, and cloth in its place for a slot that holds neither.
     *
     * @param tier a need tier
     * @return what the settler wants for that tier, in the order of {@link ClothingRules#SLOTS}
     */
    public List<Want> wants(int tier) {
        Outfit outfit = outfit();
        return outfit == ArmorOrCloth.OUTFIT ? armorOrClothWants(tier) : wants(outfit, tier);
    }

    private List<Want> armorOrClothWants(int tier) {
        Map<EquipmentSlot, Want> cloth = new LinkedHashMap<>();
        for (Want want : wants(ArmorOrCloth.OUTFIT, tier)) {
            if (!GuardArmor.isArmor(worn(want.slot()))) {
                cloth.put(want.slot(), want.of(ClothOutfit.INSTANCE));
            }
        }
        List<Want> wants = new ArrayList<>();
        for (Want armor : wants(GuardArmor.OUTFIT, tier)) {
            Want instead = cloth.remove(armor.slot());
            // Armor that is worn is replaced by armor, as for a Guard.
            wants.add(GuardArmor.isArmor(worn(armor.slot())) ? armor : armor.ifAvailable(instead));
        }
        wants.addAll(cloth.values());
        return wants;
    }

    private List<Want> wants(Outfit outfit, int tier) {
        int required = outfit.requiredRank(tier);
        EnchantMark mark = outfit.enchantMark(tier);
        if (required == Outfit.NO_RANK) {
            return List.of();
        }
        List<Want> wants = new ArrayList<>();
        for (Piece piece : pieces(outfit, tier)) {
            switch (piece.state()) {
                case MISSING -> wants.add(new Want(piece.slot(), required, outfit.maxRank(tier), mark, outfit, Optional.empty()));
                case WORN_OUT -> wants.add(new Want(piece.slot(), Math.max(required, outfit.rank(piece.stack())), outfit.maxRank(tier), mark,
                        outfit, Optional.empty()));
                case MET -> { }
            }
        }
        return wants;
    }

    /**
     * @param piece a stack
     * @return whether it is a piece of the settler's outfit that {@link #equip} puts on
     */
    public boolean accepts(ItemStack piece) {
        return slotFor(piece).isPresent();
    }

    private Optional<EquipmentSlot> slotFor(ItemStack piece) {
        return ClothingRules.slotOf(piece).filter(found -> outfit().isPart(piece));
    }

    /**
     * Puts a piece on by hand (a player's right-click): it goes into its slot whatever is worn there.
     *
     * @param piece the piece to put on (it is copied)
     * @return the piece that was worn there, empty for none; no value if the stack is not a piece of clothing
     */
    public Optional<ItemStack> equip(ItemStack piece) {
        Optional<EquipmentSlot> slot = slotFor(piece);
        if (slot.isEmpty()) {
            return Optional.empty();
        }
        ItemStack old = worn(slot.get());
        putOn(slot.get(), piece.copy());
        return Optional.of(old);
    }

    /**
     * Puts on the best fitting piece of the stock for every slot where one may replace the worn piece
     * ({@link Outfit#replaces}). A Guard whose Home Clerk is set to "smallest" ({@link ToolPreference}) puts on the lowest rank
     * that fits, and only where the worn piece does not fit or is worn out. A replaced piece goes into the stock; when it does not fit there, nothing changes for that slot.
     *
     * @param stock what the settler reaches at its collect inventory
     * @param tier  the settler's tier
     * @return whether it put anything on
     */
    public boolean dress(Stock stock, int tier) {
        Outfit outfit = outfit();
        ToolPreference preference = outfit != ClothOutfit.INSTANCE && settler.level() instanceof ServerLevel level
                ? ClothingOrders.preference(level, settler) : ToolPreference.BEST;
        boolean dressed = false;
        for (EquipmentSlot slot : ClothingRules.SLOTS) {
            dressed |= dress(stock, slot, tier, outfit, preference);
        }
        return dressed;
    }

    private boolean dress(Stock stock, EquipmentSlot slot, int tier, Outfit outfit, ToolPreference preference) {
        ItemStack old = worn(slot);
        // Cloth that meets the need still gives way to armor.
        boolean clothBelowArmor = outfit == ArmorOrCloth.OUTFIT && !GuardArmor.isArmor(old);
        if (preference == ToolPreference.SMALLEST && !clothBelowArmor && outfit.meets(old, tier) && !ClothingRules.isWornOut(old)) {
            return false;
        }
        List<ItemStack> contents = stock.contents();
        int best = -1;
        for (int i = 0; i < contents.size(); i++) {
            ItemStack candidate = contents.get(i);
            if (!candidate.isEmpty() && ClothingRules.slotOf(candidate).filter(slot::equals).isPresent() && outfit.replaces(candidate, old, tier)
                    && (best < 0 || better(outfit, preference, candidate, contents.get(best)))) {
                best = i;
            }
        }
        if (best < 0) {
            return false;
        }
        ItemStack taken = stock.takeOne(best);
        if (taken.isEmpty()) {
            return false;
        }
        if (!old.isEmpty() && !stock.insert(old.copy()).isEmpty()) {
            // The collect inventory has no room for the old piece: keep everything as it was.
            stock.insert(taken);
            return false;
        }
        putOn(slot, taken);
        return true;
    }

    /** Armor before cloth, then the higher rank (the lower one with "smallest"), then the one with more durability left. */
    private static boolean better(Outfit outfit, ToolPreference preference, ItemStack candidate, ItemStack other) {
        int byKind = Boolean.compare(GuardArmor.isArmor(candidate), GuardArmor.isArmor(other));
        if (byKind != 0) {
            return byKind > 0;
        }
        int byRank = Integer.compare(outfit.rank(candidate), outfit.rank(other)) * (preference == ToolPreference.SMALLEST ? -1 : 1);
        return byRank != 0 ? byRank > 0 : ClothingRules.durability(candidate) > ClothingRules.durability(other);
    }

    /**
     * The clothing step of the need check, in live play and in catch-up: wear of the days that passed, then putting on what the
     * collect inventories of the settler's Jobs hold (at most once an hour, and only while the settler wants something). When they
     * hold nothing to put on, the settler asks for the pieces it wants ({@link ClothingOrders}) and puts on what that brings into
     * its collect inventory at once.
     *
     * @param level   the level
     * @param day     the day of the check
     * @param dayTime the day time of the check
     * @param tier    the settler's need tier
     */
    public void step(ServerLevel level, long day, long dayTime, int tier) {
        wearDays(day);
        long time = day * DayClock.DAY_TICKS + dayTime;
        List<Want> wants = time < searchAfter ? List.of() : wants(tier);
        if (wants.isEmpty()) {
            return;
        }
        boolean dressed = dressFromCollectInventories(level, dayTime, tier);
        if (!dressed && ClothingOrders.supply(level, settler, wants)) {
            dressed = dressFromCollectInventories(level, dayTime, tier);
        }
        if (!dressed) {
            // Nothing found: the next search waits an hour. A search that found something runs again at the next check.
            searchAfter = time + DayClock.HOUR_TICKS;
        }
    }

    private boolean dressFromCollectInventories(ServerLevel level, long dayTime, int tier) {
        boolean dressed = false;
        for (BlockPos collect : collectInventories(level)) {
            dressed |= dress(ClerkStorage.stock(level, collect, dayTime, true), tier);
        }
        return dressed;
    }

    private List<BlockPos> collectInventories(ServerLevel level) {
        List<BlockPos> positions = new ArrayList<>();
        for (SettlerJob job : settler.getJobs()) {
            JobBlockSite.at(level, job.jobBlock()).map(JobBlockSite::collect).filter(pos -> !positions.contains(pos)).ifPresent(positions::add);
        }
        return positions;
    }

    /**
     * Wear for the days since the last check, one step per day: the worn pieces lose their share of the durability, a piece that
     * reaches 0 is gone. The first check of a settler only sets the day.
     *
     * @param day the day of the check
     */
    private void wearDays(long day) {
        if (days.checkedDay() == NO_DAY) {
            days = days.checkedOn(day);
            return;
        }
        if (day <= days.checkedDay()) {
            return;
        }
        long passed = day - days.checkedDay();
        long missionDays = days.missionDaysIn(days.checkedDay(), day - 1);
        wear(passed - missionDays, missionDays);
        days = days.checkedOn(day);
    }

    private void wear(long ordinaryDays, long missionDays) {
        boolean damaged = false;
        Outfit outfit = outfit();
        for (EquipmentSlot slot : ClothingRules.SLOTS) {
            ItemStack piece = worn(slot);
            if (piece.isEmpty() || !piece.isDamageableItem() || !outfit.wearsOut(piece)) {
                continue;
            }
            long damage = ordinaryDays * damagePerDay(piece, CivModConfig.CLOTHING_WEAR_PERCENT.get())
                    + missionDays * damagePerDay(piece, CivModConfig.CLOTHING_MISSION_WEAR_PERCENT.get());
            long total = piece.getDamageValue() + damage;
            if (total >= piece.getMaxDamage()) {
                put(slot, ItemStack.EMPTY);
            } else {
                piece.setDamageValue((int) total);
                damaged = true;
            }
        }
        if (damaged) {
            // The pieces changed in place: tell the inventory, as for any change of a container.
            settler.getInventory().setChanged();
        }
    }

    /** One day's wear in durability points: the share of the maximum, rounded, at least 1 while the share is above 0. */
    private static long damagePerDay(ItemStack piece, double percent) {
        return percent <= 0.0 ? 0 : Math.max(1L, Math.round(piece.getMaxDamage() * percent / 100.0));
    }

    /**
     * Records the days of a mission the settler leaves for: they wear at the mission rate.
     *
     * @param firstDay the day it leaves
     * @param lastDay  the day of its return
     */
    public void onMission(long firstDay, long lastDay) {
        days = new WearDays(days.checkedDay(), firstDay, lastDay);
    }

    /**
     * @param output the settler's save output
     */
    public void save(ValueOutput output) {
        output.store("clothing", WearDays.CODEC, days);
    }

    /**
     * @param input the settler's save input
     */
    public void load(ValueInput input) {
        days = input.read("clothing", WearDays.CODEC).orElse(WearDays.START);
    }
}
