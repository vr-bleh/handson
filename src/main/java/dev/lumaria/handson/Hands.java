package dev.lumaria.handson;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

/** Where a player's hand is, with or without VR. */
public final class Hands {
    private Hands() {}

    public static boolean isVR(Player player) {
        return ModList.get().isLoaded("visor") && player instanceof ServerPlayer server && VisorHands.isVR(server);
    }

    /** The tracked hand in VR, otherwise a spot just in front of the chest. */
    public static Vec3 position(ServerPlayer player, InteractionHand hand) {
        Vec3 tracked = ModList.get().isLoaded("visor") ? VisorHands.handPosition(player, hand) : null;
        return tracked != null ? tracked
            : player.getEyePosition().add(player.getViewVector(1f).scale(0.6)).add(0, -0.3, 0);
    }
}
