package com.gilfort.civmod.client;

import java.util.function.Function;

import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.npc.SettlerSkins;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/**
 * The look of a settler's body: the skin and the worn pieces. Armour is drawn, the cloth sets of the Tailor are not: they
 * would cover the skin and the job clothing (vault {@code Systems/Look.md}, decision of 2027-01-01).
 * <p>
 * It works on a render state and a skin id and never asks for a settler, so the corpse uses it too.
 */
public final class SettlerLook {

    /** The face of the villager layout on its 64 x 64 texture: 8 wide and 10 high, then the hat layer and the nose. */
    private static final int FACE_U = 8;
    private static final int FACE_V = 8;
    private static final int HAT_U = 40;
    private static final int FACE_WIDTH = 8;
    private static final int FACE_HEIGHT = 10;
    private static final int NOSE_U = 26;
    private static final int NOSE_V = 2;
    private static final int TEXTURE_SIZE = 64;

    private SettlerLook() {
    }

    /**
     * @param graphics the graphics of the screen
     * @param skin     a settler's skin id ({@code Settler#shownSkin()})
     * @param x        left edge of the head
     * @param y        top edge of the head
     * @param color    the tint (white for none)
     */
    public static void extractFace(GuiGraphicsExtractor graphics, Identifier skin, int x, int y, int color) {
        Identifier texture = SettlerSkins.texture(skin);
        // 10 x 12 pixels on screen: the face keeps its shape and is as high as a row's head.
        blit(graphics, texture, x + 1, y, FACE_U, FACE_V, 10, 12, FACE_WIDTH, FACE_HEIGHT, color);
        blit(graphics, texture, x + 1, y, HAT_U, FACE_V, 10, 12, FACE_WIDTH, FACE_HEIGHT, color);
        // The nose stands out of the face and hangs a little below the mouth.
        blit(graphics, texture, x + 5, y + 8, NOSE_U, NOSE_V, 2, 4, 2, 4, color);
    }

    private static void blit(GuiGraphicsExtractor graphics, Identifier texture, int x, int y, int u, int v, int width, int height,
                             int sourceWidth, int sourceHeight, int color) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, u, v, width, height, sourceWidth, sourceHeight,
                TEXTURE_SIZE, TEXTURE_SIZE, color);
    }

    /**
     * Dresses the state of an entity whose renderer has no humanoid super to fill the equipment: puts copies of the worn
     * pieces into the state, without the cloth.
     *
     * @param state the state to dress
     * @param worn  the piece worn in an armour slot, {@link ItemStack#EMPTY} if none
     */
    static void dress(SettlerRenderState state, Function<EquipmentSlot, ItemStack> worn) {
        state.headEquipment = worn.apply(EquipmentSlot.HEAD).copy();
        state.chestEquipment = worn.apply(EquipmentSlot.CHEST).copy();
        state.legsEquipment = worn.apply(EquipmentSlot.LEGS).copy();
        state.feetEquipment = worn.apply(EquipmentSlot.FEET).copy();
        hideCloth(state);
    }

    /**
     * @param state the state whose cloth pieces are not to be drawn
     */
    static void hideCloth(SettlerRenderState state) {
        if (ClothingRules.isClothing(state.headEquipment)) {
            // A piece without an armour model would be drawn as an item on the head.
            state.headItem.clear();
        }
        state.headEquipment = armourOnly(state.headEquipment);
        state.chestEquipment = armourOnly(state.chestEquipment);
        state.legsEquipment = armourOnly(state.legsEquipment);
        state.feetEquipment = armourOnly(state.feetEquipment);
    }

    /**
     * @param state the state whose worn pieces are not to be drawn at all
     */
    static void undress(SettlerRenderState state) {
        state.headEquipment = ItemStack.EMPTY;
        state.chestEquipment = ItemStack.EMPTY;
        state.legsEquipment = ItemStack.EMPTY;
        state.feetEquipment = ItemStack.EMPTY;
        state.headItem.clear();
    }

    private static ItemStack armourOnly(ItemStack piece) {
        return ClothingRules.isClothing(piece) ? ItemStack.EMPTY : piece;
    }
}
