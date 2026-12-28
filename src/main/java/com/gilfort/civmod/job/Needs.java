package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Stream;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.food.FoodVariety.Diet;
import com.gilfort.civmod.guard.GuardEffectRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** The needs that exist so far: add a new {@link Need} to {@link #ALL}. */
final class Needs {

    /** The food need: met while the settler is not in the hunger state. */
    static final Need FOOD = new Need() {
        @Override
        public int tier() {
            return 1;
        }

        @Override
        public Component name() {
            return Component.translatable("civmod.need.food");
        }

        @Override
        public Item icon() {
            return Items.BREAD;
        }

        @Override
        public Check check(Context context) {
            return context.meals().hungerState(context.foodPoint()).map(state -> new Check(false, state))
                    .orElseGet(() -> new Check(true, Component.translatable("civmod.need.food.met")));
        }
    };

    /** The fire need: a hearth within reach of the place the settler sleeps at. */
    static final Need FIRE = new Need() {
        @Override
        public int tier() {
            return 1;
        }

        @Override
        public Component name() {
            return Component.translatable("civmod.need.fire");
        }

        @Override
        public Item icon() {
            return Items.CAMPFIRE;
        }

        @Override
        public Check check(Context context) {
            OptionalInt distance = context.rest().hearthDistance(context.level());
            if (distance.isEmpty()) {
                return new Check(false, Component.translatable("civmod.need.fire.none"));
            }
            int range = CivModConfig.HEARTH_RANGE.get();
            return distance.getAsInt() <= range
                    ? new Check(true, Component.translatable("civmod.need.fire.near", distance.getAsInt()))
                    : new Check(false, Component.translatable("civmod.need.fire.far", distance.getAsInt(), range));
        }
    };

    /** The bed need: the settler sleeps in its own real bed, not on straw at the camp. */
    static final Need BED = new Need() {
        @Override
        public int tier() {
            return 2;
        }

        @Override
        public Component name() {
            return Component.translatable("civmod.need.bed");
        }

        @Override
        public Item icon() {
            return Blocks.BED.pick(DyeColor.RED).asItem();
        }

        @Override
        public Check check(Context context) {
            return context.rest().sleepsInOwnBed(context.level())
                    ? new Check(true, Component.translatable("civmod.need.bed.own"))
                    : new Check(false, Component.translatable("civmod.need.bed.straw"));
        }
    };

    /** The Entertainment need of a tier: at least the tier's threshold of {@link EntertainmentRules}. */
    private static final class EntertainmentNeed implements Need {

        private final int tier;

        EntertainmentNeed(int tier) {
            this.tier = tier;
        }

        @Override
        public int tier() {
            return tier;
        }

        @Override
        public Component name() {
            return Component.translatable("civmod.need.entertainment");
        }

        @Override
        public Item icon() {
            return Items.JUKEBOX;
        }

        @Override
        public boolean waivedOnDuty() {
            // A Guard is on duty in the evening and never reaches the Tavern (vault Jobs/Guard.md).
            return true;
        }

        @Override
        public Check check(Context context) {
            Entertainment entertainment = context.settler().getWork().entertainment();
            EntertainmentRules rules = EntertainmentRules.get();
            Component detail = Component.translatable("civmod.need.entertainment.detail", Entertainment.format(entertainment.value()), Entertainment.format(EntertainmentRules.MAX));
            Component requirement = Component.translatable("civmod.need.entertainment.requirement", Entertainment.format(rules.threshold(tier)));
            // The marks are written with the calendar day (it changes at 06:00), not with the settler's own day, which a Clerk or
            // Tavern Host starts at its early waking time.
            long today = DayClock.day(context.level());
            int control = context.settler().getWork().control().pointsOn(today);
            Component tooltip = Component.translatable("civmod.need.entertainment.tooltip", Entertainment.format(entertainment.pointsOn(today)),
                    Entertainment.format(entertainment.talk().pointsOn(today)), Entertainment.format(entertainment.drinks().pointsOn(today)),
                    Entertainment.format(rules.speedBonus(entertainment.value()) * 100.0))
                    .append("\n").append(Component.translatable("civmod.need.entertainment.tooltip.control", control,
                            Entertainment.format(GuardEffectRules.get().control().speedShare(control) * 100.0)));
            return new Check(rules.met(entertainment.value(), tier), detail, requirement, List.of(), tooltip);
        }
    }

    /** The Entertainment need of tier 2. */
    private static final Need ENTERTAINMENT_2 = new EntertainmentNeed(2);

    /** The Entertainment need of tier 3. */
    private static final Need ENTERTAINMENT_3 = new EntertainmentNeed(3);

    /** The tier the "On duty" row is listed under: the lowest tier of a need it stands for. */
    private static final int ON_DUTY_TIER = 2;

    /** The one row of the Needs tab in place of the needs a settler of the Guard class does without; not a need of its own. */
    private static final Need ON_DUTY = new Need() {
        @Override
        public int tier() {
            return ON_DUTY_TIER;
        }

        @Override
        public Component name() {
            return Component.translatable("civmod.need.on_duty");
        }

        @Override
        public Item icon() {
            return Items.IRON_SWORD;
        }

        @Override
        public Check check(Context context) {
            return Check.onDuty();
        }
    };

    /** Every need, in the order of its rows in the Needs tab. */
    static final List<Need> ALL = List.of(FOOD, FIRE, BED, new FoodVarietyNeed(Diet.THREE_FOODS_TIER), new FoodVarietyNeed(Diet.FIVE_FOODS_TIER),
            new FoodVarietyNeed(Diet.TEN_FOODS_TIER), new FavouriteMealNeed(),
            ENTERTAINMENT_2, ENTERTAINMENT_3, new GuardedNeed(2), new GuardedNeed(3), new GuardedNeed(4), new GuardedNeed(5),
            new ClothingNeed(2), new ClothingNeed(3), new ClothingNeed(4), new ClothingNeed(5), new LuxuryNeed(3), new LuxuryNeed(4),
            new LuxuryNeed(5));

    private Needs() {
    }

    /**
     * @param settler a settler
     * @return the needs with a row in its Needs tab: a settler of the Guard class shows one "On duty" row in place of those
     *         it does without
     */
    static List<Need> rowsFor(Settler settler) {
        if (settler.isChild()) {
            // A child is of tier 1 and stays there: food and a hearth fire are all it ever needs.
            return ALL.stream().filter(need -> need.tier() == 1).toList();
        }
        if (!GuardDuty.holdsGuardJob(settler)) {
            return ALL;
        }
        return Stream.concat(ALL.stream().filter(need -> !need.waivedOnDuty()), Stream.of(ON_DUTY)).toList();
    }

    /**
     * The way to check a need: a settler of the Guard class is not asked about a need it does without.
     *
     * @param need    a need
     * @param context what the check can read
     * @return the result for the settler of the context
     */
    static Need.Check check(Need need, Need.Context context) {
        return need.waivedOnDuty() && GuardDuty.holdsGuardJob(context.settler()) ? Need.Check.onDuty() : need.check(context);
    }

    /**
     * @param context what the checks can read
     * @return the unmet need of the lowest tier, if any
     */
    static Optional<Need> firstUnmet(Need.Context context) {
        return ALL.stream().sorted(Comparator.comparingInt(Need::tier)).filter(need -> !check(need, context).met()).findFirst();
    }

    /**
     * @param unmet the unmet need of the lowest tier, if any
     * @return the highest tier whose needs and those of every lower tier are met (0: not even tier 1)
     */
    static int highestMet(Optional<Need> unmet) {
        return unmet.map(need -> need.tier() - 1).orElse(NeedState.MAX_TIER);
    }
}
