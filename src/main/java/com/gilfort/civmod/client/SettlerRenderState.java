package com.gilfort.civmod.client;

import java.util.Optional;

import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.SettlerSkins;

import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.AnimationState;

/**
 * What {@link SettlerRenderer} draws, for a settler and for a corpse: the humanoid state plus the skin, whether it is a
 * child, the Job whose clothing
 * it wears (never for a corpse) with the tier of its badge, tonight's side pose (none when awake or lying on the back), the lift of a sleeper, the sitting drop and the
 * Fisherman's cast line (none while no line is out) and the greeting gesture.
 */
class SettlerRenderState extends HumanoidRenderState {
    Identifier skin = SettlerSkins.BASE;
    boolean child;
    Optional<Identifier> job = Optional.empty();
    int tier = 1;
    Optional<FishingLineRenderer.Line> line = Optional.empty();
    @Nullable Quaternionf roll;
    float lift;
    float drop;
    final AnimationState greet = new AnimationState();

    /** @return whether the model is drawn in a pose of its own */
    boolean posed() {
        return roll != null || lift != 0.0F || drop != 0.0F;
    }
}
