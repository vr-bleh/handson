package dev.lumaria.handson.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.Tooltip;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** The game menu (pause) as a button on the inventory screen, beside its other buttons, so it does not need a controller button. */
final class PauseInInventory {
    private PauseInInventory() {}

    static void add(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof InventoryScreen || event.getScreen() instanceof CreativeModeInventoryScreen)) return;
        var screen = (AbstractContainerScreen<?>) event.getScreen();
        Button button = Button.builder(Component.literal("II"), pressed -> Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.PauseScreen(true)))
            .bounds(screen.getGuiLeft() + screen.getXSize() + 6, screen.getGuiTop() + 4, 20, 20)
            .tooltip(Tooltip.create(Component.literal("Game menu")))
            .build();
        event.addListener(button);
    }
}
