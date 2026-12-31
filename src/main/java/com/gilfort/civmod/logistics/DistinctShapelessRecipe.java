package com.gilfort.civmod.logistics;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.Level;

/**
 * {@code civmod:distinct_shapeless}: a shapeless recipe whose items must all differ, e.g. Animal Feed from three
 * different items of one tag. The JSON is that of {@code minecraft:crafting_shapeless}. It stays a
 * {@link ShapelessRecipe}, so the recipe book and recipe viewers show it without code of their own.
 */
public final class DistinctShapelessRecipe extends ShapelessRecipe {

    private static final MapCodec<DistinctShapelessRecipe> DISTINCT_MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Recipe.CommonInfo.MAP_CODEC.forGetter((DistinctShapelessRecipe recipe) -> recipe.commonInfo),
            CraftingRecipe.CraftingBookInfo.MAP_CODEC.forGetter((DistinctShapelessRecipe recipe) -> recipe.bookInfo),
            ItemStackTemplate.CODEC.fieldOf("result").forGetter(DistinctShapelessRecipe::result),
            Codec.lazyInitialized(() -> Ingredient.CODEC.listOf(1, Pattern.GRID)).fieldOf("ingredients").forGetter(DistinctShapelessRecipe::cells)
    ).apply(instance, DistinctShapelessRecipe::new));

    private static final StreamCodec<RegistryFriendlyByteBuf, DistinctShapelessRecipe> DISTINCT_STREAM_CODEC = StreamCodec.composite(
            Recipe.CommonInfo.STREAM_CODEC, recipe -> recipe.commonInfo,
            CraftingRecipe.CraftingBookInfo.STREAM_CODEC, recipe -> recipe.bookInfo,
            ItemStackTemplate.STREAM_CODEC, DistinctShapelessRecipe::result,
            Ingredient.CONTENTS_STREAM_CODEC.apply(ByteBufCodecs.list()), DistinctShapelessRecipe::cells,
            DistinctShapelessRecipe::new);

    /** The serializer of {@code civmod:distinct_shapeless}; typed as vanilla's, which {@link #getSerializer()} requires. */
    public static final RecipeSerializer<ShapelessRecipe> DISTINCT_SERIALIZER = new RecipeSerializer<>(
            DISTINCT_MAP_CODEC.xmap(recipe -> recipe, recipe -> (DistinctShapelessRecipe) recipe),
            DISTINCT_STREAM_CODEC.map(recipe -> recipe, recipe -> (DistinctShapelessRecipe) recipe));

    private DistinctShapelessRecipe(Recipe.CommonInfo commonInfo, CraftingRecipe.CraftingBookInfo bookInfo, ItemStackTemplate result,
            List<Ingredient> ingredients) {
        super(commonInfo, bookInfo, result, ingredients);
    }

    @Override
    public RecipeSerializer<ShapelessRecipe> getSerializer() {
        return DISTINCT_SERIALIZER;
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return super.matches(input, level)
                && input.items().stream().filter(stack -> !stack.isEmpty()).map(ItemStack::getItem).distinct().count() == input.ingredientCount();
    }

    /**
     * Whether a recipe viewer's slots are those of such a recipe: as many filled slots as it has ingredients, each
     * offering exactly the items of its ingredient. The viewer does not always name the recipe.
     *
     * @param recipes the server's recipes
     * @param slots   per grid slot the items the viewer offers, empty for a free slot
     * @return whether the items put into these slots must all differ
     */
    public static boolean isShownBy(Collection<RecipeHolder<?>> recipes, List<List<ItemStack>> slots) {
        List<Set<Item>> shown = slots.stream().filter(slot -> !slot.isEmpty())
                .map(slot -> slot.stream().map(ItemStack::getItem).collect(Collectors.toSet())).toList();
        return recipes.stream().map(RecipeHolder::value).filter(DistinctShapelessRecipe.class::isInstance)
                .anyMatch(recipe -> shown.equals(((DistinctShapelessRecipe) recipe).itemsPerCell()));
    }

    @SuppressWarnings("deprecation") // Ingredient#items, as in namedItems
    private List<Set<Item>> itemsPerCell() {
        return cells().stream().map(ingredient -> ingredient.items().map(Holder::value).collect(Collectors.toSet())).toList();
    }

    /**
     * The items a pattern made from the output alone names: for each ingredient its first item that no earlier one
     * took (the tag's order). Shorter than the ingredients if the tag holds too few items.
     */
    @SuppressWarnings("deprecation") // Ingredient#items: the alternatives in order, as PatternRecipes reads them
    List<Item> namedItems() {
        List<Item> named = new ArrayList<>();
        for (Ingredient ingredient : cells()) {
            ingredient.items().map(Holder::value).filter(item -> !named.contains(item)).findFirst().ifPresent(named::add);
        }
        return named;
    }

    private List<Ingredient> cells() {
        return placementInfo().ingredients();
    }
}
