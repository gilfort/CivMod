package com.gilfort.civmod.example;

import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.ServiceContext;
import com.gilfort.civmod.api.ServiceEffect;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

/**
 * The effect of the improvement Long Ringing: the Haste of the morning bell lasts 30 seconds longer per tier the Bell Ringer
 * has. It gives the longer Haste after the act's own, which the game keeps because it lasts longer.
 */
final class LongRingingHaste implements ServiceEffect {

    /** How long the Haste of the bell lasts without a tier, in ticks. */
    static final int DURATION_TICKS = 1200;

    private static final int TICKS_PER_TIER = 600;

    @Override
    public Targets targets() {
        return Targets.PLAYERS;
    }

    @Override
    public void apply(ServiceContext context) {
        int tier = CivModApi.improvementTier(context.performer(), CivModExample.BELL_RINGER.get(), CivModExample.LONG_RINGING.getId());
        if (tier == 0) {
            return;
        }
        for (ServerPlayer player : context.players()) {
            player.addEffect(new MobEffectInstance(MobEffects.HASTE, DURATION_TICKS + tier * TICKS_PER_TIER, 0));
        }
    }
}
