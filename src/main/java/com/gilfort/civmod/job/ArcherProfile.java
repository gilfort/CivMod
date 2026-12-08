package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.settlement.GuardMode;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The Archer, a Specialization of the Guard unlocked by a bow (vault {@code Jobs/Archer.md}, spec #425). Its weapon is a bow or
 * a crossbow ({@link ArcherWeapons}) and it shoots the arrows in its offhand slot ({@link BowAttack}, {@link CrossbowAttack}).
 * With both on its belt it takes the one with the higher damage per second; a bow is fetched and asked for first. Its sidearm is
 * a weapon of the Guard ({@link GuardWeapons}, with the same tier limit by skill): it fights with it while it has no bow or
 * crossbow or no arrows, and against an enemy within {@value #SIDEARM_BLOCKS} blocks. In Guard mode it stays on its guard point; in Patrol and Roam mode it keeps its
 * distance while it can shoot, and walks up to its enemy while it can only strike.
 * It keeps up to {@value #ARROW_STOCK} arrows ({@code #minecraft:arrows}) there and supplies itself below {@value #REFILL_BELOW}
 * ({@link GuardOffhand}). Only plain arrows are ordered. While a shot uses none of them up (Infinity), one is enough.
 * Bows and crossbows have no material tier: any one meets the Tools need up to skill {@value #PLAIN_WEAPON_TOP_SKILL}, above it
 * an enchanted one.
 */
public final class ArcherProfile implements GuardSpecializationProfile {

    static final double DEFAULT_RANGE_BLOCKS = 24.0;
    private static final int PLAIN_WEAPON_TOP_SKILL = 60;
    private static final int REFILL_BELOW = 32;
    private static final int ARROW_STOCK = 64;
    private static final double SIDEARM_BLOCKS = 2.0;
    private static final GuardAttack SIDEARM = new MeleeAttack(SIDEARM_BLOCKS);

    private static final OffhandGear ARROWS = arrows(REFILL_BELOW);
    /** For arrows a shot does not use up (Infinity): one is enough. */
    private static final OffhandGear LASTING_ARROWS = arrows(1);

    private static final ToolKind WEAPON = new ToolKind(ArcherWeapons::isWeapon, () -> Items.BOW,
            skill -> new ToolStaircase.Rule(ToolTiers.MAX_TIER, ToolStaircase.NO_TIER, skill > PLAIN_WEAPON_TOP_SKILL),
            (stacks, rule, isTool) -> ArcherWeapons.best(stacks, rule, isTool, 0), ArcherWeapons.BOW_FIRST);

    @Override
    public ToolKind weapon() {
        return WEAPON;
    }

    @Override
    public GuardAttack attack(Job job) {
        return new BowAttack(rangeBlocks(job));
    }

    @Override
    public Optional<OffhandGear> offhandGear() {
        return Optional.of(ARROWS);
    }

    @Override
    public Optional<OffhandGear> offhandGear(SettlerWork shell, SettlerJob job) {
        Settler settler = shell.settler();
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        boolean lasting = settler.level() instanceof ServerLevel level && ARROWS.fits().test(held)
                && shooter(shell, job).filter(weapon -> ArcherArrows.usedUp(level, settler, weapon, held) == 0).isPresent();
        return Optional.of(lasting ? LASTING_ARROWS : ARROWS);
    }

    private static OffhandGear arrows(int refillBelow) {
        return new OffhandGear(stack -> stack.is(ItemTags.ARROWS), () -> Items.ARROW,
                new OffhandGear.Amounts(refillBelow, ARROW_STOCK), stack -> !stack.is(Items.ARROW), ThoughtBubble.NO_ARROWS);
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
        Optional<ItemStack> shooter = hasArrows ? shooter(shell, job) : Optional.empty();
        if (shooter.isEmpty()) {
            return blade.map(sword -> new Armament(sword, SIDEARM, holds ? Footwork.STAND : Footwork.ADVANCE));
        }
        Footwork footwork = holds ? Footwork.STAND : Footwork.KEEP_AWAY;
        boolean close = enemy.filter(mob -> SIDEARM.inReach(settler, mob)).isPresent();
        return Optional.of(blade.filter(sword -> close).map(sword -> new Armament(sword, SIDEARM, footwork))
                .orElseGet(() -> new Armament(shooter.get(), shooting(settler, job.jobType(), shooter.get()), footwork)));
    }

    /** The weapon of the belt it shoots with: with a bow and a crossbow, the stronger one at the level it works at. */
    private static Optional<ItemStack> shooter(SettlerWork shell, SettlerJob job) {
        return ArcherWeapons.best(SettlerTools.belt(shell.settler()), shell.toolRule(job, WEAPON), WEAPON.isTool(),
                shell.effectiveLevel(job));
    }

    private static GuardAttack shooting(Settler settler, Job job, ItemStack weapon) {
        return switch (ArcherWeapons.Launcher.of(weapon)) {
            case BOW -> new BowAttack(rangeBlocks(job));
            case CROSSBOW -> new CrossbowAttack(rangeBlocks(job), CrossbowItem.getChargeDuration(weapon, settler));
        };
    }

    private static double rangeBlocks(Job job) {
        return JobBalancing.of(job).guard().flatMap(GuardNumbers::rangeBlocks).orElse(DEFAULT_RANGE_BLOCKS);
    }
}
