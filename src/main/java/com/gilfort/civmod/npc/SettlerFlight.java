package com.gilfort.civmod.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.GuardDuty;
import com.gilfort.civmod.job.HelpCall;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.jspecify.annotations.Nullable;

/**
 * The flight of one settler from the mobs that go for it (vault {@code Systems/Health.md}, spec #357): which mobs it flees
 * from, where it flees to, and when it was last threatened. A civilian, a settler without a Guard job, runs to the nearest
 * Guard Post or Guard, otherwise to its bed, and stands there until the mobs are gone; a Guard, a visitor of the inn and an
 * away settler never flee.
 * <p>
 * Cost: a flight starts from an event, never from a scan: the {@link MobTargetsSettlerEvent} of a mob that picks the settler,
 * or a hit of a mob ({@link #hurtBy}). Each start looks once for the refuge. A settler that is not fleeing does nothing but
 * answer the cheap question {@link #active()}; a fleeing one checks its mobs once per tick in the goal.
 * <p>
 * What the rest of the mod uses: {@link #threatenedBy} starts a flight, {@link #active()} says that one is going on,
 * {@link #refresh} drops the mobs that are gone and says whether a flight remains (the work holds its decisions meanwhile),
 * {@link #recentlyThreatened} tells the Schedule not to put the settler to bed, {@link #statusText()} is the status of the
 * window. The state is not saved: a settler that is loaded again has forgotten its mobs.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SettlerFlight {

    private static final String STATUS_KEY = "civmod.settler.status.fleeing";
    private static final long NEVER = Long.MIN_VALUE;

    private final Settler settler;
    private final FleeGoal goal;
    /** The mobs that go for the settler; a flight lasts while one is left. */
    private final List<Mob> threats = new ArrayList<>();
    private @Nullable FleeRefuge refuge;
    /** The game time a mob within {@value ThreatRules#THREAT_RANGE_BLOCKS} blocks last went for the settler. */
    private long lastThreat = NEVER;

    SettlerFlight(Settler settler) {
        this.settler = settler;
        this.goal = new FleeGoal(settler, this);
    }

    /**
     * A mob picked a settler: it flees, unless it is asleep. A sleeper stays in bed until it is hurt.
     *
     * @param event the pick
     */
    @SubscribeEvent
    static void onPicked(MobTargetsSettlerEvent event) {
        if (!event.getSettler().isSleeping()) {
            event.getSettler().getFlight().threatenedBy(event.getMob());
        }
    }

    /**
     * @return the goal that runs the flight; it outranks the work goal
     */
    Goal goal() {
        return goal;
    }

    /**
     * A mob goes for the settler: it flees from the mob, and does not lie down for {@value ThreatRules#CALM_TICKS} ticks after
     * the last mob that goes for it. Nothing happens to a Guard, a visitor, an away settler or one that is dead.
     *
     * @param mob the mob
     */
    public void threatenedBy(Mob mob) {
        if (!(settler.level() instanceof ServerLevel level) || !flees()) {
            return;
        }
        if (threats.isEmpty()) {
            refuge = FleeRefuge.find(level, settler, mob);
        }
        if (!threats.contains(mob)) {
            threats.add(mob);
        }
        lastThreat = level.getGameTime();
    }

    /**
     * The settler was hurt: a mob that hit it makes it flee. Damage of anything else does not.
     *
     * @param source the damage
     */
    public void hurtBy(DamageSource source) {
        if (source.getEntity() instanceof Mob mob) {
            boolean calm = !active();
            threatenedBy(mob);
            if (calm && active()) {
                // A hit that starts a flight calls the Guards, as a pick does (HelpCall listens to the pick itself).
                HelpCall.send(settler);
            }
        }
    }

    /**
     * @return whether the settler flees now
     */
    public boolean active() {
        return !threats.isEmpty();
    }

    /**
     * Drops the mobs that are gone (dead, no longer after the settler, or farther than {@value ThreatRules#FLIGHT_RANGE_BLOCKS}
     * blocks) and notes that a mob within {@value ThreatRules#THREAT_RANGE_BLOCKS} blocks is after the settler still.
     *
     * @param now the game time
     * @return whether the settler still flees
     */
    public boolean refresh(long now) {
        if (threats.isEmpty()) {
            return false;
        }
        if (!flees()) {
            threats.clear();
        }
        threats.removeIf(mob -> !ThreatRules.keepsFlightGoing(isInWorld(mob), mob.getTarget() == settler, distanceTo(mob)));
        if (threats.stream().anyMatch(mob -> ThreatRules.keepsSettlerUp(true, mob.getTarget() == settler, distanceTo(mob)))) {
            lastThreat = now;
        }
        if (threats.isEmpty()) {
            refuge = null;
        }
        return active();
    }

    /**
     * @param now the game time
     * @return whether the settler flees or was threatened less than {@value ThreatRules#CALM_TICKS} ticks ago: it does not lie
     *         down yet
     */
    public boolean recentlyThreatened(long now) {
        return active() || lastThreat != NEVER && !ThreatRules.isCalm(lastThreat, now);
    }

    /**
     * @return the status of a settler that flees, empty otherwise
     */
    public Optional<Component> statusText() {
        return active() ? Optional.of(Component.translatable(STATUS_KEY)) : Optional.empty();
    }

    /**
     * @return where the settler flees to; empty while it does not flee
     */
    Optional<FleeRefuge> refuge() {
        return Optional.ofNullable(refuge);
    }

    /** A civilian flees; a Guard holds its post, a visitor of the inn and an away settler cannot be hurt or targeted. */
    private boolean flees() {
        return settler.isAlive() && !settler.isVisitor() && !settler.isAway() && !GuardDuty.holdsGuardJob(settler);
    }

    private boolean isInWorld(Mob mob) {
        return mob.isAlive() && mob.level() == settler.level();
    }

    private double distanceTo(Mob mob) {
        return isInWorld(mob) ? mob.distanceTo(settler) : Double.MAX_VALUE;
    }
}
