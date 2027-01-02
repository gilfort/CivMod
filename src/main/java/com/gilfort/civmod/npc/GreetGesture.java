package com.gilfort.civmod.npc;

import net.minecraft.world.entity.AnimationState;

/**
 * The greeting gesture of a settler (vault {@code Systems/Entertainment.md}, Conversations and greetings): a raised hand with
 * a short wave. Server and client each keep their own copy: the server starts it at the greeting and tells the clients by an
 * entity event, and they play the animation from that moment. A greeting while it plays leaves it running, so the gesture
 * is always seen in full.
 */
public final class GreetGesture {

    /** Ticks the gesture takes (2.2 seconds). */
    public static final int LENGTH_TICKS = 44;

    private final AnimationState state = new AnimationState();

    /** Starts the gesture, unless it plays already. */
    void start(int tickCount) {
        if (!plays(tickCount)) {
            state.start(tickCount);
        }
    }

    boolean plays(int tickCount) {
        return state.isStarted() && state.getTimeInMillis(tickCount) < LENGTH_TICKS * 50L;
    }

    /**
     * @return the timeline the client animates from
     */
    public AnimationState state() {
        return state;
    }
}
