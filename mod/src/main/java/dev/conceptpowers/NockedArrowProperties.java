package dev.conceptpowers;

import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.client.renderer.item.ItemPropertyFunction;
import net.minecraft.resources.ResourceLocation;

public final class NockedArrowProperties {
    public static final ResourceLocation NOCKED = ResourceLocation.tryParse("conceptpowers:netherite_nocked");
    public static final ResourceLocation LOADED = ResourceLocation.tryParse("conceptpowers:netherite_loaded");

    private NockedArrowProperties() {}

    static void register() {
        ItemProperties.registerGeneric(NOCKED, (ItemPropertyFunction) (stack, level, user, seed) ->
            ClientMain.showsNetheriteNock(user, stack) ? 1 : 0);
        ItemProperties.registerGeneric(LOADED, (ItemPropertyFunction) (stack, level, user, seed) ->
            RangedCompatibility.hasLoadedNetheriteArrow(stack) ? 1 : 0);
    }
}
