package dev.lumaria.handson.client;

import dev.lumaria.handson.Hold;
import dev.lumaria.handson.Ships;
import dev.lumaria.handson.Stats;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.VRStateMode;
import org.vmstudio.visor.api.common.HandType;

/**
 * Holding on to blocks, ships and Create Aeronautics handles with the grip, and pulling yourself
 * along by them. The hand stays where it took hold; move it and your body goes the other way.
 * Holding a ship's handle with your feet on something, you move the ship instead (the server does that).
 */
final class Climbing {
    /** How far beyond the hand's own size a surface can be and still be held. */
    private static final double REACH = 0.075 + 0.06;
    /** Further than this from where it held on, the hand has slipped off. */
    private static final double SLIP = 1.6;
    /** At speed 5, the fastest the body is pulled along, in blocks a tick. */
    private static final double PULL = 0.45;

    private final Map<HandType, Ships.Anchor> anchors = new EnumMap<>(HandType.class);

    Climbing() {
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    boolean holding(HandType type) {
        return anchors.containsKey(type);
    }

    /** Take hold of whatever the hand is touching. False if it touches nothing to hold. */
    boolean grab(LocalPlayer player, HandType type) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null || player.isPassenger()) return false;
        Vec3 controller = local.getPoseData().getHand(type).getPositionVec3();
        Vec3 hand = controller.add(HandCollision.offset(type));
        Ships.Anchor found = Ships.find(player.level(), hand, REACH);
        if (found == null) return false;
        // Held at the controller, so the hand stays exactly as it is, even if it is pressed into the surface.
        Ships.Anchor anchor = Ships.moved(player.level(), found, controller);
        if (anchor == null) return false;
        anchors.put(type, anchor);
        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(type, 2500);
        PacketDistributor.sendToServer(new Hold(type == HandType.OFFHAND, true, Optional.ofNullable(anchor.handle())));
        return true;
    }

    /** Let go. False if the hand was not holding anything. */
    boolean release(HandType type) {
        if (anchors.remove(type) == null) return false;
        PacketDistributor.sendToServer(new Hold(type == HandType.OFFHAND, false, Optional.empty()));
        return true;
    }

    /** Before the player moves: pull them so that each holding hand stays where it took hold. */
    private void tick(ClientTickEvent.Pre event) {
        if (anchors.isEmpty()) return;
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        VRStateMode state = VisorAPI.clientState().stateMode();
        if (player == null || local == null || local.getPoseData() == null || !player.isAlive() || player.isSpectator()
            || player.isPassenger() || (state != VRStateMode.ACTIVE && state != VRStateMode.FOCUSED)) {
            for (HandType type : HandType.values()) release(type);
            return;
        }
        Vec3 pull = Vec3.ZERO;
        int pulling = 0;
        for (HandType type : HandType.values()) {
            Ships.Anchor anchor = anchors.get(type);
            if (anchor == null) continue;
            Vec3 target = Ships.world(player.level(), anchor);
            Vec3 controller = local.getPoseData().getHand(type).getPositionVec3();
            if (target == null || target.distanceTo(controller) > SLIP) {
                release(type);
                continue;
            }
            if (movesShip(player, anchor)) continue;
            pull = pull.add(target.subtract(controller));
            pulling++;
        }
        if (pulling == 0) return;
        pull = pull.scale(1.0 / pulling);
        double fastest = PULL * Stats.mine().speedScale();
        if (pull.length() > fastest) pull = pull.scale(fastest / pull.length());
        // Gravity is taken off again after the move, so this is exactly how far they go.
        player.setDeltaMovement(pull);
        player.resetFallDistance();
    }

    /** A handle on a ship, held with something to push from: the hand drags the ship, not the body. */
    private static boolean movesShip(LocalPlayer player, Ships.Anchor anchor) {
        return anchor.handle() != null && anchor.ship() != null
            && (Ships.braced(player) || player.getAbilities().flying) && !Ships.standingOn(player, anchor.ship());
    }
}
