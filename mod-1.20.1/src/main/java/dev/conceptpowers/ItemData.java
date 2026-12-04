package dev.conceptpowers;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

public final class ItemData {
    private ItemData() {}

    public static CompoundTag get(ItemStack stack) {
        CompoundTag data = stack.getTagElement(ConceptPowers.MODID);
        return data == null ? new CompoundTag() : data.copy();
    }

    public static void put(ItemStack stack, CompoundTag tag) {
        if (tag.isEmpty()) stack.removeTagKey(ConceptPowers.MODID);
        else stack.getOrCreateTag().put(ConceptPowers.MODID, tag.copy());
    }
}
