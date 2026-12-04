package dev.conceptpowers;

import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.minecraft.world.level.Level;

/** Two untouched fuel packs can be combined; spent fuel cannot be topped up. */
public final class RocketMergeRecipe extends CustomRecipe {
    public static final RecipeSerializer<RocketMergeRecipe> SERIALIZER = new SimpleCraftingRecipeSerializer<>(RocketMergeRecipe::new);

    public RocketMergeRecipe(ResourceLocation id, CraftingBookCategory category) {
        super(id, category);
    }

    private static int combinedCapacity(CraftingContainer input) {
        int count = 0;
        int total = 0;
        for (int i = 0; i < input.getContainerSize(); i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) continue;
            if (!RocketItem.pristine(stack)) return 0;
            count++;
            total += RocketItem.capacity(stack);
            if (count > 2 || total > RocketItem.MAX_TICKS) return 0;
        }
        return count == 2 ? total : 0;
    }

    @Override
    public boolean matches(CraftingContainer input, Level level) {
        return combinedCapacity(input) > 0;
    }

    @Override
    public ItemStack assemble(CraftingContainer input, RegistryAccess registries) {
        int total = combinedCapacity(input);
        return total > 0 ? RocketItem.full(total) : ItemStack.EMPTY;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return SERIALIZER;
    }
}
