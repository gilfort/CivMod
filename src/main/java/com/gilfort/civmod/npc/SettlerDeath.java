package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * What happens around the death of a settler (vault {@code Systems/Health.md} and {@code Jobs/Undertaker.md}): who hears of
 * it, and what is left. A settlement member leaves a {@link Corpse} that keeps its gear. For a homeless settler, a visitor
 * and every death in the void the gear drops and nothing is left. A mission death only tells the same players from here
 * ({@link Settler#perish}).
 */
public final class SettlerDeath {

    private SettlerDeath() {
    }

    /**
     * The settler died of damage or {@code /kill}: its bed, jobs and membership are freed, the players near it or inside its
     * border hear of it, and either a corpse takes its place or its belt, pockets and armor drop where it fell. A visitor of
     * the inn is no member, so nobody hears of it.
     *
     * @param level   the level
     * @param settler the settler that just died
     * @param source  what killed it
     */
    static void afterDeath(ServerLevel level, Settler settler, DamageSource source) {
        Optional<Settlement> settlement = SettlementData.get(level).settlement(settler.getSettlementId());
        if (settlement.isPresent() && !source.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            leaveCorpse(level, settler, settlement.get());
        } else {
            dieForGood(level, settler, settlement);
        }
    }

    private static void leaveCorpse(ServerLevel level, Settler settler, Settlement settlement) {
        // Before the release, which takes the settler off its bed: the death point is where it died.
        Vec3 spot = CorpseSpot.near(level, settler.position());
        Corpse corpse = Corpse.lay(level, spot, settler.getYRot(), FallenSettler.release(level, settler, settlement));
        BlockPos at = corpse.blockPosition();
        tell(level, settler, Optional.of(settlement),
                Component.translatable("civmod.settler.died.corpse", settler.getName(), at.getX(), at.getY(), at.getZ()));
        // The corpse takes the place of the death animation: the settler is removed now, the way the animation ends.
        settler.remove(Entity.RemovalReason.KILLED);
    }

    private static void dieForGood(ServerLevel level, Settler settler, Optional<Settlement> settlement) {
        Containers.dropContents(level, settler, settler.getInventory());
        settler.leaveSettlement(level);
        if (!settler.isVisitor()) {
            tell(level, settler, settlement, Component.translatable("civmod.settler.died", settler.getName()));
        }
    }

    /**
     * Tells every player near the settler or inside the border of its settlement that it died.
     *
     * @param level      the level
     * @param settler    the settler that died
     * @param settlement the settlement whose border counts; empty when the settler had none
     * @param message    the message
     */
    public static void tell(ServerLevel level, Settler settler, Optional<Settlement> settlement, Component message) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(settler) <= ThreatRules.DEATH_NEWS_RANGE_BLOCKS * ThreatRules.DEATH_NEWS_RANGE_BLOCKS
                    || settlement.filter(s -> JobAssignments.insideBorder(s, player.blockPosition())).isPresent()) {
                player.sendSystemMessage(message);
            }
        }
    }
}
