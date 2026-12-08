package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.settlement.GuardMode;

import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.Tags;

/**
 * The Archer, a Specialization of the Guard unlocked by a bow (vault {@code Jobs/Archer.md}, spec #425). Its weapon is a bow
 * ({@code #c:tools/bow}) and it shoots the arrows in its offhand slot ({@link BowAttack}). Its sidearm is a weapon of the Guard
 * ({@link GuardWeapons}, with the same tier limit by skill): it fights with it while it has no bow or no arrows, and against an
 * enemy within {@value #SIDEARM_BLOCKS} blocks. In Guard mode it stays on its guard point; in Patrol and Roam mode it keeps its
 * distance while it can shoot, and walks up to its enemy while it can only strike.
 * It keeps up to {@value #ARROW_STOCK} arrows ({@code #minecraft:arrows}) there and supplies itself below {@value #REFILL_BELOW}
 * ({@link GuardOffhand}). Only plain arrows are ordered.
 * Bows have no material tier: any one meets the Tools need up to skill {@value #PLAIN_BOW_TOP_SKILL}, above it an enchanted one.
 */
public final class ArcherProfile implements GuardSpecializationProfile {

    static final double DEFAULT_RANGE_BLOCKS = 24.0;
    private static final int PLAIN_BOW_TOP_SKILL = 60;
    private static final int REFILL_BELOW = 32;
    private static final int ARROW_STOCK = 64;
    private static final double SIDEARM_BLOCKS = 2.0;
    private static final GuardAttack SIDEARM = new MeleeAttack(SIDEARM_BLOCKS);

    private static final OffhandGear ARROWS = new OffhandGear(stack -> stack.is(ItemTags.ARROWS), () -> Items.ARROW,
            new OffhandGear.Amounts(REFILL_BELOW, ARROW_STOCK), stack -> !stack.is(Items.ARROW), ThoughtBubble.NO_ARROWS);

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
    public Optional<OffhandGear> offhandGear() {
        return Optional.of(ARROWS);
    }

    @Override
    public Optional<ToolKind> sidearm() {
        return Optional.of(GuardWeapons.KIND);
    }

    @Override
    public boolean holdsPoint(GuardMode mode) {
        return mode == GuardMode.GUARD;
    }

    @Override
    public Optional<Armament> armament(SettlerWork shell, SettlerJob job, GuardMode mode, Optional<Mob> enemy) {
        Settler settler = shell.settler();
        boolean holds = holdsPoint(mode);
        Optional<ItemStack> blade = shell.tool(job, GuardWeapons.KIND);
        boolean hasArrows = ARROWS.fits().test(settler.getInventory().getItem(Settler.OFFHAND));
        Optional<ItemStack> bow = hasArrows ? shell.tool(job, BOW) : Optional.empty();
        if (bow.isEmpty()) {
            return blade.map(sword -> new Armament(sword, SIDEARM, holds ? Footwork.STAND : Footwork.ADVANCE));
        }
        Footwork footwork = holds ? Footwork.STAND : Footwork.KEEP_AWAY;
        boolean close = enemy.filter(mob -> SIDEARM.inReach(settler, mob)).isPresent();
        return Optional.of(blade.filter(sword -> close).map(sword -> new Armament(sword, SIDEARM, footwork))
                .orElseGet(() -> new Armament(bow.get(), attack(job.jobType()), footwork)));
    }
}
