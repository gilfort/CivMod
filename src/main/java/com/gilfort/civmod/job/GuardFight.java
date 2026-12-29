package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.debug.CivProfiler;
import com.gilfort.civmod.job.GuardSpecializationProfile.Armament;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;

/**
 * The fight of one Guard (vault {@code Jobs/Guard.md}, "Scan and chase"): a goal of the settler that outranks its work goal
 * while an enemy is being fought. It scans for enemies every {@value #SCAN_INTERVAL_TICKS} ticks (staggered by the settler's id)
 * and takes the nearest one it can see and get at, walks towards it until it is in reach and attacks it. What it fights with
 * and how it moves come from the Job ({@link GuardSpecializationProfile#armament}); how far it looks, what it can get at, what
 * is in reach and what an attack does come from that {@link GuardAttack}. A Guard that stands or keeps its distance takes only
 * enemies it can attack from where it is; one that keeps its distance also steps back from them ({@link GuardBackOff}), unless it
 * only hits back. Path finding runs only during a fight. Outside the border of its settlement the Guard goes at most {@value #CHASE_PAST_BORDER_BLOCKS} blocks, then lets the mob go and the work goal brings it back to its post.
 * <p>
 * A fight starts only while the Guard works at its Guard Job ({@link #onDuty}) and has what to fight with; the loop
 * holds the decisions of the Settler Shell while it lasts ({@link #active}).
 */
public final class GuardFight extends Goal {

    /** Ticks between two scans for enemies (1 second). */
    static final int SCAN_INTERVAL_TICKS = SharedConstants.TICKS_PER_SECOND;
    /** How far past the border of its settlement a Guard follows an enemy, in blocks. */
    public static final double CHASE_PAST_BORDER_BLOCKS = 24.0;
    /** Ticks between two checks of a running fight: the limits, the weapon and the way to the mob (half a second). */
    private static final int CHECK_INTERVAL_TICKS = 10;
    /** Ticks a mob that cannot be reached, or lies too far out, is left alone (5 seconds). */
    private static final int IGNORE_TICKS = 100;
    /** Failed walks to the mob in a row after which the Guard gives up on it. */
    private static final int MAX_PATH_FAILS = 3;
    /** Walking speed factor of the chase, as of the navigation. */
    private static final double CHASE_SPEED = 1.0;
    /** Ticks without a decision after which the settler no longer counts as on duty (two decision intervals). */
    private static final long DUTY_TICKS = 2L * SettlerWork.DECISION_INTERVAL;
    /** Head turn per tick while it looks at the mob, in degrees. */
    private static final float LOOK_DEGREES = 30.0F;
    private static final long UNSET = Long.MIN_VALUE;

    private final SettlerWork shell;
    private final Settler settler;
    /** Tells when the Guard may fight at all: not while it has withdrawn, except for a help call or against a mob that hit it. */
    private final GuardRetreat retreat;
    /** Called when a fight starts, to end a work break. */
    private final Runnable endBreak;
    private final GuardBackOff backOff;
    /** Mobs left alone for a while (entity id to game time), because they are out of reach or too far out. */
    private final Map<Integer, Long> ignoredUntil = new HashMap<>();
    private @Nullable SettlerJob job;
    private long dutyUntil;
    private long nextScan = UNSET;
    private @Nullable Mob target;
    /** What it fights with, as of the last check of the running fight. */
    private @Nullable Armament armed;
    /** The mode of the Guard Post at the last scan, kept through the fight it starts. */
    private GuardMode mode = GuardMode.GUARD;
    /** Whether the Guard only hits back at the mob that hit it: it recovers, or is a patient. */
    private boolean hittingBack;
    private long nextHit;
    private long nextCheck;
    private int pathFails;
    private boolean over;
    /** Whether the running fight was not started by the Guard's own duty (a help call, or self-defence): it is no job step then. */
    private boolean offDuty;

    GuardFight(SettlerWork shell, GuardRetreat retreat, Runnable endBreak) {
        this.shell = shell;
        this.settler = shell.settler();
        this.retreat = retreat;
        this.endBreak = endBreak;
        this.backOff = new GuardBackOff(settler);
        setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    /**
     * The settler works at a Guard Job: it may fight until the next decision tells again.
     *
     * @param guardJob the Guard Job
     * @param time     the game time
     */
    void onDuty(SettlerJob guardJob, long time) {
        job = guardJob;
        dutyUntil = time + DUTY_TICKS;
        retreat.onDuty(guardJob);
    }

    /**
     * @return whether a fight is going on: the loop holds the decisions of the shell meanwhile
     */
    boolean active() {
        return target != null;
    }

    /**
     * @return what the hand shows in the running fight, which need not be the Job's tool; empty outside a fight
     */
    Optional<ItemStack> hand() {
        return Optional.ofNullable(target == null ? null : armed).map(with -> inHand(with.weapon()));
    }

    /**
     * Forgets everything of a Guard Job that went away.
     *
     * @param jobBlock the Guard Post of the Job
     */
    void forget(BlockPos jobBlock) {
        SettlerJob current = job;
        if (current != null && current.jobBlock().equals(jobBlock)) {
            job = null;
            target = null;
            ignoredUntil.clear();
            offDuty = false;
        }
    }

    // ---------------------------------------------------------------- goal

    @Override
    public boolean canUse() {
        SettlerJob guardJob = job;
        if (guardJob == null || !(settler.level() instanceof ServerLevel level)) {
            return false;
        }
        long now = level.getGameTime();
        if (nextScan == UNSET) {
            nextScan = now + settler.getId() % SCAN_INTERVAL_TICKS;
        }
        if (now < nextScan) {
            return false;
        }
        nextScan = now + SCAN_INTERVAL_TICKS;
        boolean onDuty = retreat.fightsOnDuty(now) && now < dutyUntil && shell.isWorking(guardJob);
        boolean answering = retreat.answering(now);
        offDuty = !onDuty;
        hittingBack = !onDuty && !answering;
        mode = GuardDuty.postMode(level, guardJob).orElse(GuardMode.GUARD);
        long profile = CivProfiler.start();
        // A Guard that has withdrawn looks for no monster; it answers a call, or hits back at the mob that hit it.
        target = (hittingBack ? retreat.attacker().filter(mob -> takes(guardJob, mob)) : nearestEnemy(level, guardJob, now))
                .orElse(null);
        CivProfiler.stop(CivProfiler.Section.GUARD, profile);
        return target != null;
    }

    @Override
    public boolean canContinueToUse() {
        Mob mob = target;
        SettlerJob guardJob = job;
        return !over && mob != null && mob.isAlive() && guardJob != null && (offDuty || shell.isWorking(guardJob))
                && retreat.mayFight(mob, settler.level().getGameTime());
    }

    @Override
    public void start() {
        SettlerJob guardJob = job;
        if (guardJob == null) {
            return;
        }
        over = false;
        pathFails = 0;
        nextCheck = 0L;
        backOff.reset();
        endBreak.run();
        shell.setStatus(guardJob.jobBlock(), JobStatus.FIGHTING);
        Optional<Armament> first = armament(guardJob, Optional.ofNullable(target));
        armed = first.orElse(null);
        nextHit = settler.level().getGameTime() + first.map(with -> with.attack().readyTicks()).orElse(0);
        first.ifPresent(with -> shell.hold(with.weapon().copy()));
    }

    @Override
    public void stop() {
        Armament last = armed;
        target = null;
        armed = null;
        over = false;
        lower();
        settler.getNavigation().stop();
        SettlerJob guardJob = job;
        if (guardJob != null) {
            Optional<ItemStack> own = weapon(guardJob);
            // A sidearm goes back to the belt: the hand holds the Job's own weapon again, if there is one.
            if (last != null && own.filter(stack -> stack == last.weapon()).isEmpty()) {
                shell.hold(own.map(ItemStack::copy).orElse(ItemStack.EMPTY));
            }
            // A fight that ended because the belt weapon broke shows "tool missing" until the next decision orders a new one.
            shell.setStatus(guardJob.jobBlock(), own.isPresent() ? JobStatus.GUARDING : JobStatus.NO_TOOL);
        }
        // The next mob is looked for at once, not a second later.
        nextScan = 0L;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        Mob mob = target;
        if (mob == null || !(settler.level() instanceof ServerLevel level)) {
            return;
        }
        long profile = CivProfiler.start();
        long now = level.getGameTime();
        settler.getLookControl().setLookAt(mob, LOOK_DEGREES, LOOK_DEGREES);
        if (now >= nextCheck) {
            nextCheck = now + CHECK_INTERVAL_TICKS;
            check(level, mob, now);
        }
        Armament with = armed;
        if (!over && with != null) {
            fight(level, with, mob, now);
        }
        CivProfiler.stop(CivProfiler.Section.GUARD, profile);
    }

    /** Steps back where the footwork says so, and attacks what is in reach. */
    private void fight(ServerLevel level, Armament with, Mob mob, long now) {
        if (with.footwork().stepsBack() && !hittingBack && backOff.tick(mob, spot -> withinChaseLimit(level, spot))) {
            // It stands again: the next attack is made ready first.
            nextHit = Math.max(nextHit, now + with.attack().readyTicks());
        }
        if (backOff.walking() && with.attack().readyTicks() > 0) {
            // What has to get ready waits until it stands; a sidearm strikes on the way.
            lower();
            return;
        }
        if (!with.attack().inReach(settler, mob)) {
            return;
        }
        if (!backOff.walking()) {
            settler.getNavigation().stop();
        }
        ready(level, with, now);
        if (now >= nextHit && settler.hasLineOfSight(mob)) {
            hit(level, mob, now);
        }
    }

    private boolean withinChaseLimit(ServerLevel level, BlockPos pos) {
        return SettlementData.get(level).settlement(settler.getSettlementId())
                .filter(settlement -> JobAssignments.distancePastBorder(settlement, pos) <= CHASE_PAST_BORDER_BLOCKS).isPresent();
    }

    // ---------------------------------------------------------------- choosing the target

    /**
     * The nearest mob that is an enemy, that the Guard sees (vanilla line of sight), can reach and need not go too far out for.
     * Most scans find nobody around, so what the Guard fights with is asked only once there is someone. A scan runs at most one
     * path search ({@link GuardEnemies#pickTarget}).
     */
    private Optional<Mob> nearestEnemy(ServerLevel level, SettlerJob guardJob, long now) {
        Optional<Settlement> settlement = SettlementData.get(level).settlement(settler.getSettlementId());
        if (settlement.isEmpty()) {
            return Optional.empty();
        }
        ignoredUntil.values().removeIf(until -> until <= now);
        // As far as the Job sees, or a sidearm, which sees as the Guard does.
        double around = Math.max(GuardSpecializationProfile.of(guardJob).sightBlocks(guardJob.jobType()), GuardAttack.MELEE.sightBlocks());
        List<Mob> enemies = level.getEntitiesOfClass(Mob.class, settler.getBoundingBox().inflate(around),
                mob -> mob.isAlive() && !ignoredUntil.containsKey(mob.getId()) && within(mob, around) && GuardEnemies.isEnemy(mob));
        return enemies.isEmpty() ? Optional.empty()
                : armament(guardJob, Optional.empty()).flatMap(with -> pick(enemies, with, settlement.get(), now));
    }

    private boolean within(Mob mob, double blocks) {
        return settler.distanceToSqr(mob) <= blocks * blocks;
    }

    /** The nearest of the enemies around that the Guard takes on with what it fights with. */
    private Optional<Mob> pick(List<Mob> enemies, Armament with, Settlement settlement, long now) {
        GuardAttack attack = with.attack();
        enemies.removeIf(mob -> !within(mob, attack.sightBlocks()) || !with.footwork().walksAfter() && !attack.inReach(settler, mob));
        enemies.sort(Comparator.comparingDouble(settler::distanceToSqr));
        return GuardEnemies.pickTarget(enemies, new GuardEnemies.Probe<>() {
            @Override
            public boolean seen(Mob mob) {
                return settler.hasLineOfSight(mob);
            }

            @Override
            public boolean withinChaseLimit(Mob mob) {
                return JobAssignments.distancePastBorder(settlement, mob.blockPosition()) <= CHASE_PAST_BORDER_BLOCKS;
            }

            @Override
            public boolean reachable(Mob mob) {
                return !with.footwork().walksAfter() || attack.canGetAt(settler, mob);
            }

            @Override
            public void leaveAlone(Mob mob) {
                ignoredUntil.put(mob.getId(), now + IGNORE_TICKS);
            }
        });
    }

    // ---------------------------------------------------------------- the running fight

    /**
     * Ends the fight when the mob stopped being an enemy, there is nothing left to fight with or the Guard went too far out; else
     * walks on, or, where the Guard does not walk after its enemy, lets go of a mob it cannot attack from where it stands.
     */
    private void check(ServerLevel level, Mob mob, long now) {
        SettlerJob guardJob = job;
        Optional<Settlement> settlement = SettlementData.get(level).settlement(settler.getSettlementId());
        Optional<Armament> current = guardJob == null ? Optional.empty() : armament(guardJob, Optional.of(mob));
        if (current.isEmpty() || settlement.isEmpty() || !GuardEnemies.isEnemy(mob)) {
            over = true;
            return;
        }
        arm(current.get(), now);
        if (JobAssignments.distancePastBorder(settlement.get(), settler.blockPosition()) > CHASE_PAST_BORDER_BLOCKS) {
            ignoredUntil.put(mob.getId(), now + IGNORE_TICKS);
            over = true;
            return;
        }
        GuardAttack attack = current.get().attack();
        if (!current.get().footwork().walksAfter()) {
            // Not left alone for a while: the next scan takes it again as soon as the Guard sees it.
            over = !backOff.walking() && !attacksFromHere(attack, mob);
        } else if (!attack.inReach(settler, mob) && !settler.getNavigation().moveTo(mob, CHASE_SPEED) && ++pathFails >= MAX_PATH_FAILS) {
            ignoredUntil.put(mob.getId(), now + IGNORE_TICKS);
            over = true;
        }
    }

    private boolean attacksFromHere(GuardAttack attack, Mob mob) {
        return attack.inReach(settler, mob) && settler.hasLineOfSight(mob);
    }

    /** Whether it takes on the mob that hit it: it walks after it, or reaches it from where it is. */
    private boolean takes(SettlerJob guardJob, Mob mob) {
        return armament(guardJob, Optional.empty())
                .filter(with -> with.footwork().walksAfter() || attacksFromHere(with.attack(), mob)).isPresent();
    }

    /**
     * Takes up what it fights with from now on. A change of weapon, such as drawing the sword, shows at once, and the new one is
     * made ready first.
     */
    private void arm(Armament next, long now) {
        Armament before = armed;
        armed = next;
        if (!next.footwork().stepsBack()) {
            backOff.reset();
        }
        if (before != null && before.weapon() != next.weapon()) {
            lower();
            show(next.weapon());
            nextHit = now + next.attack().readyTicks();
        }
    }

    private Optional<ItemStack> weapon(SettlerJob guardJob) {
        return shell.tool(guardJob, GuardSpecializationProfile.of(guardJob).weapon());
    }

    private Optional<Armament> armament(SettlerJob guardJob, Optional<Mob> enemy) {
        return GuardSpecializationProfile.of(guardJob).armament(shell, guardJob, mode, enemy);
    }

    // ---------------------------------------------------------------- a hit

    /** Takes the weapon in use for an attack that takes time to get ready, when that attack says so ({@link GuardAttack#readies}). */
    private void ready(ServerLevel level, Armament with, long now) {
        GuardAttack attack = with.attack();
        if (settler.isUsingItem()) {
            if (settler.getUsedItemHand() == InteractionHand.MAIN_HAND) {
                attack.whileInUse(level, settler);
            }
        } else if (attack.readyTicks() > 0) {
            show(with.weapon());
            if (attack.readies(settler.getMainHandItem(), nextHit - now)) {
                settler.startUsingItem(InteractionHand.MAIN_HAND);
            }
        }
    }

    /** Ends the use of the weapon; what the other hand does, such as raising a shield, goes on. */
    private void lower() {
        if (settler.getUsedItemHand() == InteractionHand.MAIN_HAND) {
            settler.stopUsingItem();
        }
    }

    /** One attack of the Job ({@link GuardAttack#strike}) and the wear of the belt weapon; a kill is paid by {@link GuardKills}. */
    private void hit(ServerLevel level, Mob mob, long now) {
        SettlerJob guardJob = job;
        Optional<Armament> current = guardJob == null ? Optional.empty() : armament(guardJob, Optional.of(mob));
        if (guardJob == null || current.isEmpty()) {
            over = true;
            return;
        }
        arm(current.get(), now);
        Armament with = current.get();
        if (now < nextHit || !with.attack().inReach(settler, mob)) {
            // It just changed its weapon: the new one gets ready, or it closes in first.
            return;
        }
        ItemStack weapon = with.weapon();
        lower();
        show(weapon);
        nextHit = now + with.attack().strike(level, settler, mob, weapon, shell.effectiveLevel(guardJob));
        backOff.attacked();
        SettlerTools.wear(level, settler, guardJob, weapon);
        if (weapon.isEmpty()) {
            // The belt weapon broke: the hand shows nothing, the next decision sees to a new one.
            shell.hold(ItemStack.EMPTY);
            over = true;
        }
    }

    private void show(ItemStack weapon) {
        shell.hold(inHand(weapon));
    }

    /**
     * Vanilla reads the enchantments of a kill off the hand (Looting), so the hand holds a copy of the weapon that strikes: the
     * belt pick can change during a fight, and so can the hand. A hand that shows this weapon already keeps its copy, so wear
     * alone sends no new one and a loaded crossbow stays loaded.
     */
    private ItemStack inHand(ItemStack weapon) {
        ItemStack held = settler.getMainHandItem();
        boolean shows = held.is(weapon.getItem())
                && Objects.equals(held.get(DataComponents.ENCHANTMENTS), weapon.get(DataComponents.ENCHANTMENTS));
        return shows ? held : weapon.copy();
    }
}
