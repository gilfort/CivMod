package com.gilfort.civmod.client;

import java.util.function.Function;

import com.gilfort.civmod.config.CivModClientConfig;
import com.gilfort.civmod.npc.SettlerSkins;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.ClientAsset;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;

/**
 * The look of a settler's body: the skin, which also picks the player model with wide or slim arms, and the worn pieces.
 * <p>
 * It works on a render state and a skin index and never asks for a settler. Vanilla submits every {@link AvatarRenderState}
 * with its player renderer whatever the entity is, so an entity of another type that fills such a state is drawn like a
 * settler.
 */
public final class SettlerLook {

    private static final PlayerSkin[] SKINS = new PlayerSkin[SettlerSkins.COUNT];

    static {
        for (int i = 0; i < SKINS.length; i++) {
            SKINS[i] = new PlayerSkin(new ClientAsset.ResourceTexture(SettlerSkins.asset(i)), null, null,
                    SettlerSkins.isSlim(i) ? PlayerModelType.SLIM : PlayerModelType.WIDE, true);
        }
    }

    private SettlerLook() {
    }

    /**
     * @param skin a settler's skin index ({@code Settler#getSkin()})
     * @return its skin (also for the head in the JobBlock's Workers tab)
     */
    public static PlayerSkin skin(int skin) {
        return SKINS[Math.floorMod(skin, SKINS.length)];
    }

    /**
     * Dresses the state of an entity whose renderer has no humanoid super to fill the equipment: puts copies of the worn
     * pieces into the state, then does what {@link #apply(AvatarRenderState, int)} does.
     *
     * @param state the state to dress
     * @param skin  a settler's skin index
     * @param worn  the piece worn in an armour slot, {@link ItemStack#EMPTY} if none
     */
    static void apply(AvatarRenderState state, int skin, Function<EquipmentSlot, ItemStack> worn) {
        state.headEquipment = worn.apply(EquipmentSlot.HEAD).copy();
        state.chestEquipment = worn.apply(EquipmentSlot.CHEST).copy();
        state.legsEquipment = worn.apply(EquipmentSlot.LEGS).copy();
        state.feetEquipment = worn.apply(EquipmentSlot.FEET).copy();
        apply(state, skin);
    }

    /**
     * Gives the state the settler skin without a cape, and removes the worn pieces if the client config hides them. For a
     * renderer whose super has filled the equipment from a living entity; others pass the pieces to
     * {@link #apply(AvatarRenderState, int, Function)}.
     *
     * @param state the state to dress
     * @param skin  a settler's skin index
     */
    static void apply(AvatarRenderState state, int skin) {
        state.skin = skin(skin);
        state.showCape = false;
        if (!CivModClientConfig.RENDER_SETTLER_CLOTHING.get()) {
            undress(state);
        }
    }

    /**
     * @param state the state whose worn pieces are not to be drawn
     */
    static void undress(AvatarRenderState state) {
        state.headEquipment = ItemStack.EMPTY;
        state.chestEquipment = ItemStack.EMPTY;
        state.legsEquipment = ItemStack.EMPTY;
        state.feetEquipment = ItemStack.EMPTY;
    }
}
