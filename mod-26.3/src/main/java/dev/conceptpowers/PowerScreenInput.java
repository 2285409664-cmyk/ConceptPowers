package dev.conceptpowers;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Bridges the game's wheel callback to the shared V menu. */
abstract class PowerScreenInput extends Screen {
    PowerScreenInput(Component title) {
        super(title);
    }

    protected abstract boolean scrollDetails(double x, double y, double delta);

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        return scrollDetails(x, y, vertical) || super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override
    public void extractBackground(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // The live world remains visible beneath the V menu.
    }
}
