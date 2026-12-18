package dev.lumaria.handson.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** The game menu (pause) as a button at the bottom left of the inventory screen, beside the panel, so it needs no controller button. */
final class PauseInInventory {
    private PauseInInventory() {}

    /** Visor's own game menu (it has the VR settings in it); the game's own if that is not there. */
    private static net.minecraft.client.gui.screens.Screen pause() {
        try {
            return new org.vmstudio.visor.core.client.gui.screens.VRPauseMenuScreen();
        } catch (Throwable e) {
            return new PauseScreen(true);
        }
    }

    static void add(ScreenEvent.Init.Post event) {
        var screen = event.getScreen();
        if (!(screen instanceof InventoryScreen || screen instanceof CreativeModeInventoryScreen)) return;
        // Beside the panel on its left: the mirror of where it first sat (6 to its right, 4 down from its top).
        var panel = (net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) screen;
        Button button = new Button(panel.getGuiLeft() - 26, panel.getGuiTop() + 4, 20, 20, Component.empty(),
            pressed -> Minecraft.getInstance().setScreen(pause()), supplier -> Component.literal("Game menu")) {
            @Override
            protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
                super.renderWidget(graphics, mouseX, mouseY, partialTick);
                // A pause symbol: two bars.
                int colour = isHoveredOrFocused() ? 0xFFFFFFA0 : 0xFFE0E0E0;
                graphics.fill(getX() + 6, getY() + 5, getX() + 9, getY() + 15, colour);
                graphics.fill(getX() + 11, getY() + 5, getX() + 14, getY() + 15, colour);
            }
        };
        button.setTooltip(Tooltip.create(Component.literal("Game menu")));
        event.addListener(button);
    }
}
