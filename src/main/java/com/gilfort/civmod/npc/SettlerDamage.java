package com.gilfort.civmod.npc;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/**
 * Which damage hurts a settler (vault {@code Systems/Health.md}): the damage a mob does goes through, damage from a player or from
 * a mob that a player owns (a tamed wolf) only with the config {@code settlersHurtByPlayers}. Fall, suffocation, lava and every
 * other damage without an attacker stay refused. A settler that takes no damage ({@link Participation#DAMAGE}) or is away is
 * not hurt at all. Damage that bypasses invulnerability (void, {@code /kill}) always goes through.
 * <p>
 * An injury behind a nether portal ({@link #netherInjury}) hurts a settler that is away too. Armor lowers it, and it leaves at
 * least {@value #HEALTH_LEFT} health: a Netherminer never dies at work.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SettlerDamage {

    private static final ResourceKey<DamageType> NETHER_INJURY = ResourceKey.create(Registries.DAMAGE_TYPE, CivMod.id("nether_injury"));
    /** The health a nether injury leaves at least. */
    private static final int HEALTH_LEFT = 1;

    private SettlerDamage() {
    }

    /**
     * @param level the level
     * @return the damage of a Netherminer's injury behind the portal
     */
    public static DamageSource netherInjury(ServerLevel level) {
        return level.damageSources().source(NETHER_INJURY);
    }

    /**
     * @param source the damage
     * @return whether it is a Netherminer's injury behind the portal
     */
    static boolean isNetherInjury(DamageSource source) {
        return source.is(NETHER_INJURY);
    }

    /** Caps a nether injury after armor, so that it cannot kill. */
    @SubscribeEvent
    static void onDamage(LivingDamageEvent.Pre event) {
        if (event.getEntity() instanceof Settler settler && isNetherInjury(event.getSource())) {
            event.setNewDamage(Math.min(event.getNewDamage(), Math.max(0.0F, settler.getHealth() - HEALTH_LEFT)));
        }
    }

    /**
     * @param settler the settler that is hit
     * @param source  the damage
     * @return whether the settler takes no damage from it
     */
    static boolean refuses(Settler settler, DamageSource source) {
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return false;
        }
        if (isNetherInjury(source)) {
            return !Participation.DAMAGE.includes(settler);
        }
        return !Participation.DAMAGE.includes(settler) || settler.isAway() || !goesThrough(source, CivModConfig.SETTLERS_HURT_BY_PLAYERS.get());
    }

    /**
     * @param source      the damage
     * @param playersHurt whether damage from players and their pets goes through
     * @return whether the damage hurts a settler that takes damage and is not away: an attack of a mob, or of a player or a
     *         mob that a player owns (a tamed wolf) when allowed; an arrow counts as its owner
     */
    static boolean goesThrough(DamageSource source, boolean playersHurt) {
        Entity attacker = source.getEntity();
        if (attacker instanceof Player || attacker instanceof OwnableEntity pet && pet.getOwner() instanceof Player) {
            return playersHurt;
        }
        return attacker instanceof Mob;
    }
}
