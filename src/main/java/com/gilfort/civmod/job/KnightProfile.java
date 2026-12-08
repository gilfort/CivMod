package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.npc.ThoughtBubble;

import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.Tags;

/**
 * The Knight, a Specialization of the Guard unlocked by a shield (vault {@code Jobs/Knight.md}, spec #425). It holds a shield in
 * the offhand and blocks hits with it, walks slower than the Guard, retreats later and draws enemies off civilians
 * ({@link KnightProtection}).
 */
public final class KnightProfile implements GuardSpecializationProfile {

    /** 30 % slower than the Guard. */
    private static final double WALKING_FACTOR = 0.7;
    /** It retreats below this share of its health: 6 of 20 retreats, 7 does not. */
    private static final int RETREAT_BELOW_PERCENT = 35;
    private static final double BLOCK_CHANCE_AT_FIRST_LEVEL = 0.25;
    private static final double BLOCK_CHANCE_AT_TOP_LEVEL = 0.5;
    /** One shield, of any make that can block; it has no tier and needs no enchantment. */
    private static final OffhandGear SHIELD = new OffhandGear(
            stack -> stack.is(Tags.Items.TOOLS_SHIELD) && stack.has(DataComponents.BLOCKS_ATTACKS), () -> Items.SHIELD,
            OffhandGear.Amounts.ONE, stack -> false, ThoughtBubble.NO_TOOL);

    @Override
    public Optional<OffhandGear> offhandGear() {
        return Optional.of(SHIELD);
    }

    /** The chance rises evenly from the first skill level to the highest. */
    @Override
    public double blockChance(int skill) {
        double progress = (Mth.clamp(skill, 1, SkillRules.MAX_LEVEL) - 1) / (double) (SkillRules.MAX_LEVEL - 1);
        return Mth.lerp(progress, BLOCK_CHANCE_AT_FIRST_LEVEL, BLOCK_CHANCE_AT_TOP_LEVEL);
    }

    @Override
    public double walkingFactor() {
        return WALKING_FACTOR;
    }

    @Override
    public int retreatBelowPercent() {
        return RETREAT_BELOW_PERCENT;
    }

    @Override
    public boolean protectsCivilians() {
        return true;
    }
}
