package com.gilfort.civmod.client;

import static net.minecraft.client.animation.KeyframeAnimations.degreeVec;

import net.minecraft.client.animation.AnimationChannel;
import net.minecraft.client.animation.AnimationDefinition;
import net.minecraft.client.animation.Keyframe;

/**
 * The animations of {@link SettlerModel}, taken from {@code blockbench/settler_family.bbmodel}. Blockbench turns x and y
 * the other way round than the game does, so their signs are flipped here.
 */
final class SettlerAnimations {

    /** Seconds the greeting arm takes to rise and to sink again. */
    static final float RAISE_SECONDS = 0.5F;
    static final float LOWER_SECONDS = 0.55F;

    /** {@code animation.settler.greet}: the right hand goes up, waves twice and sinks while the head nods. */
    static final AnimationDefinition GREET = AnimationDefinition.Builder.withLength(2.2F)
            .addAnimation("head", rotation(
                    key(0.7F, 0, 0, 0),
                    key(1.0F, 0, 0, 0),
                    key(1.29167F, 15, 0, 0),
                    key(1.66667F, 10, 0, 0),
                    key(1.91667F, 0, 0, 0),
                    key(2.2F, 0, 0, 0)))
            .addAnimation("right_arm", rotation(
                    key(0.0F, 0, 0, 0),
                    key(0.5F, 15, 0, 95),
                    key(1.65F, 15, 0, 95),
                    key(2.2F, 0, 0, 0)))
            .addAnimation("right_forearm", rotation(
                    key(0.0F, 0, 0, 0),
                    key(0.5F, 0, 0, 80),
                    key(0.7F, 0, 0, 54),
                    key(0.95F, 0, 0, 90),
                    key(1.2F, 0, 0, 54),
                    key(1.45F, 0, 0, 90),
                    key(1.65F, 0, 0, 80),
                    key(2.2F, 0, 0, 0)))
            .build();

    private SettlerAnimations() {
    }

    private static AnimationChannel rotation(Keyframe... keyframes) {
        return new AnimationChannel(AnimationChannel.Targets.ROTATION, keyframes);
    }

    private static Keyframe key(float seconds, float x, float y, float z) {
        return new Keyframe(seconds, degreeVec(x, y, z), AnimationChannel.Interpolations.CATMULLROM);
    }
}
