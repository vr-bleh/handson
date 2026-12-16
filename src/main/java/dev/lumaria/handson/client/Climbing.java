package dev.lumaria.handson.client;

import dev.lumaria.handson.Hold;
import dev.lumaria.handson.Ships;
import dev.lumaria.handson.Stats;
import dev.lumaria.handson.Surfaces;
import dev.lumaria.handson.api.PhysicsEntity;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.VRStateMode;
import org.vmstudio.visor.api.client.player.pose.PlayerPoseType;
import org.vmstudio.visor.api.common.HandType;

/**
 * Moving the body with the hands. Pushing a hand into a wall or the top of a block pushes you the
 * other way, and you keep that speed when the hand comes away, so you can shove off walls and climb by
 * pushing down on ledges. Gripping a Create Aeronautics handle pulls you and the handle together: one
 * pull, shared by weight, unless you have something under you to push from, when only the ship moves.
 */
final class Climbing {
    /** How far beyond the hand's own size a handle can be and still be held. */
    private static final double REACH = 0.075 + 0.06;
    /** Further than this from the handle, the hand has slipped off. */
    private static final double SLIP = 1.6;
    /** At speed 5, the fastest the body is pulled or pushed along, in blocks a tick. */
    private static final double FASTEST = 0.45;
    /** A hand held back this far by a surface is pushing on it. */
    private static final double PRESSED = 0.01;

    private final Map<HandType, Ships.Anchor> anchors = new EnumMap<>(HandType.class);
    private boolean pushing;

    Climbing() {
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    boolean holding(HandType type) {
        return anchors.containsKey(type);
    }

    /** Take hold of the handle the hand is at. False if there is none. */
    boolean grab(LocalPlayer player, HandType type) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null || player.isPassenger()) return false;
        Vec3 controller = local.getPoseData().getHand(type).getPositionVec3();
        Vec3 hand = controller.add(HandCollision.offset(type));
        Ships.Anchor found = Ships.find(player.level(), hand, REACH);
        if (found == null || found.handle() == null) return false;
        // Held at the controller, so the hand stays exactly as it is.
        Ships.Anchor anchor = Ships.moved(player.level(), found, controller);
        if (anchor == null) return false;
        anchors.put(type, anchor);
        Hold.Heft.mine = 1f;
        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(type, 2500);
        PacketDistributor.sendToServer(new Hold(type == HandType.OFFHAND ? 1 : 0, true, Optional.of(anchor.handle())));
        return true;
    }

    /** Let go. False if the hand was not holding anything. */
    boolean release(HandType type) {
        if (anchors.remove(type) == null) return false;
        PacketDistributor.sendToServer(new Hold(type == HandType.OFFHAND ? 1 : 0, false, Optional.empty()));
        return true;
    }

    /** Before the player moves. */
    private void tick(ClientTickEvent.Pre event) {
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        VRStateMode state = VisorAPI.clientState().stateMode();
        if (player == null || local == null || local.getPoseData() == null || !player.isAlive() || player.isSpectator()
            || player.isPassenger() || Minecraft.getInstance().screen != null
            || (state != VRStateMode.ACTIVE && state != VRStateMode.FOCUSED)) {
            for (HandType type : HandType.values()) release(type);
            setPushing(false);
            return;
        }
        if (!anchors.isEmpty()) hang(player, type -> local.getPoseData().getHand(type).getPositionVec3());
        pushOff(player);
    }

    /** Pull the player towards each handle they hang from, by the share of the pull that moves them. */
    private void hang(LocalPlayer player, java.util.function.Function<HandType, Vec3> controllers) {
        Vec3 pull = Vec3.ZERO;
        int pulling = 0;
        for (HandType type : HandType.values()) {
            Ships.Anchor anchor = anchors.get(type);
            if (anchor == null) continue;
            Vec3 target = Ships.world(player.level(), anchor);
            Vec3 controller = controllers.apply(type);
            if (target == null || target.distanceTo(controller) > SLIP) {
                release(type);
                continue;
            }
            if (braced(player, anchor)) continue;
            double share = anchor.ship() == null ? 1 : Hold.Heft.mine;
            pull = pull.add(target.subtract(controller).scale(share));
            pulling++;
        }
        if (pulling == 0) return;
        pull = pull.scale(1.0 / pulling);
        double fastest = FASTEST * Stats.mine().speedScale();
        if (pull.length() > fastest) pull = pull.scale(fastest / pull.length());
        // Gravity is taken off again after the move, so this is exactly how far they go.
        player.setDeltaMovement(pull);
        player.resetFallDistance();
    }

    /** Hands pressed into surfaces push the body back out, and it keeps going. */
    private void pushOff(LocalPlayer player) {
        var poses = VisorAPI.client().getVRLocalPlayer().getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return;
        Vec3 push = Vec3.ZERO;
        int pressing = 0;
        for (HandType type : HandType.values()) {
            if (anchors.containsKey(type)) continue;
            InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            PhysicsEntity held = PhysicsEntity.inHand(player, hand);
            if (held != null && held.isGuided()) continue;
            Vec3 back = HandCollision.offset(type);
            if (back.length() < PRESSED) continue;
            // Only while it is against something, not while it is catching up after being held back.
            Vec3 drawn = poses.getHand(type).getPositionVec3().add(back);
            if (Surfaces.touch(player.level(), drawn, 0.075 + 0.02) == null) continue;
            push = push.add(back);
            pressing++;
        }
        setPushing(pressing > 0);
        if (pressing == 0) return;
        push = push.scale(1.0 / pressing);
        double fastest = FASTEST * Stats.mine().speedScale();
        if (push.length() > fastest) push = push.scale(fastest / push.length());
        Vec3 away = push.normalize();
        Vec3 motion = player.getDeltaMovement();
        double along = motion.dot(away);
        // Moving away from the surface at least as fast as the hand pushes; sideways motion is kept.
        double wanted = Math.max(along, push.length());
        player.setDeltaMovement(motion.add(away.scale(wanted - along)));
        player.resetFallDistance();
    }

    private void setPushing(boolean now) {
        if (now == pushing) return;
        pushing = now;
        if (Minecraft.getInstance().getConnection() != null) {
            PacketDistributor.sendToServer(new Hold(Hold.PUSHING, now, Optional.empty()));
        }
    }

    /** A handle on a ship, held with something to push from: the hand drags the ship, not the body. */
    private static boolean braced(LocalPlayer player, Ships.Anchor anchor) {
        return anchor.ship() != null && (Ships.braced(player) || player.getAbilities().flying)
            && !Ships.standingOn(player, anchor.ship());
    }
}
