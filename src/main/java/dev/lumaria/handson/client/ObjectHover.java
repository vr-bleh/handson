package dev.lumaria.handson.client;

import dev.lumaria.handson.PlacedItem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** A sparkle on a decoration (the spectral arrow's) or a frozen object (snow), only while you point at it. */
final class ObjectHover {
    private ObjectHover() {}

    static void tick(ClientTickEvent.Post event) {
        var game = Minecraft.getInstance();
        if (game.level == null || game.player == null || game.isPaused()) return;
        if (!(game.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof PlacedItem object)) return;
        if (!object.isDeco() && !object.isFrozen()) return;
        // One now and then: the spectral arrow's particle for a decoration, snow for a frozen one.
        if (game.level.getGameTime() % 8 != 0) return;
        var random = game.level.random;
        game.level.addParticle(object.isFrozen() ? ParticleTypes.SNOWFLAKE : ParticleTypes.INSTANT_EFFECT,
            object.getX() + (random.nextDouble() - 0.5) * 0.3, object.getY() + (random.nextDouble() - 0.3) * 0.25,
            object.getZ() + (random.nextDouble() - 0.5) * 0.3, 0, 0.01, 0);
    }
}
