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

/** Where a player's hand is, with or without VR. */
public final class Hands {
    private Hands() {}

    public static boolean isVR(Player player) {
        return ModList.get().isLoaded("visor") && player instanceof ServerPlayer server && VisorHands.isVR(server);
    }

    /** The VR hands close enough to touch something, as balls. Only call this when Visor is there. */
    public static List<DiscBody.Ball> near(ServerLevel level, Vec3 at, UUID except) {
        List<DiscBody.Ball> balls = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (player.getUUID().equals(except) || player.isSpectator() || player.distanceToSqr(at) > 16) continue;
            VisorHands.addBalls(player, at, balls);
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

    private record Solved(long tick, Vec3 at, HandBody body) {}

    private static final Map<UUID, Solved[]> SOLVED = new HashMap<>();

    /** A tracked hand, stopped at surfaces the same way the player sees it stop. Worked out once a tick. */
    static Vec3 stopped(ServerPlayer player, InteractionHand hand, Vec3 tracked) {
        Solved[] both = SOLVED.computeIfAbsent(player.getUUID(), key -> new Solved[2]);
        Solved last = both[hand.ordinal()];
        long tick = player.level().getGameTime();
        if (last != null && last.tick == tick) return last.at;
        HandBody body = last != null ? last.body : new HandBody();
        Quaternionf turn = rotation(player, hand);
        List<HandBody.Part> parts = HandBody.arm(turn);
        PhysicsEntity held = PhysicsEntity.inHand(player, hand);
        if (held != null) HandBody.addDisc(parts, turn, held.heldGrip());
        Vector3d found = body.follow(HandBody.blocks(player.level()),
            new Vector3d(tracked.x, tracked.y, tracked.z), parts);
        Vec3 at = new Vec3(found.x, found.y, found.z);
        both[hand.ordinal()] = new Solved(tick, at, body);
        return at;
    }

    /** The tracked hand in VR, otherwise a spot just in front of the chest. */
    public static Vec3 position(ServerPlayer player, InteractionHand hand) {
        Vec3 tracked = ModList.get().isLoaded("visor") ? VisorHands.handPosition(player, hand) : null;
        return tracked != null ? stopped(player, hand, tracked)
            : player.getEyePosition().add(player.getViewVector(1f).scale(0.6)).add(0, -0.3, 0);
    }
}
