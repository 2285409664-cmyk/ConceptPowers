package dev.conceptpowers;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

final class ClientOverlays {
    private ClientOverlays() {}

    static void register(RegisterGuiLayersEvent event) {
        event.registerAbove(VanillaGuiLayers.AIR_LEVEL, Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "ability"),
            (g, delta) -> AbilityHud.render(g, delta.getGameTimeDeltaPartialTick(false)));
        event.registerAboveAll(Identifier.fromNamespaceAndPath(ConceptPowers.MODID, "menu_fade"),
            (g, delta) -> PowerMenuBackdrop.renderFade(g, delta.getGameTimeDeltaPartialTick(false)));
    }

    static int reservedHeight(Minecraft mc) {
        return Math.max(mc.gui.hud.leftHeight, mc.gui.hud.rightHeight);
    }

    static void reserveHeight(Minecraft mc, int amount) {
        mc.gui.hud.leftHeight += amount;
        mc.gui.hud.rightHeight += amount;
    }
}
