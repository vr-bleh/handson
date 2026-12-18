package dev.lumaria.handson.client;

import dev.lumaria.handson.Choice;
import dev.lumaria.handson.PlacedItem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** The menu of an object lying in the world: keep it as decoration, take it, or leave it to despawn like a dropped item. */
public final class ObjectScreen extends Screen {
    private final PlacedItem object;

    public ObjectScreen(PlacedItem object) {
        super(object.getItem().getHoverName());
        this.object = object;
    }

    @Override
    protected void init() {
        int x = width / 2 - 100;
        int y = height / 2 - 30;
        Component deco = Component.literal(object.isDeco() ? "Decoration: ON (stays forever)" : "Decoration: OFF (despawns like a drop)");
        Component freeze = Component.literal(object.isFrozen() ? "Frozen: ON (click to let it go)" : "Freeze it where it is");
        addRenderableWidget(Button.builder(deco, button -> {
            PacketDistributor.sendToServer(new Choice(object.getId(), Choice.TOGGLE_DECO));
            onClose();
        }).bounds(x, y, 200, 20).build());
        addRenderableWidget(Button.builder(freeze, button -> {
            PacketDistributor.sendToServer(new Choice(object.getId(), Choice.FREEZE));
            onClose();
        }).bounds(x, y + 26, 200, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Pick up"), button -> {
            PacketDistributor.sendToServer(new Choice(object.getId(), Choice.PICK_UP));
            onClose();
        }).bounds(x, y + 52, 200, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
            .bounds(x, y + 78, 200, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, height / 2 - 54, 0xFFFFFF);
    }
}
