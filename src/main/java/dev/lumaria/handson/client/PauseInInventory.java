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

/** The game menu (pause) as a button at the bottom left of the inventory screen, beside EMI's, so it needs no controller button. */
final class PauseInInventory {
    private PauseInInventory() {}

    static void add(ScreenEvent.Init.Post event) {
        var screen = event.getScreen();
        if (!(screen instanceof InventoryScreen || screen instanceof CreativeModeInventoryScreen)) return;
        // Next to EMI's two buttons in the bottom left corner.
        Button button = new Button(44, screen.height - 23, 20, 20, Component.empty(),
            pressed -> Minecraft.getInstance().setScreen(new PauseScreen(true)), supplier -> Component.literal("Game menu")) {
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
