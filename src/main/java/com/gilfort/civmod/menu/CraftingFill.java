package com.gilfort.civmod.menu;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.CraftingGrid;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;

/**
 * Client → server: the "+" button of JEI or REI on a crafting recipe fills the crafting grid of the Storage tab.
 *
 * @param containerId the settler window's container id
 * @param slots       per grid slot (row by row) the items the recipe takes there, empty for a free slot
 * @param max         whether to fill the stacks as far as the items reach
 * @param recipe      the recipe, if the viewer knows it: REI sends a shaped recipe's slots without its empty columns
 */
public record CraftingFill(int containerId, List<List<ItemStack>> slots, boolean max, Optional<ResourceKey<Recipe<?>>> recipe)
        implements CustomPacketPayload {

    /** The most choices one slot sends; a tag with more items is cut off. */
    public static final int MAX_CHOICES = 256;

    /** How far a fill goes. */
    public enum Amount {
        /** One item in every slot of the recipe. */
        ONE_EACH,
        /** The stacks filled evenly as far as the items reach. */
        AS_MANY_AS_POSSIBLE
    }

    /** Payload type. */
    public static final Type<CraftingFill> TYPE = new Type<>(CivMod.id("storage_terminal_crafting_fill"));

    /** Network codec; the list sizes are checked on reading. */
    public static final StreamCodec<RegistryFriendlyByteBuf, CraftingFill> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, CraftingFill::containerId,
            ItemStack.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_CHOICES)).apply(ByteBufCodecs.list(CraftingGrid.SIZE)), CraftingFill::slots,
            ByteBufCodecs.BOOL, CraftingFill::max,
            ByteBufCodecs.optional(ResourceKey.streamCodec(Registries.RECIPE)), CraftingFill::recipe,
            CraftingFill::new);

    @Override
    public Type<CraftingFill> type() {
        return TYPE;
    }

    /**
     * Fills the grid of the player's open settler window, if that is the window the payload names. A payload that names no
     * item is refused.
     *
     * @param player the player
     * @return whether the grid was filled
     */
    public boolean handle(ServerPlayer player) {
        return !slots.stream().allMatch(List::isEmpty) && player.containerMenu instanceof SettlerMenu menu && menu.containerId == containerId
                && menu.fillCraftingGrid(player, gridSlots(player.level()), max ? Amount.AS_MANY_AS_POSSIBLE : Amount.ONE_EACH);
    }

    /**
     * The slots in the 3 x 3 grid: those of a shaped recipe narrower than the grid, sent row by row in its own width, move to the
     * grid's rows; any other list stays as sent.
     *
     * @param level the level
     * @return per grid slot the items it takes
     */
    public List<List<ItemStack>> gridSlots(ServerLevel level) {
        Optional<ShapedRecipe> shaped = recipe.flatMap(id -> level.recipeAccess().byKey(id)).map(RecipeHolder::value)
                .filter(ShapedRecipe.class::isInstance).map(ShapedRecipe.class::cast);
        int width = shaped.map(ShapedRecipe::getWidth).orElse(CraftingGrid.SIDE);
        if (width >= CraftingGrid.SIDE || slots.size() != width * shaped.map(ShapedRecipe::getHeight).orElse(0)) {
            return slots;
        }
        List<List<ItemStack>> grid = new ArrayList<>(Collections.nCopies(CraftingGrid.SIZE, List.of()));
        for (int i = 0; i < slots.size(); i++) {
            grid.set(i / width * CraftingGrid.SIDE + i % width, slots.get(i));
        }
        return grid;
    }
}
