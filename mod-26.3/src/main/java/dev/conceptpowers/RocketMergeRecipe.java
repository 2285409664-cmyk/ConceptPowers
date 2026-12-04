package dev.conceptpowers;

import com.mojang.serialization.MapCodec;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/** Two untouched fuel packs can be combined; spent fuel cannot be topped up. */
public final class RocketMergeRecipe extends CustomRecipe {
    public static final RecipeSerializer<RocketMergeRecipe> SERIALIZER = new RecipeSerializer<>(
        MapCodec.unit(RocketMergeRecipe::new), StreamCodec.unit(new RocketMergeRecipe()));

    private static int combinedCapacity(CraftingInput input) {
        int count = 0;
        int total = 0;
        for (int i = 0; i < input.size(); i++) {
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
    public boolean matches(CraftingInput input, Level level) {
        return combinedCapacity(input) > 0;
    }

    @Override
    public ItemStack assemble(CraftingInput input) {
        int total = combinedCapacity(input);
        return total > 0 ? RocketItem.full(total) : ItemStack.EMPTY;
    }

    @Override
    public RecipeSerializer<RocketMergeRecipe> getSerializer() {
        return SERIALIZER;
    }
}
