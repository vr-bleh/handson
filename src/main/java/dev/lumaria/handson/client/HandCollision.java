package dev.lumaria.handson.client;

import dev.lumaria.handson.Profile;
import dev.lumaria.handson.api.HandBody;
import dev.lumaria.handson.api.PhysicsEntity;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.player.pose.PlayerPoseType;
import org.vmstudio.visor.api.common.HandType;
import org.vmstudio.visor.api.common.player.VRPose;

/** How far each of this player's hands is held back from the controller by what it is touching. */
public final class HandCollision {
    private static final Map<HandType, HandBody> BODIES = new EnumMap<>(HandType.class);
    private static final Map<HandType, Vec3> OFFSETS = new EnumMap<>(HandType.class);
    private static final Map<HandType, Long> LAST = new EnumMap<>(HandType.class);
    /** How fast a hand that was held back travels to catch up, in blocks a second. */
    private static final double CATCH_UP = 6;

    private HandCollision() {}

    /** As of the last frame drawn: add this to the controller position to get the hand's. */
    public static Vec3 offset(HandType hand) {
        return OFFSETS.getOrDefault(hand, Vec3.ZERO);
    }

    /** Work it out for the frame being drawn. */
    public static Vec3 update(HandType type) {
        long t = Profile.start();
        try {
            return compute(type);
        } finally {
            Profile.end("hand.collision", t);
        }
    }

    private static Vec3 compute(HandType type) {
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        if (player == null || local == null || player.isSpectator() || player.isPassenger()) return forget(type);
        var poses = local.getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return forget(type);
        VRPose pose = poses.getHand(type);
        Vec3 real = pose.getPositionVec3();
        if (!(real.distanceTo(poses.getHmd().getPositionVec3()) <= HandBody.FARTHEST)) return forget(type);
        Quaternionf turn = pose.getRotation().getNormalizedRotation(new Quaternionf());
        List<HandBody.Part> parts = HandBody.arm(turn);
        InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        PhysicsEntity held = PhysicsEntity.inHand(player, hand);
        if (held != null && !held.isGuided()) HandBody.addDisc(parts, turn, held.heldGrip(), held.shape());
        long now = System.nanoTime();
        double seconds = Math.min(0.05, (now - LAST.getOrDefault(type, now)) / 1.0e9);
        LAST.put(type, now);
        Vec3 head = poses.getHmd().getPositionVec3();
        Vector3d found = BODIES.computeIfAbsent(type, key -> new HandBody()).follow(HandBody.blocks(player.level()),
            new Vector3d(real.x, real.y, real.z), parts, CATCH_UP * seconds, new Vector3d(head.x, head.y - 0.3, head.z));
        Vec3 offset = new Vec3(found.x - real.x, found.y - real.y, found.z - real.z);

        // A tap in the controller as the hand meets something.
        if (offset.length() > 0.01 && offset(type).length() <= 0.004) {
            VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(type, 1500);
        }
        OFFSETS.put(type, offset);
        return offset;
    }

    private static Vec3 forget(HandType type) {
        BODIES.remove(type);
        OFFSETS.remove(type);
        LAST.remove(type);
        return Vec3.ZERO;
    }
}
