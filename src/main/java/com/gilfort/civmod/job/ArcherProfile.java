package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;

import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.Tags;

/**
 * The Archer, a Specialization of the Guard unlocked by a bow (vault {@code Jobs/Archer.md}, spec #425). Its weapon is a bow
 * ({@code #c:tools/bow}) and it shoots the arrows in its offhand slot ({@link BowAttack}); without arrows it fights no one.
 * Bows have no material tier: any one meets the Tools need up to skill {@value #PLAIN_BOW_TOP_SKILL}, above it an enchanted one.
 */
public final class ArcherProfile implements GuardSpecializationProfile {

    static final double DEFAULT_RANGE_BLOCKS = 24.0;
    private static final int PLAIN_BOW_TOP_SKILL = 60;

    private static final ToolKind BOW = new ToolKind(stack -> stack.is(Tags.Items.TOOLS_BOW), () -> Items.BOW,
            skill -> new ToolStaircase.Rule(ToolTiers.MAX_TIER, ToolStaircase.NO_TIER, skill > PLAIN_BOW_TOP_SKILL), ToolStaircase::best);

    @Override
    public ToolKind weapon() {
        return BOW;
    }

    @Override
    public GuardAttack attack(Job job) {
        return new BowAttack(JobBalancing.of(job).guard().flatMap(GuardNumbers::rangeBlocks).orElse(DEFAULT_RANGE_BLOCKS));
    }

    @Override
    public Optional<Armament> armament(SettlerWork shell, SettlerJob job, Optional<Mob> enemy) {
        if (!shell.settler().getInventory().getItem(Settler.OFFHAND).is(ItemTags.ARROWS)) {
            return Optional.empty();
        }
        return GuardSpecializationProfile.super.armament(shell, job, enemy);
    }
}
