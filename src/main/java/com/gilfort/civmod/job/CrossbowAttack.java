package com.gilfort.civmod.job;

import java.util.List;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ChargedProjectiles;

/**
 * The attack of the Archer with a crossbow ({@link ShootingAttack}): it loads right after a shot, as long as vanilla loading
 * takes, and then holds the crossbow aimed until the next one. Only the copy in its hand is ever loaded, so the arrow stays in
 * the offhand slot until the shot and the crossbow on the belt stays empty. The clients draw vanilla's poses from the hand.
 *
 * @param rangeBlocks how far it looks and shoots, from the job file
 * @param loadTicks   how long vanilla loading of this crossbow takes
 */
record CrossbowAttack(double rangeBlocks, int loadTicks) implements ShootingAttack {

    /** The shortest time it aims a loaded crossbow before the first shot of a fight. */
    private static final int AIM_TICKS = 5;

    @Override
    public ArcherWeapons.Launcher launcher() {
        return ArcherWeapons.Launcher.CROSSBOW;
    }

    @Override
    public int readyTicks() {
        return loadTicks + AIM_TICKS;
    }

    @Override
    public boolean readies(ItemStack held, long ticksToAttack) {
        return !CrossbowItem.isCharged(held);
    }

    @Override
    public void whileInUse(ServerLevel level, Settler guard) {
        if (guard.getTicksUsingItem() < loadTicks) {
            return;
        }
        guard.stopUsingItem();
        ItemStack loaded = guard.getInventory().getItem(Settler.OFFHAND).copyWithCount(1);
        guard.getMainHandItem().set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.ofNonEmpty(List.of(loaded)));
        level.playSound(null, guard.blockPosition(), SoundEvents.CROSSBOW_LOADING_END.value(), SoundSource.NEUTRAL, 1.0F, 1.0F);
    }

    @Override
    public int strike(ServerLevel level, Settler guard, Mob mob, ItemStack weapon, int skill) {
        guard.getMainHandItem().set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.EMPTY);
        return ShootingAttack.super.strike(level, guard, mob, weapon, skill);
    }
}
