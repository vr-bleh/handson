package dev.lumaria.handson.api;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;

/**
 * Something a hand can grab. Put it on an entity and the grip, the aiming and the outline
 * work for it without any other code.
 */
public interface Grabbable {
    /** Checked on both sides: may this hand grab it right now? */
    boolean canGrab(Player player, InteractionHand hand);

    /** Server: the grip closed on it, either touching it or pointing at it from a distance. */
    void grab(ServerPlayer player, InteractionHand hand);

    /** The same, with where it was taken hold of; {@code grip} is null for a grab from a distance. */
    default void grab(ServerPlayer player, InteractionHand hand, HeldGrip grip) {
        grab(player, hand);
    }

    /** Server: that grip opened again while this had not reached the hand yet. */
    default void letGo(ServerPlayer player, InteractionHand hand) {}

    /** Client: outline it, because a hand would grab it. */
    void setHighlighted(boolean highlighted);
}
