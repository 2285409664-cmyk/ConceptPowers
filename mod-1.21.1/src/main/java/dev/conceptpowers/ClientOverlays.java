package dev.conceptpowers;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

final class ClientOverlays {
    private ClientOverlays() {}

    static void register(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.AIR_LEVEL, ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID, "ability"),
            (g, delta) -> AbilityHud.render(g, delta.getGameTimeDeltaPartialTick(false)));
        event.registerAbove(VanillaGuiLayers.SAVING_INDICATOR, ResourceLocation.fromNamespaceAndPath(ConceptPowers.MODID, "menu_fade"),
            (g, delta) -> PowerMenuBackdrop.renderFade(g, delta.getGameTimeDeltaPartialTick(false)));
    }

    static int reservedHeight(Minecraft mc) {
        return Math.max(mc.gui.leftHeight, mc.gui.rightHeight);
    }

    static void reserveHeight(Minecraft mc, int amount) {
        mc.gui.leftHeight += amount;
        mc.gui.rightHeight += amount;
    }
}
