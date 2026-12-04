package dev.conceptpowers;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;

final class ClientOverlays {
    private ClientOverlays() {}

    static void register(RegisterGuiOverlaysEvent event) {
        event.registerAbove(VanillaGuiOverlay.AIR_LEVEL.id(), "ability",
            (gui, g, partial, width, height) -> AbilityHud.render(g, partial));
        event.registerAboveAll("menu_fade",
            (gui, g, partial, width, height) -> PowerMenuBackdrop.renderFade(g, partial));
    }

    static int reservedHeight(Minecraft mc) {
        ForgeGui gui = (ForgeGui) mc.gui;
        return Math.max(gui.leftHeight, gui.rightHeight);
    }

    static void reserveHeight(Minecraft mc, int amount) {
        ForgeGui gui = (ForgeGui) mc.gui;
        gui.leftHeight += amount;
        gui.rightHeight += amount;
    }
}
