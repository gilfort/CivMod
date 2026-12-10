package com.gilfort.civmod.npc;

import com.gilfort.civmod.config.CivModConfig;

import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;

/**
 * Which damage hurts a settler (vault {@code Systems/Health.md}): the damage a mob does goes through, damage from a player or from
 * a mob that a player owns (a tamed wolf) only with the config {@code settlersHurtByPlayers}. Fall, suffocation, lava and every
 * other damage without an attacker stay refused. A settler that takes no damage ({@link Participation#DAMAGE}) or is away is
 * not hurt at all. Damage that bypasses invulnerability (void, {@code /kill}) always goes through.
 */
public final class SettlerDamage {

    private SettlerDamage() {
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
