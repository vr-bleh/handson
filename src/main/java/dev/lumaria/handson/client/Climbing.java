package dev.lumaria.handson.client;

import dev.lumaria.handson.Hold;
import dev.lumaria.handson.Holds;
import org.vmstudio.visor.api.client.player.VRLocalPlayer;
import dev.lumaria.handson.PushRules;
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

    /** For the on-screen bars: what is left of the climbing stamina and of each hand's push, 0 to 1. */
    static volatile float climbLeft = 1, pushLeftMain = 1, pushLeftOff = 1;
    static volatile boolean gripping, slippedNow;

    private final Map<HandType, Ships.Anchor> anchors = new EnumMap<>(HandType.class);
    /** Holds taken on a rough wall, where the hand was when it gripped. */
    private final Map<HandType, Vec3> holds = new EnumMap<>(HandType.class);
    /** How much of the climbing stamina is spent (blocks gained), and how long the hands stay slipped. */
    private double climbed;
    /** Ticks after letting go of a hold in which pushing off is not allowed, so a push cannot catch a fall. */
    private int pushLock;

    /** How far the body went up this tick, as it happened: the stamina is spent on that and nothing else. */
    private double rose;
    private double lastY = Double.NaN;
    private int slipped;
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
        if (found == null || found.handle() == null) return grabWall(player, local, type);
        // Held at the controller, so the hand stays exactly as it is.
        Ships.Anchor anchor = Ships.moved(player.level(), found, controller);
        if (anchor == null) return false;
        anchors.put(type, anchor);
        Hold.Heft.mine = 1f;
        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(type, 2500);
        PacketDistributor.sendToServer(new Hold(type == HandType.OFFHAND ? 1 : 0, true, Optional.of(anchor.handle())));
        return true;
    }

    /** Take hold of a rough wall the hand is pressed against: it has to be pressed in, and have something to hold. */
    private boolean grabWall(LocalPlayer player, VRLocalPlayer local, HandType type) {
        if (slipped > 0 || player.isPassenger()) return false;
        Vec3 back = HandCollision.offset(type);
        if (back.length() < 0.004) return false;
        var drawn = local.getPoseData(PlayerPoseType.RENDER);
        if (drawn == null) return false;
        Vec3 touching = drawn.getHand(type).getPositionVec3().add(back);
        if (!Holds.rough(player.level(), touching, back.normalize())) return false;
        holds.put(type, touching);
        contacts.remove(type);
        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(type, 2500);
        return true;
    }

    /** Hands on a surface in the air are not resting. */
    private boolean pressedOnAWall() {
        return against(HandType.MAIN) || against(HandType.OFFHAND);
    }

    /** Whether the hand is pressed against something, so its grip is for holding on and not for the menu. */
    boolean against(HandType type) {
        return HandCollision.offset(type).length() >= 0.004;
    }

    /** Let go. False if the hand was not holding anything. */
    boolean release(HandType type) {
        if (holds.remove(type) != null) {
            pushLock = Math.max(pushLock, 12);
            return true;
        }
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
            contacts.clear();
            holds.clear();
            setPushing(false);
            return;
        }
        rose = Double.isNaN(lastY) ? 0 : player.getY() - lastY;
        lastY = player.getY();
        if (slipped > 0) slipped--;
        slippedNow = slipped > 0;
        gripping = !holds.isEmpty();
        climbLeft = (float) Math.max(0, 1 - climbed / PushRules.CLIMB);
        pushLeftMain = (float) Math.max(0, 1 - spent.getOrDefault(HandType.MAIN, 0.0) / PushRules.BUDGET);
        pushLeftOff = (float) Math.max(0, 1 - spent.getOrDefault(HandType.OFFHAND, 0.0) / PushRules.BUDGET);
        if (player.onGround() && standing >= PushRules.SETTLED) climbed = 0;
        else if (holds.isEmpty() && !pressedOnAWall()) climbed = PushRules.climbed(climbed, 0, 0, false, player.onGround());
        if (!anchors.isEmpty() || !holds.isEmpty()) hang(player, type -> local.getPoseData().getHand(type).getPositionVec3());
        pushOff(player);
    }

    /** Pull the player towards each handle they hang from, by the share of the pull that moves them. */
    private void hang(LocalPlayer player, java.util.function.Function<HandType, Vec3> controllers) {
        Vec3 pull = Vec3.ZERO;
        int pulling = 0;
        int gripping = 0;
        for (HandType type : HandType.values()) {
            Vec3 hold = holds.get(type);
            if (hold != null) {
                Vec3 controller = controllers.apply(type);
                if (hold.distanceTo(controller) > SLIP) {
                    release(type);
                    continue;
                }
                pull = pull.add(hold.subtract(controller));
                pulling++;
                gripping++;
                continue;
            }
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
        if (gripping > 0) {
            // Pulling yourself up tires the hands; hanging still, held by the arms, rests them.
            // "Still" is loose: a hand pressed into the wall or a shaky controller must not count as moving.
            climbed = PushRules.climbed(climbed, rose > 0.004 ? rose : 0, gripping, pull.y < 0.012 && pull.length() < 0.06,
                player.onGround());
            if (PushRules.slips(climbed)) {
                for (HandType type : HandType.values()) {
                    if (holds.containsKey(type)) {
                        release(type);
                        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(type, 8000);
                    }
                }
                slipped = 30;
                pushLock = 30;
                return;
            }
        }
        // Gravity is taken off again after the move, so this is exactly how far they go.
        pull = standing(player, pull);
        player.setDeltaMovement(pull);
        player.resetFallDistance();
    }

    /** Where a hand met a surface, which way the surface faces, and the last few moves it made of the body. */
    private static final class Contact {
        final Vec3 at, normal;
        int age;
        final java.util.ArrayDeque<Vec3> recent = new java.util.ArrayDeque<>();

        Contact(Vec3 at, Vec3 normal) {
            this.at = at;
            this.normal = normal;
        }
    }

    private final Map<HandType, Contact> contacts = new EnumMap<>(HandType.class);
    /** Pulled this far off the surface, the hand has left it. */
    private static final double LIFTED = 0.03;
    /** Dragged this far along the surface, the hand has slipped. */
    private static final double SLID = 0.6;
    /** Leaving a surface slower than this (blocks a tick), you stop instead of drifting off. */
    private static final double FLING = 0.12;
    /** A shove sends you off this many times as fast as the push itself moved you. */
    private static final double SHOVE = 1.0;

    /**
     * A hand pressed on a surface sticks where it touched, like a palm with grip: push into it and the
     * body goes back, drag along it (in the air) and the body goes the other way. Nothing carries on
     * afterwards unless the hand came away with a real shove.
     */
    /** What is left of each hand's push; a hand not listed has all of it. */
    private final Map<HandType, Double> spent = new EnumMap<>(HandType.class);
    /** How long they have been on the ground, so a brush against a step does not count as standing. */
    private int standing;

    private void pushOff(LocalPlayer player) {
        standing = player.onGround() ? standing + 1 : 0;
        if (pushLock > 0) {
            pushLock--;
            contacts.clear();
            setPushing(false);
            return;
        }
        if (PushRules.refills(standing, player.isInWater(), player.onClimbable(), !anchors.isEmpty(),
                player.getAbilities().flying)) {
            spent.clear();
        }
        var vr = VisorAPI.client().getVRLocalPlayer();
        var drawn = vr.getPoseData(PlayerPoseType.RENDER);
        if (drawn == null) return;
        Vec3 sum = Vec3.ZERO;
        int pressing = 0;
        Vec3 fling = null;
        for (HandType type : HandType.values()) {
            InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            PhysicsEntity held = PhysicsEntity.inHand(player, hand);
            if (anchors.containsKey(type) || holds.containsKey(type) || (held != null && held.isGuided())) {
                contacts.remove(type);
                continue;
            }
            Vec3 controller = vr.getPoseData().getHand(type).getPositionVec3();
            Contact contact = contacts.get(type);
            if (contact == null) {
                Vec3 back = HandCollision.offset(type);
                if (back.length() < PRESSED) continue;
                Vec3 touching = drawn.getHand(type).getPositionVec3().add(back);
                // Only while it is against something, not while it is catching up after being held back.
                if (Surfaces.touch(player.level(), touching, 0.075 + 0.02) == null) continue;
                contact = new Contact(touching, back.normalize());
                contacts.put(type, contact);
            }
            Vec3 need = contact.at.subtract(controller);
            // Breaking a block with the hand on it is not a push; give the player a moment to show they are.
            if (breaking(player)) {
                contact.age = 0;
                continue;
            }
            if (contact.age < GRACE) {
                contact.age++;
                continue;
            }
            // As far as the hand is pressed past the surface, the body is pushed back out: that is the whole push.
            double depth = need.dot(contact.normal);
            Vec3 along = need.subtract(contact.normal.scale(depth));
            if (depth < -LIFTED || along.length() > SLID) {
                contacts.remove(type);
                if (depth < -LIFTED) fling = average(contact.recent);
                continue;
            }
            // Only ever pushed away from the surface, never along it: dragging a hand over a wall must not move
            // you, or a wall can be climbed by alternating strokes. And only so far in all, until you stand again.
            double left = PushRules.BUDGET - spent.getOrDefault(type, 0.0);
            double give = PushRules.allowed(depth, left);
            if (give <= 0) continue;
            spent.merge(type, give, Double::sum);
            Vec3 move = contact.normal.scale(give);
            contact.recent.addLast(move);
            if (contact.recent.size() > 3) contact.recent.removeFirst();
            sum = sum.add(move);
            pressing++;
        }
        setPushing(pressing > 0);
        double fastest = FASTEST * Stats.mine().speedScale();
        if (pressing == 0) {
            if (fling != null) {
                // A shove sends you off; easing off just lets go.
                fling = fling.scale(SHOVE);
                if (fling.length() > fastest) fling = fling.scale(fastest / fling.length());
                player.setDeltaMovement(fling.length() > FLING ? fling : new Vec3(0, Math.min(0, player.getDeltaMovement().y), 0));
            }
            return;
        }
        Vec3 move = sum.scale(1.0 / pressing);
        if (move.length() > fastest) move = move.scale(fastest / move.length());
        // Exactly this far this tick: gravity is taken off again after the move.
        move = standing(player, move);
        player.setDeltaMovement(PushRules.pushed(player.getDeltaMovement(), move));
        player.resetFallDistance();
    }

    /**
     * The move, unless it would carry you into a gap too low to stand in: there the game forces you to crawl,
     * which shrinks you and shifts the view in the middle of a climb. Up there you stop short instead; with the
     * up part left out first, so you can still slide along. Already squeezed in, you are left to get out.
     */
    private static Vec3 standing(LocalPlayer player, Vec3 move) {
        var level = player.level();
        var size = player.getDimensions(net.minecraft.world.entity.Pose.STANDING);
        if (!level.noCollision(player, size.makeBoundingBox(player.position()))) return move;
        if (level.noCollision(player, size.makeBoundingBox(player.position().add(move)))) return move;
        Vec3 level_ = new Vec3(move.x, Math.min(move.y, 0), move.z);
        if (level.noCollision(player, size.makeBoundingBox(player.position().add(level_)))) return level_;
        return new Vec3(0, Math.min(move.y, 0), 0);
    }

    /** Ticks a hand must have been on a surface, without the player trying to break it, before it pushes. */
    private static final int GRACE = 4;

    private static boolean breaking(LocalPlayer player) {
        var game = Minecraft.getInstance();
        return game.options.keyAttack.isDown() || game.gameMode != null && game.gameMode.isDestroying();
    }

    private static Vec3 average(java.util.Deque<Vec3> moves) {
        Vec3 sum = Vec3.ZERO;
        for (Vec3 move : moves) sum = sum.add(move);
        return moves.isEmpty() ? Vec3.ZERO : sum.scale(1.0 / moves.size());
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
