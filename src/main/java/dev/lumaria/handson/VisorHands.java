package dev.lumaria.handson;

import dev.lumaria.handson.api.DiscBody;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.common.HandType;
import org.vmstudio.visor.api.common.player.VRPlayer;

/** The only class that touches Visor, so the mod also runs without it. */
final class VisorHands {
    private VisorHands() {}

    /** Where the player's active hand is, or null if they are not in VR. */
    static boolean isVR(ServerPlayer player) {
        return VisorAPI.server().getVRPlayer(player) != null;
    }

    /** How the hand is turned, or null if the player is not in VR. */
    static Quaternionf handRotation(ServerPlayer player, InteractionHand which) {
        VRPlayer vr = VisorAPI.server().getVRPlayer(player);
        if (vr == null || vr.getPoseData() == null) return null;
        HandType type = which == InteractionHand.MAIN_HAND ? HandType.MAIN : HandType.OFFHAND;
        return vr.getPoseData().getHand(type).getRotation().getNormalizedRotation(new Quaternionf());
    }

    private static final double HAND_RADIUS = 0.06;

    static void addBalls(ServerPlayer player, Vec3 at, List<DiscBody.Ball> into) {
        VRPlayer vr = VisorAPI.server().getVRPlayer(player);
        if (vr == null || vr.getPoseData() == null) return;
        for (HandType type : HandType.values()) {
            Vec3 now = vr.getPoseData().getHand(type).getPositionVec3();
            if (now.distanceToSqr(at) > 1) continue;
            Vec3 moved = vr.getPoseDataPrevious() == null ? Vec3.ZERO
                : now.subtract(vr.getPoseDataPrevious().getHand(type).getPositionVec3());
            // A jump this big is a teleport or lost tracking, not a swipe.
            if (moved.lengthSqr() > 2) moved = Vec3.ZERO;
            // It pushes from where the hand really is, stopped at any surface.
            now = Hands.stopped(player, type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, now);
            into.add(new DiscBody.Ball(new Vector3d(now.x, now.y, now.z), HAND_RADIUS,
                new Vector3d(moved.x, moved.y, moved.z)));
        }
    }

    static Vec3 activeHandPosition(ServerPlayer player) {
        VRPlayer vr = VisorAPI.server().getVRPlayer(player);
        return vr == null ? null : position(player, vr, vr.getActiveHand());
    }

    static Vec3 handPosition(ServerPlayer player, InteractionHand which) {
        VRPlayer vr = VisorAPI.server().getVRPlayer(player);
        return vr == null ? null : position(player, vr, which == InteractionHand.MAIN_HAND ? HandType.MAIN : HandType.OFFHAND);
    }

    private static Vec3 position(ServerPlayer player, VRPlayer vr, HandType type) {
        if (vr.getPoseData() == null) return null;
        Vec3 hand = vr.getPoseData().getHand(type).getPositionVec3();
        // A position far from the player means there is no usable tracking data.
        return hand.distanceToSqr(player.getEyePosition()) > 9 ? null : hand;
    }
}
