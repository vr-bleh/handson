package dev.lumaria.handson.client;

import dev.lumaria.handson.HandsOn;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;

/** A plain on-screen read-out of climbing stamina and each hand's push, for finding out how they behave. */
@EventBusSubscriber(modid = HandsOn.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class StaminaBar {
    private static final int WIDE = 60, HIGH = 5;

    @SubscribeEvent
    static void layers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "stamina"), StaminaBar::draw);
    }

    private static void draw(GuiGraphics graphics, DeltaTracker delta) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.options.hideGui) return;
        int x = graphics.guiWidth() / 2 - WIDE / 2;
        int y = graphics.guiHeight() - 62;
        bar(graphics, x, y, WIDE, Climbing.climbLeft, Climbing.slippedNow ? 0xFFCC3333 : Climbing.gripping ? 0xFFEEBB22 : 0xFF44BB44);
        bar(graphics, x, y + HIGH + 2, WIDE / 2 - 1, Climbing.pushLeftOff, 0xFF4488DD);
        bar(graphics, x + WIDE / 2 + 1, y + HIGH + 2, WIDE / 2 - 1, Climbing.pushLeftMain, 0xFF4488DD);
        graphics.drawString(game.font, "climb", x + WIDE + 4, y - 2, 0xFFFFFFFF, true);
        graphics.drawString(game.font, "push L | R", x + WIDE + 4, y + HIGH + 1, 0xFFFFFFFF, true);
    }

    private static void bar(GuiGraphics graphics, int x, int y, int wide, float fill, int colour) {
        graphics.fill(x - 1, y - 1, x + wide + 1, y + HIGH + 1, 0xAA000000);
        graphics.fill(x, y, x + (int) (wide * Math.max(0, Math.min(1, fill))), y + HIGH, colour);
    }
}
