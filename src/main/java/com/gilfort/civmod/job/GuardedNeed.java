package com.gilfort.civmod.job;

import java.util.List;

import com.gilfort.civmod.guard.GuardEffectRules;
import com.gilfort.civmod.guard.GuardEffectRules.GuardedRules;
import com.gilfort.civmod.registry.ModItems;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;

/**
 * The Guarded need of a tier (vault {@code Systems/Needs.md}, "Guards"): at least the tier's threshold of
 * {@link GuardEffectRules} at the settler's bed or work place. A settler of the Guard class does not have it.
 */
final class GuardedNeed implements Need {

    private final int tier;

    /**
     * @param tier the tier the need belongs to
     */
    GuardedNeed(int tier) {
        this.tier = tier;
    }

    @Override
    public int tier() {
        return tier;
    }

    @Override
    public Component name() {
        return Component.translatable("civmod.need.guarded");
    }

    @Override
    public Item icon() {
        return ModItems.GUARD_POST.get();
    }

    @Override
    public boolean waivedOnDuty() {
        return true;
    }

    @Override
    public Check check(Context context) {
        if (GuardDuty.holdsGuardJob(context.settler())) {
            return Check.onDuty();
        }
        GuardedRules rules = GuardEffectRules.get().guarded();
        Guarded guarded = context.guarded().get();
        Component detail = Component.translatable("civmod.need.guarded.detail", guarded.value(), rules.cap());
        return new Check(rules.met(guarded.value(), tier), detail, List.of(), guarded.tooltip());
    }
}
