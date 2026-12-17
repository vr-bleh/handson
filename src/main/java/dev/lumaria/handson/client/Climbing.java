package dev.lumaria.handson.client;

import java.util.Set;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.SoundType;
import dev.lumaria.handson.Profile;
import dev.lumaria.handson.Hold;
import dev.lumaria.handson.Holds;
import org.vmstudio.visor.api.client.player.VRLocalPlayer;
import dev.lumaria.handson.ClimbRules;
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
 * Moving the body with the hands. Squeezing the grip on a rough wall holds you there, and moving your arm moves
 * you, until climbing tires your hands. Gripping a Create Aeronautics handle pulls you and the handle together: one
 * pull, shared by weight, unless you have something under you to push from, when only the ship moves.
 * (Pushing off walls was tried and taken out; the git tag with-wall-pushing has it.)
 */
final class Climbing {
    /** How far beyond the hand's own size a handle can be and still be held. */
    private static final double REACH = 0.075 + 0.06;
    /** Further than this from the handle, the hand has slipped off. */
    private static final double SLIP = 1.6;
    /** At speed 5, the fastest the body is pulled or pushed along, in blocks a tick. */
    private static final double FASTEST = 0.45;

    /** For the on-screen bar: what is left of the climbing stamina, 0 to 1. */
    static volatile float climbLeft = 1;
    static volatile boolean gripping, slippedNow;

    private final Map<HandType, Ships.Anchor> anchors = new EnumMap<>(HandType.class);
    /** Holds taken on a rough wall, where the hand was when it gripped. */
    private final Map<HandType, Vec3> holds = new EnumMap<>(HandType.class);
    /** What each held block sounds like, for the grab and for the slip. */
    private final Set<HandType> easy = EnumSet.noneOf(HandType.class);
    private final Map<HandType, SoundType> gripSounds = new EnumMap<>(HandType.class);
    /** How much of the climbing stamina is spent (blocks gained), and how long the hands stay slipped. */
    private double climbed;

    /** How far the body went up this tick, as it happened: the stamina is spent on that and nothing else. */
    private double rose;
    private double lastY = Double.NaN;
    private int slipped;

    Climbing() {
        NeoForge.EVENT_BUS.addListener(this::tick);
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
        BlockPos cell = Holds.surfaceCell(player.level(), touching, back.normalize());
        if (cell != null) {
            if (Holds.effortless(player.level(), cell)) easy.add(type);
            else easy.remove(type);
            SoundType sound = player.level().getBlockState(cell).getSoundType();
            gripSounds.put(type, sound);
            // The hand taking hold: a short knock of whatever it grabbed.
            player.level().playLocalSound(touching.x, touching.y, touching.z, sound.getHitSound(), SoundSource.PLAYERS,
                0.6f, 1.3f, false);
        }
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
            easy.remove(type);
            return true;
        }
        if (anchors.remove(type) == null) return false;
        PacketDistributor.sendToServer(new Hold(type == HandType.OFFHAND ? 1 : 0, false, Optional.empty()));
        return true;
    }

    /** Before the player moves. */
    private void tick(ClientTickEvent.Pre event) {
        long t = Profile.start();
        try {
            tickWork(event);
        } finally {
            Profile.end("climb.tick", t);
        }
    }

    private void tickWork(ClientTickEvent.Pre event) {
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        VRStateMode state = VisorAPI.clientState().stateMode();
        if (player == null || local == null || local.getPoseData() == null || !player.isAlive() || player.isSpectator()
            || player.isPassenger() || Minecraft.getInstance().screen != null
            || (state != VRStateMode.ACTIVE && state != VRStateMode.FOCUSED)) {
            for (HandType type : HandType.values()) release(type);
            holds.clear();
            return;
        }
        rose = Double.isNaN(lastY) ? 0 : player.getY() - lastY;
        lastY = player.getY();
        if (slipped > 0) slipped--;
        slippedNow = slipped > 0;
        gripping = !holds.isEmpty();
        climbLeft = (float) Math.max(0, 1 - climbed / ClimbRules.CLIMB);
        standing = player.onGround() ? standing + 1 : 0;
        if (player.onGround() && standing >= ClimbRules.SETTLED) climbed = 0;
        else if (holds.isEmpty() && !pressedOnAWall()) climbed = ClimbRules.climbed(climbed, 0, 0, false, player.onGround());
        if (!anchors.isEmpty() || !holds.isEmpty()) hang(player, type -> local.getPoseData().getHand(type).getPositionVec3());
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
                // A ladder or vine is made for climbing: it never tires the hands.
                if (!easy.contains(type)) gripping++;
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
        if (gripping == 0 && !holds.isEmpty()) {
            // Only on ladders and vines: the hands rest, whatever else they were doing.
            climbed = ClimbRules.climbed(climbed, 0, holds.size(), true, player.onGround());
        }
        if (gripping > 0) {
            // Pulling yourself up tires the hands; hanging still, held by the arms, rests them.
            // "Still" is loose: a hand pressed into the wall or a shaky controller must not count as moving.
            climbed = ClimbRules.climbed(climbed, rose > 0.004 ? rose : 0, gripping, pull.y < 0.012 && pull.length() < 0.06,
                player.onGround());
            if (ClimbRules.slips(climbed)) {
                for (HandType type : HandType.values()) {
                    if (holds.containsKey(type)) {
                        SoundType sound = gripSounds.get(type);
                        Vec3 at = holds.get(type);
                        if (sound != null && at != null) {
                            // Hands giving out: a low scrape of the same block, and a hard buzz.
                            player.level().playLocalSound(at.x, at.y, at.z, sound.getStepSound(), SoundSource.PLAYERS,
                                0.9f, 0.6f, false);
                        }
                        release(type);
                        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(type, 8000);
                    }
                }
                slipped = 30;
                return;
            }
        }
        // Gravity is taken off again after the move, so this is exactly how far they go.
        pull = standing(player, pull);
        player.setDeltaMovement(pull);
        player.resetFallDistance();
    }

    /** How long they have been on the ground, so a brush against a step does not count as standing. */
    private int standing;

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

    /** A handle on a ship, held with something to push from: the hand drags the ship, not the body. */
    private static boolean braced(LocalPlayer player, Ships.Anchor anchor) {
        return anchor.ship() != null && (Ships.braced(player) || player.getAbilities().flying)
            && !Ships.standingOn(player, anchor.ship());
    }
}
