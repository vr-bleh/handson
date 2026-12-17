package dev.lumaria.handson;

import dev.lumaria.handson.api.DiscBody;
import dev.lumaria.handson.api.HandBody;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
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

    static void addLimbs(ServerPlayer player, Vec3 at, List<DiscBody.Ball> into, InteractionHand except) {
        VRPlayer vr = VisorAPI.server().getVRPlayer(player);
        if (vr == null || vr.getPoseData() == null) return;
        Vec3 head = vr.getPoseData().getHmd().getPositionVec3();
        for (HandType type : HandType.values()) {
            InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            if (hand == except) continue;
            Vec3 tracked = vr.getPoseData().getHand(type).getPositionVec3();
            if (tracked.distanceToSqr(at) > 1.5 || !(tracked.distanceTo(head) <= HandBody.FARTHEST)) continue;
            into.addAll(Hands.arm(player, hand, tracked));
        }
    }

    /** Where the hand is and which way it points, or null if the player is not in VR. */
    static Vec3[] handRay(ServerPlayer player, InteractionHand which) {
        VRPlayer vr = VisorAPI.server().getVRPlayer(player);
        Vec3 at = handPosition(player, which);
        if (at == null) return null;
        var pose = vr.getPoseData().getHand(which == InteractionHand.MAIN_HAND ? HandType.MAIN : HandType.OFFHAND);
        return new Vec3[] {at, pose.getDirectionVec3().normalize()};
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
