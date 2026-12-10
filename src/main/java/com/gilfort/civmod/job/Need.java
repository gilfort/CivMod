package com.gilfort.civmod.job;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * One need of a need tier (vault {@code Systems/Needs.md}): a check per settler. A new need implements this and is
 * listed in {@link Needs#ALL}; tiers, grace day, downgrade, climbing back, complaints and the Needs tab follow from
 * there. Needs whose system does not exist yet are simply not listed: they count as met and are not shown. A need that
 * asks for a different amount in every tier (Entertainment, Guarded) lists one {@link Need} per tier.
 * <p>
 * {@link #check} runs at wake-up, in the 5 s decision step of a settler that can climb and when a settler window opens:
 * it must stay cheap, without area scans.
 */
interface Need {

    /**
     * What a check can read.
     *
     * @param level     the level
     * @param day       the day of the check (simulated in catch-up)
     * @param settler   the settler
     * @param meals     the settler's meals
     * @param rest      the settler's rest: where it sleeps
     * @param foodPoint whether a food point has food for the settler now; a container lookup, ask it last
     * @param guarded   how guarded the settler is; worked out when first asked and then kept, so the tiers share it
     */
    record Context(ServerLevel level, long day, Settler settler, SettlerMeals meals, SettlerRest rest, BooleanSupplier foodPoint,
            Supplier<Guarded> guarded) {
    }

    /**
     * The result of a check: a data record with one component per drawn part of the need's row.
     *
     * @param met    whether the need is met
     * @param detail the detail text of its row in the Needs tab
     * @param requirement what the need asks for, a second detail line of the row; empty for none
     * @param icons  items shown with the detail, may be empty
     * @param tooltip the tooltip of its row in the Needs tab, empty for none
     */
    record Check(boolean met, Component detail, Component requirement, List<ItemStack> icons, Component tooltip) {

        /**
         * @param met    whether the need is met
         * @param detail the detail text of its row in the Needs tab
         * @param icons  items shown with the detail, may be empty
         */
        Check(boolean met, Component detail, List<ItemStack> icons) {
            this(met, detail, icons, Component.empty());
        }

        /**
         * @param met    whether the need is met
         * @param detail the detail text of its row in the Needs tab
         * @param icons  items shown with the detail, may be empty
         * @param tooltip the tooltip of its row in the Needs tab, empty for none
         */
        Check(boolean met, Component detail, List<ItemStack> icons, Component tooltip) {
            this(met, detail, Component.empty(), icons, tooltip);
        }

        /**
         * @param met    whether the need is met
         * @param detail the detail text of its row in the Needs tab
         */
        Check(boolean met, Component detail) {
            this(met, detail, List.of());
        }

        /**
         * @return the check of a need a settler of the Guard class does not have: met
         */
        static Check onDuty() {
            return new Check(true, Component.translatable("civmod.need.on_duty.detail"));
        }
    }

    /**
     * @return the tier the need belongs to (1–{@value NeedState#MAX_TIER})
     */
    int tier();

    /**
     * @return its name
     */
    Component name();

    /**
     * @return the item shown in the thought bubble while the need is missing
     */
    Item icon();

    /**
     * @param context what the check can read
     * @return the item shown in the thought bubble while the need is missing now; a need whose missing part varies (a clothing piece)
     *         names that part, the others show {@link #icon()}
     */
    default Item icon(Context context) {
        return icon();
    }

    /**
     * @return whether a settler of the Guard class does without this need: {@link Needs#check} answers {@link Check#onDuty()}
     *         for such a settler without asking {@link #check}, and the Needs tab shows one "On duty" row in place of all of them
     */
    default boolean waivedOnDuty() {
        return false;
    }

    /**
     * @param context what the check can read
     * @return whether the need is met now; callers ask {@link Needs#check}
     */
    Check check(Context context);
}
