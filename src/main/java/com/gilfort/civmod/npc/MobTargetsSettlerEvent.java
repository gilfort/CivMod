package com.gilfort.civmod.npc;

import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.Event;

/**
 * A hostile mob picked a settler as its target (vault {@code Systems/Health.md}, spec #357). Posted on
 * {@code NeoForge.EVENT_BUS} from the start of {@link SettlerTargetGoal}, on the server thread, once per pick: the mob already
 * has the settler as its target when listeners run. A mob that keeps its target does not post again; a mob that loses the
 * target and picks one later posts again. The event cannot be cancelled.
 * <p>
 * Listeners: the settlers flee from the mob, and the Guards near the settler come to help.
 */
public class MobTargetsSettlerEvent extends Event {

    private final Mob mob;
    private final Settler settler;

    /**
     * @param mob     the mob that picked the target
     * @param settler the settler it picked
     */
    public MobTargetsSettlerEvent(Mob mob, Settler settler) {
        this.mob = mob;
        this.settler = settler;
    }

    /** @return the mob that picked the settler */
    public Mob getMob() {
        return mob;
    }

    /** @return the settler the mob picked as its target */
    public Settler getSettler() {
        return settler;
    }
}
