package com.gilfort.civmod.job;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlocksAttacks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;

/**
 * The shield of a Guard Job that blocks ({@link GuardSpecializationProfile#blockChance}, vault {@code Jobs/Knight.md}). A hit
 * from the front is stopped with that chance: no damage, the vanilla block sound, wear on the shield as a player's would take,
 * and the shield raised for a moment. Where a hit counts as from the front and which damage passes a shield is read from the
 * shield itself. A settler's raised shield blocks nothing by itself, and an axe does not disable it.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
final class ShieldBlock {

    /** How long the shield stays up after a block. */
    private static final int RAISED_TICKS = SharedConstants.TICKS_PER_SECOND / 2;

    private ShieldBlock() {
    }

    @SubscribeEvent
    static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity() instanceof Settler settler) || !(settler.level() instanceof ServerLevel level)) {
            return;
        }
        ItemStack shield = settler.getInventory().getItem(Settler.OFFHAND);
        BlocksAttacks blocking = shield.get(DataComponents.BLOCKS_ATTACKS);
        if (blocking == null || !stops(settler, blocking, event.getSource(), event.getAmount())
                || level.getRandom().nextDouble() >= chance(settler)) {
            return;
        }
        event.setCanceled(true);
        blocking.onBlocked(level, settler);
        wear(settler, shield, blocking.itemDamage().apply(event.getAmount()));
        settler.startUsingItem(InteractionHand.OFF_HAND);
        remember(settler, event.getSource());
    }

    /** The raise is a short use of the shield; vanilla lowers it when the time is up. */
    @SubscribeEvent
    static void onRaise(LivingEntityUseItemEvent.Start event) {
        if (event.getEntity() instanceof Settler && event.getItem().has(DataComponents.BLOCKS_ATTACKS)) {
            event.setDuration(RAISED_TICKS);
        }
    }

    /** Vanilla would stop every hit from the front while the shield is up; only the roll above blocks for a settler. */
    @SubscribeEvent
    static void onVanillaBlock(LivingShieldBlockEvent event) {
        if (event.getEntity() instanceof Settler) {
            event.setBlocked(false);
        }
    }

    private static double chance(Settler settler) {
        return settler.getJobs().stream().filter(job -> job.jobType().category() == JobCategory.GUARD).findFirst()
                .map(job -> GuardSpecializationProfile.of(job).blockChance(settler.getWork().effectiveLevel(job)))
                .orElse(0.0);
    }

    /** Whether a raised shield would stop the hit, by the rules of vanilla's item blocking. */
    private static boolean stops(Settler settler, BlocksAttacks blocking, DamageSource source, float damage) {
        Vec3 from = source.getSourcePosition();
        boolean passes = from == null || blocking.bypassedBy().filter(types -> types.contains(source.typeHolder())).isPresent()
                || source.getDirectEntity() instanceof AbstractArrow arrow && arrow.getPierceLevel() > 0;
        if (passes) {
            return false;
        }
        Vec3 toSource = from.subtract(settler.position()).multiply(1.0, 0.0, 1.0).normalize();
        double angle = Math.acos(toSource.dot(Entity.calculateViewVector(0.0F, settler.getYHeadRot())));
        return blocking.resolveBlockedDamage(source, damage, angle) > 0.0F;
    }

    /** The shield is the stack of the inventory; the body only shows a copy of it. */
    private static void wear(Settler settler, ItemStack shield, int durability) {
        if (durability > 0) {
            shield.hurtAndBreak(durability, settler, EquipmentSlot.OFFHAND);
            settler.getInventory().setChanged();
        }
    }

    /** What a hit that lands leaves behind and a blocked one has to as well: who attacked, and the end of a chat. */
    private static void remember(Settler settler, DamageSource source) {
        if (source.getEntity() instanceof LivingEntity attacker) {
            settler.setLastHurtByMob(attacker);
            if (attacker instanceof Mob) {
                settler.getWork().breakOffTalk();
            }
        }
    }
}
