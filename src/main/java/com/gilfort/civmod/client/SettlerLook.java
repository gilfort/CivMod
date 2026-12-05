package com.gilfort.civmod.client;

import com.gilfort.civmod.config.CivModClientConfig;
import com.gilfort.civmod.npc.SettlerSkins;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.ClientAsset;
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
     * Gives the state the settler skin without a cape, and takes the worn pieces out again if the client config hides them.
     * The armour layer draws what the four equipment fields of the state hold, so the caller fills them before this call.
     *
     * @param state a state whose equipment is filled
     * @param skin  a settler's skin index
     */
    static void apply(AvatarRenderState state, int skin) {
        state.skin = skin(skin);
        state.showCape = false;
        if (!CivModClientConfig.RENDER_SETTLER_CLOTHING.get()) {
            state.headEquipment = ItemStack.EMPTY;
            state.chestEquipment = ItemStack.EMPTY;
            state.legsEquipment = ItemStack.EMPTY;
            state.feetEquipment = ItemStack.EMPTY;
        }
    }
}
