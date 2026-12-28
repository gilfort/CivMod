package com.gilfort.civmod.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.mojang.logging.LogUtils;

import org.slf4j.Logger;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

/**
 * What happens around the death of a settler (vault {@code Systems/Health.md} and {@code Jobs/Undertaker.md}): who hears of
 * it, and what is left. A settlement member leaves a {@link Corpse} that keeps its gear. For a homeless settler, a visitor
 * and every death in the void the gear drops and nothing is left. A mission death only tells the same players from here
 * ({@link Settler#perish}).
 */
public final class SettlerDeath {

    private static final Logger LOGGER = LogUtils.getLogger();
    /** The saved values of an entity that a revived settler does not keep; one left out loads as untouched. */
    private static final List<String> LOST_IN_DEATH = List.of("active_effects", "AbsorptionAmount", "Fire", "Air", "TicksFrozen",
            "HurtTime", "DeathTime", "invulnerable_time", "fall_distance", "Motion");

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
        // An Undertaker's own corpse must not hold the dead settler it carried: that one lies down where the Undertaker fell.
        settler.getWork().settlerGone(level);
        Optional<Settlement> settlement = SettlementData.get(level).settlement(settler.getSettlementId());
        if (settlement.isPresent() && !source.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            leaveCorpse(level, settler, settlement.get(), source);
        } else {
            dieForGood(level, settler, settlement);
        }
    }

    private static void leaveCorpse(ServerLevel level, Settler settler, Settlement settlement, DamageSource source) {
        // Before the release, which takes the settler off its bed: the death point is where it died.
        Vec3 spot = CorpseSpot.near(level, settler.position());
        Corpse corpse = Corpse.lay(level, spot, settler.getYRot(), release(level, settler, settlement, source));
        BlockPos at = corpse.blockPosition();
        tell(level, settler, Optional.of(settlement),
                Component.translatable("civmod.settler.died.corpse", settler.getName(), at.getX(), at.getY(), at.getZ()));
        // The corpse takes the place of the death animation: the settler is removed now, the way the animation ends.
        settler.remove(Entity.RemovalReason.KILLED);
    }

    /**
     * Releases a dead member from its settlement as every death does and keeps what a revival needs. The gear stays with
     * the settler; the buffers of its jobs are handled as when a job is taken away.
     */
    private static FallenSettler release(ServerLevel level, Settler settler, Settlement settlement, DamageSource source) {
        // Read before the release, which forgets them.
        List<FallenSettler.OldJob> jobs = settler.getJobs().stream()
                .map(job -> new FallenSettler.OldJob(job, JobBlockSite.blockAt(level, job.jobBlock())
                        .flatMap(block -> block.workerLimit(job.jobType(), settler.getUUID()))))
                .toList();
        Optional<BlockPos> bed = settlement.bedOf(settler.getUUID());
        // The release runs on empty hands and pockets, so nothing in it can use or move the gear.
        SimpleContainer inventory = settler.getInventory();
        List<ItemStack> gear = new ArrayList<>(inventory.getItems());
        inventory.clearContent();
        settler.leaveSettlement(level);
        for (int slot = 0; slot < gear.size(); slot++) {
            inventory.setItem(slot, gear.get(slot));
        }
        return new FallenSettler(saveForRevival(level, settler), settlement.id(), jobs, bed, DayClock.day(level),
                FallenSettler.Look.of(settler), Optional.of(source.getLocalizedDeathMessage(settler)));
    }

    /**
     * The settler as a revival loads it: alive with little health, without status effects, fire, cold or lack of air, and with
     * no missed time to catch up. The saved values are changed rather than the settler, which still goes through its death.
     */
    private static CompoundTag saveForRevival(ServerLevel level, Settler settler) {
        // What effects did to the attributes is saved apart from them, so it comes off before the save. The effects stay on
        // the settler: its removal runs what some of them do at a death.
        settler.getActiveEffects()
                .forEach(effect -> effect.getEffect().value().removeAttributeModifiers(settler.getAttributes()));
        CompoundTag saved = save(level, settler);
        LOST_IN_DEATH.forEach(saved::remove);
        saved.putFloat("Health", ThreatRules.REVIVED_HEALTH);
        // With the clock of this save, the first tick after the revival would simulate the time the settler was dead.
        saved.getCompound("buffers").ifPresent(work -> work.remove("catch_up"));
        // And its luxury items do not run out while it is dead.
        saved.getCompound("luxury").ifPresent(luxury -> luxury.remove(Luxury.AGED));
        return saved;
    }

    private static CompoundTag save(ServerLevel level, Settler settler) {
        try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(settler.problemPath(), LOGGER)) {
            TagValueOutput output = TagValueOutput.createWithContext(reporter, level.registryAccess());
            settler.saveWithoutId(output);
            return output.buildResult();
        }
    }

    private static void dieForGood(ServerLevel level, Settler settler, Optional<Settlement> settlement) {
        Containers.dropContents(level, settler, settler.getInventory());
        settler.leaveSettlement(level);
        if (!settler.isVisitor()) {
            tell(level, settler, settlement, Component.translatable("civmod.settler.died", settler.getName()));
        }
    }

    /**
     * Tells every player near a dead settler or inside the border of its settlement the news about it: its death, its
     * revival or the end of its window.
     *
     * @param level        the level
     * @param deadOrCorpse the dead settler, or its corpse
     * @param settlement   the settlement whose border counts; empty when the settler had none
     * @param message      the message
     */
    public static void tell(ServerLevel level, Entity deadOrCorpse, Optional<Settlement> settlement, Component message) {
        tell(level, deadOrCorpse.position(), settlement, message);
    }

    /**
     * Tells the news about a dead settler who lies where no entity is, such as in a grave.
     *
     * @param level      the level
     * @param at         where the dead settler lies
     * @param settlement the settlement whose border counts; empty when the settler had none
     * @param message    the message
     */
    public static void tell(ServerLevel level, Vec3 at, Optional<Settlement> settlement, Component message) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(at) <= ThreatRules.DEATH_NEWS_RANGE_BLOCKS * ThreatRules.DEATH_NEWS_RANGE_BLOCKS
                    || settlement.filter(s -> JobAssignments.insideBorder(s, player.blockPosition())).isPresent()) {
                player.sendSystemMessage(message);
            }
        }
    }
}
