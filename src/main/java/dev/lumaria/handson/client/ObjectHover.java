package dev.lumaria.handson.client;

import dev.lumaria.handson.PlacedItem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Sparkles on a decoration (green) or a frozen object (white snow), only while you point at it. */
final class ObjectHover {
    private ObjectHover() {}

    static void tick(ClientTickEvent.Post event) {
        var game = Minecraft.getInstance();
        if (game.level == null || game.player == null || game.isPaused()) return;
        if (!(game.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof PlacedItem object)) return;
        if (!object.isDeco() && !object.isFrozen()) return;
        if (game.level.getGameTime() % 3 != 0) return;
        var random = game.level.random;
        for (int i = 0; i < 2; i++) {
            game.level.addParticle(object.isFrozen() ? ParticleTypes.SNOWFLAKE : ParticleTypes.HAPPY_VILLAGER,
                object.getX() + (random.nextDouble() - 0.5) * 0.4, object.getY() + (random.nextDouble() - 0.3) * 0.3,
                object.getZ() + (random.nextDouble() - 0.5) * 0.4, 0, 0.01, 0);
        }
    }
}
