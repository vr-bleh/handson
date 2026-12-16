package dev.lumaria.handson.client;

import dev.lumaria.handson.Stats;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

/** Speed and strength, each 1 to 10. Saved when the menu closes. */
public final class StatsScreen extends Screen {
    private int speed, strength;

    public StatsScreen() {
        super(Component.translatable("screen.handson.stats"));
        Stats now = Stats.mine();
        speed = now.speed();
        strength = now.strength();
    }

    @Override
    protected void init() {
        int x = width / 2 - 100;
        int y = height / 2 - 40;
        addRenderableWidget(new StatSlider(x, y, "stat.handson.speed", speed, value -> speed = value));
        addRenderableWidget(new StatSlider(x, y + 26, "stat.handson.strength", strength, value -> strength = value));
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
            .bounds(x, y + 60, 200, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, height / 2 - 64, 0xFFFFFF);
    }

    @Override
    public void onClose() {
        PacketDistributor.sendToServer(new Stats(speed, strength));
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static final class StatSlider extends AbstractSliderButton {
        private final String key;
        private final IntConsumer changed;

        StatSlider(int x, int y, String key, int value, IntConsumer changed) {
            super(x, y, 200, 20, Component.empty(), toSlider(value));
            this.key = key;
            this.changed = changed;
            updateMessage();
        }

        private static double toSlider(int value) {
            return (value - Stats.MIN) / (double) (Stats.MAX - Stats.MIN);
        }

        private int stat() {
            return Mth.clamp((int) Math.round(value * (Stats.MAX - Stats.MIN)) + Stats.MIN, Stats.MIN, Stats.MAX);
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable(key, stat()));
        }

        @Override
        protected void applyValue() {
            changed.accept(stat());
        }
    }
}
