package dev.lumaria.handson;

import dev.lumaria.handson.api.DiscBody;
import dev.lumaria.handson.api.HandBody;
import dev.lumaria.handson.api.PhysicsEntity;
import java.util.HashMap;
import java.util.Map;
import org.joml.Vector3d;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Where a player's hand is, with or without VR. */
public final class Hands {
    private Hands() {}

    public static boolean isVR(Player player) {
        return ModList.get().isLoaded("visor") && player instanceof ServerPlayer server && VisorHands.isVR(server);
    }

    /** The VR hands close enough to touch something, as balls. Only call this when Visor is there. */
    public static List<DiscBody.Ball> near(ServerLevel level, Vec3 at, UUID except, InteractionHand exceptHand) {
        List<DiscBody.Ball> balls = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || player.distanceToSqr(at) > 16) continue;
            // Only the hand that just let go is ignored: the other can catch it.
            VisorHands.addLimbs(player, at, balls, player.getUUID().equals(except) ? exceptHand : null);
        }
        return balls;
    }

    /**
     * Put a stack into an empty hand, and say whether it is really there. In VR the other hand is a
     * hotbar slot chosen through Visor; with none chosen, Visor silently throws away what is put in it.
     */
    public static boolean give(Player player, InteractionHand hand, ItemStack stack) {
        if (!player.getItemInHand(hand).isEmpty()) return false;
        player.setItemInHand(hand, stack);
        return !player.getItemInHand(hand).isEmpty();
    }

    /** How the hand is turned; without VR, the way the player faces. */
    public static Quaternionf rotation(ServerPlayer player, InteractionHand hand) {
        Quaternionf tracked = ModList.get().isLoaded("visor") ? VisorHands.handRotation(player, hand) : null;
        return tracked != null ? tracked : new Quaternionf().rotationY((float) Math.toRadians(-player.getYRot()));
    }

    private static final class Limb {
        final HandBody hand = new HandBody();
        long handTick = -1, armTick = -1;
        Vec3 at;
        Vector3d[] joints;
        final List<DiscBody.Ball> rods = new ArrayList<>();
    }

    private static final Map<UUID, Limb[]> LIMBS = new HashMap<>();

    private static Limb limb(ServerPlayer player, InteractionHand hand) {
        Limb[] both = LIMBS.computeIfAbsent(player.getUUID(), key -> new Limb[] {new Limb(), new Limb()});
        return both[hand.ordinal()];
    }

    /** A tracked hand, stopped at surfaces the same way the player sees it stop. Worked out once a tick. */
    static Vec3 stopped(ServerPlayer player, InteractionHand hand, Vec3 tracked) {
        long t = Profile.start();
        try {
            return stoppedWork(player, hand, tracked);
        } finally {
            Profile.end("server.hand", t);
        }
    }

    private static Vec3 stoppedWork(ServerPlayer player, InteractionHand hand, Vec3 tracked) {
        if (!(tracked.distanceTo(player.getEyePosition()) <= HandBody.FARTHEST)) return tracked;
        Limb limb = limb(player, hand);
        long tick = player.level().getGameTime();
        if (limb.handTick == tick) return limb.at;
        Quaternionf turn = rotation(player, hand);
        List<HandBody.Part> parts = HandBody.arm(turn);
        PhysicsEntity held = PhysicsEntity.inHand(player, hand);
        if (held != null && !held.isGuided()) HandBody.addDisc(parts, turn, held.heldGrip(), held.shape());
        Vec3 eye = player.getEyePosition();
        Vector3d found = limb.hand.follow(HandBody.blocks(player.level()),
            new Vector3d(tracked.x, tracked.y, tracked.z), parts, 0.3, new Vector3d(eye.x, eye.y - 0.3, eye.z));
        limb.at = new Vec3(found.x, found.y, found.z);
        limb.handTick = tick;
        return limb.at;
    }

    /** The hand and forearm, as rods that shove loose objects. */
    static List<DiscBody.Ball> arm(ServerPlayer player, InteractionHand hand, Vec3 tracked) {
        Limb limb = limb(player, hand);
        long tick = player.level().getGameTime();
        if (limb.armTick == tick) return limb.rods;
        Vec3 at = stopped(player, hand, tracked);
        Vector3f back = rotation(player, hand).transform(new Vector3f(0, 0, 0.3f));
        Vector3d fist = new Vector3d(at.x, at.y, at.z);
        Vector3d end = new Vector3d(fist).add(back.x, back.y, back.z);

        Vector3d[] now = {fist, end};
        Vector3d[] before = limb.armTick == tick - 1 ? limb.joints : now;
        limb.joints = now;
        limb.armTick = tick;
        Vector3d moved = new Vector3d(fist).sub(before[0]);
        Vector3d swung = new Vector3d(fist).add(end).sub(before[0]).sub(before[1]).mul(0.5);
        // A jump this big is a teleport or lost tracking, not a swipe.
        if (moved.lengthSquared() > 2) moved.zero();
        if (swung.lengthSquared() > 2) swung.zero();
        limb.rods.clear();
        limb.rods.add(new DiscBody.Ball(fist, 0.075, moved));
        limb.rods.add(new DiscBody.Ball(fist, end, 0.065, swung));
        return limb.rods;
    }

    /** Where a VR controller really is, or null if the player is not in VR. */
    public static Vec3 vrHand(ServerPlayer player, InteractionHand hand) {
        return ModList.get().isLoaded("visor") ? VisorHands.handPosition(player, hand) : null;
    }

    /** That far along the main hand's pointer in VR, else ahead of the eyes. */
    public static Vec3 pointedAt(ServerPlayer player, double distance) {
        Vec3[] ray = ModList.get().isLoaded("visor") ? VisorHands.handRay(player, InteractionHand.MAIN_HAND) : null;
        return ray != null ? ray[0].add(ray[1].scale(distance))
            : player.getEyePosition().add(player.getLookAngle().scale(distance));
    }

    /** Where the controller really is, without stopping at anything. */
    public static Vec3 tracked(ServerPlayer player, InteractionHand hand) {
        Vec3 real = ModList.get().isLoaded("visor") ? VisorHands.handPosition(player, hand) : null;
        return real != null ? real
            : player.getEyePosition().add(player.getViewVector(1f).scale(0.6)).add(0, -0.3, 0);
    }

    /** The tracked hand in VR, otherwise a spot just in front of the chest. */
    public static Vec3 position(ServerPlayer player, InteractionHand hand) {
        Vec3 tracked = ModList.get().isLoaded("visor") ? VisorHands.handPosition(player, hand) : null;
        return tracked != null ? stopped(player, hand, tracked)
            : player.getEyePosition().add(player.getViewVector(1f).scale(0.6)).add(0, -0.3, 0);
    }
}
