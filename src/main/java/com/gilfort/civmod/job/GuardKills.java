package com.gilfort.civmod.job;

import java.util.Collection;
import java.util.Iterator;
import java.util.Optional;
import java.util.OptionalLong;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;

/**
 * What a Guard gets for a kill (vault {@code Jobs/Guard.md}, "Loot and delivery", "EXP"): the drops of the mob go into the
 * buffer of the Guard's job, up to the buffer's capacity, and the rest falls to the ground where the mob died; the Guard takes the
 * buffer to its drop-off point like every job ({@link GuardLoop}). The EXP follows the max health of the mob. A mob is the
 * Guard's kill when the Guard's damage ends it (a hit, an arrow, Thorns), or when it burns to death and vanilla credits the
 * Guard with it (Fire Aspect). Only mobs count: a player that dies by a Guard's Thorns keeps its things. A kill also gives XP
 * (vault {@code Systems/Settler XP.md}): the vanilla value of the mob unless {@link KillXpRules} sets another, earned through
 * {@link SettlerWork#earnXp}, so Mending weapons on the belt come first.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardKills {

    private GuardKills() {
    }

    @SubscribeEvent
    static void onDrops(LivingDropsEvent event) {
        killer(event.getEntity(), event.getSource()).ifPresent(guard -> GuardDuty.guardJob(guard)
                .ifPresent(job -> take(guard.getWork().buffer(job.jobBlock()), event.getDrops())));
    }

    /** Lowest priority: a death that something else called off pays nothing. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    static void onDeath(LivingDeathEvent event) {
        LivingEntity dead = event.getEntity();
        if (dead.level() instanceof ServerLevel level && dead instanceof Mob mob) {
            killer(dead, event.getSource()).ifPresent(guard -> GuardDuty.guardJob(guard).ifPresent(job -> {
                payExp(level, guard.getWork(), job, dead);
                guard.getWork().earnXp(level, job, killXp(level, mob, guard), ItemStack.EMPTY, OptionalLong.empty());
            }));
        }
    }

    /**
     * What a kill of this mob is worth in XP points: what a pack set for its type, else the vanilla reward of the mob (a
     * zombie 5, a baby zombie 12, a blaze 10). A mob that vanilla would not pay XP for, such as a baby animal, is worth none.
     *
     * @param level  the level
     * @param dead   the killed mob
     * @param killer the settler that killed it
     * @return the points, 0 or more
     */
    public static int killXp(ServerLevel level, Mob dead, Settler killer) {
        if (!dead.shouldDropExperience()) {
            return 0;
        }
        return KillXpRules.get().pointsFor(dead.getType()).orElseGet(() -> dead.getExperienceReward(level, killer));
    }

    private static Optional<Settler> killer(LivingEntity dead, DamageSource source) {
        // A burn has no attacker of its own: vanilla remembers who hurt the mob last.
        Entity by = source.is(DamageTypes.ON_FIRE) ? dead.getKillCredit() : source.getEntity();
        return dead instanceof Mob && by instanceof Settler settler ? Optional.of(settler) : Optional.empty();
    }

    /** The EXP of a kill: half the max health per level of the Guard Post, as the job file says. */
    private static void payExp(ServerLevel level, SettlerWork shell, SettlerJob job, LivingEntity dead) {
        int jobLevel = shell.jobBlockLevel(job);
        int exp = GuardCombat.killExp(dead.getMaxHealth(), jobLevel, JobBalancing.killExpPerHealth(job.jobType()));
        if (exp > 0) {
            shell.gainExp(level, job, exp, SettlementRules.skillCap(jobLevel));
        }
    }

    /**
     * Moves drops into a buffer as far as it has room; a stack that does not fit completely stays in the drops with what is left.
     *
     * @param buffer the Guard's job buffer
     * @param drops  the drops of a mob (what is taken is removed or shrunk)
     */
    public static void take(JobBuffer buffer, Collection<ItemEntity> drops) {
        for (Iterator<ItemEntity> each = drops.iterator(); each.hasNext();) {
            ItemEntity drop = each.next();
            ItemStack stack = drop.getItem();
            int fits = Math.min(stack.getCount(), JobBuffer.CAPACITY - buffer.count());
            if (fits <= 0) {
                continue;
            }
            buffer.add(stack.copyWithCount(fits));
            if (fits == stack.getCount()) {
                each.remove();
            } else {
                drop.setItem(stack.copyWithCount(stack.getCount() - fits));
            }
        }
    }
}
