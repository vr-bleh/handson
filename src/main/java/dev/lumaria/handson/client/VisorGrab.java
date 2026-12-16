package dev.lumaria.handson.client;

import dev.lumaria.handson.Grip;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.api.DiscBody;
import dev.lumaria.handson.api.Grabbable;
import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.PhysicsEntity;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.VRStateMode;
import org.vmstudio.visor.api.client.events.input.ActionButtonVREvent;
import org.vmstudio.visor.api.server.VRServerSettings;
import org.vmstudio.visor.api.common.HandType;
import org.vmstudio.visor.api.common.addon.VisorAddon;
import org.vmstudio.visor.api.common.eventbus.listener.VREventHandler;
import org.vmstudio.visor.api.common.eventbus.listener.VREventListener;
import org.vmstudio.visor.api.common.player.VRPose;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Grabbing with the controller. The grip normally opens Visor's hotbar; it is only claimed
 * when the hand is empty and reaching for something {@link Grabbable}, or holds a placeable item.
 */
public final class VisorGrab implements VisorAddon, VREventListener {
    private static final double TOUCH = 0.35;
    private static final double REACH = 3.0;

    /** Hands whose grip press we claimed, so their release is ours too. */
    private final Set<HandType> claimed = EnumSet.noneOf(HandType.class);
    private final Set<Grabbable> outlined = new java.util.HashSet<>();
    /** The last few positions and angles of each hand, to know how it was moving when it let go. */
    private final Map<HandType, Deque<Vec3>> trail = new EnumMap<>(HandType.class);
    private final Map<HandType, Deque<Quaternionf>> angles = new EnumMap<>(HandType.class);

    /** Messages waiting for Visor to tell the server about a newly chosen hotbar slot. */
    private final Deque<Grip> waiting = new ArrayDeque<>();
    private int waitTicks;

    private void send(Grip grip) {
        if (waitTicks > 0 || !waiting.isEmpty()) waiting.addLast(grip);
        else PacketDistributor.sendToServer(grip);
    }

    /**
     * The other hand holds whichever hotbar slot Visor has for it, and sometimes that is none.
     * Choose an empty one; false if there is no room.
     */
    private boolean readyToHold(LocalPlayer player, HandType hand) {
        if (hand != HandType.OFFHAND || !VRServerSettings.isTwoHandedVR()) return true;
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null) return false;
        int slot = local.getOffhandSlot();
        int selected = player.getInventory().selected;
        if (slot >= 0 && slot != selected && player.getInventory().getItem(slot).isEmpty()) return true;
        for (int i = 0; i < 9; i++) {
            if (i != selected && player.getInventory().getItem(i).isEmpty()) {
                local.setOffhandSlot(i);
                waitTicks = 3;
                return true;
            }
        }
        return false;
    }

    static void register() {
        VisorAPI.registerAddon(new VisorGrab());
    }

    @Override
    public void onAddonLoad() {
        VisorAPI.eventBus().registerListener(this, this);
        VisorAPI.addonManager().getRegistries().itemPoses().registerComponent(new HeldDiscPose(this));
        NeoForge.EVENT_BUS.addListener(this::outline);
        com.mojang.logging.LogUtils.getLogger().info("Hands On: grip grabbing registered with Visor");
    }

    @Override
    public String getAddonId() {
        return HandsOn.MODID;
    }

    @Override
    public String getModId() {
        return HandsOn.MODID;
    }

    @Override
    public Component getAddonName() {
        return Component.literal("Hands On");
    }

    @VREventHandler
    public void onButton(ActionButtonVREvent event) {
        String id = event.getActionButton().getId();
        HandType hand = id.equals("hotbar_main") ? HandType.MAIN : id.equals("hotbar_offhand") ? HandType.OFFHAND : null;
        LocalPlayer player = Minecraft.getInstance().player;
        if (hand == null || player == null) return;
        InteractionHand mcHand = hand == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        boolean offhand = hand == HandType.OFFHAND;

        if (event.isPressEvent()) {
            if (Minecraft.getInstance().screen != null) return;
            if (player.getItemInHand(mcHand).is(HandsOn.PLACEABLE)) {
                claimed.add(hand);
                event.setCanceled(true);
            } else if (player.getItemInHand(mcHand).isEmpty()) {
                // Something in the other hand comes before anything lying around.
                Grip taken = fromOtherHand(player, offhand, hand);
                if (taken != null && readyToHold(player, hand)) {
                    claimed.add(hand);
                    event.setCanceled(true);
                    send(taken);
                    return;
                }
                Entity item = target(player, hand);
                if (item == null || !readyToHold(player, hand)) return;
                claimed.add(hand);
                event.setCanceled(true);
                send(closing(offhand, hand, item));
            }
        } else if (claimed.remove(hand)) {
            event.setCanceled(true);
            // Opening the grip lets go of whatever we were holding, at the speed the hand had.
            send(opening(offhand, hand, player.getItemInHand(mcHand)));
        }
    }

    /** Within this of its surface, a hand takes it where it is instead of by the usual grip. */
    private static final double IN_HAND = 0.25;

    /** The grab, with the grip exactly as it looks: the touched spot comes to the hand. */
    private Grip closing(boolean offhand, HandType type, Entity item) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null || !(item instanceof PhysicsEntity thing)) {
            return new Grip(offhand, item.getId());
        }
        VRPose pose = local.getPoseData().getHand(type);
        Vec3 hand = pose.getPositionVec3();
        Vec3 touched = thing.nearestPoint(hand, 1f);
        if (touched.distanceTo(hand) > IN_HAND) return new Grip(offhand, item.getId());
        Vec3 middle = thing.position().subtract(touched);
        HeldGrip grip = HeldGrip.from(middle.toVector3f(), thing.getOrientation(1f),
            pose.getRotation().getNormalizedRotation(new Quaternionf()));
        return new Grip(offhand, item.getId(), new Vector3f(), new Vector3f(),
            Optional.of(new Vec3(grip.offset())), grip.turn());
    }

    /** Taking what the other hand holds, if this hand is at it; null if it is not. */
    private Grip fromOtherHand(LocalPlayer player, boolean offhand, HandType type) {
        HandType other = type == HandType.MAIN ? HandType.OFFHAND : HandType.MAIN;
        ItemStack held = player.getItemInHand(other == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND);
        var local = VisorAPI.client().getVRLocalPlayer();
        if (!held.is(HandsOn.PLACEABLE) || local == null || local.getPoseData() == null) return null;

        VRPose holder = local.getPoseData().getHand(other);
        Quaternionf holderTurn = holder.getRotation().getNormalizedRotation(new Quaternionf());
        HeldGrip grip = held.getOrDefault(HandsOn.GRIP.get(), HeldGrip.byTheRim());
        Vec3 middle = holder.getPositionVec3().add(new Vec3(holderTurn.transform(new Vector3f(grip.offset()))));
        Quaternionf turned = holderTurn.mul(grip.turn(), new Quaternionf());

        DiscBody shape = DiscBody.disc();
        shape.position.set(middle.x, middle.y, middle.z);
        shape.orientation.set(turned);
        VRPose taker = local.getPoseData().getHand(type);
        Vec3 hand = taker.getPositionVec3();
        Vector3d point = shape.nearest(new Vector3d(hand.x, hand.y, hand.z));
        Vec3 touched = new Vec3(point.x, point.y, point.z);
        if (touched.distanceTo(hand) > IN_HAND) return null;

        HeldGrip mine = HeldGrip.from(middle.subtract(touched).toVector3f(), turned,
            taker.getRotation().getNormalizedRotation(new Quaternionf()));
        return new Grip(offhand, Grip.FROM_OTHER_HAND, new Vector3f(), new Vector3f(),
            Optional.of(new Vec3(mine.offset())), mine.turn());
    }

    /** Letting go: where the held object is on this screen, and how the hand was moving. */
    private Grip opening(boolean offhand, HandType type, ItemStack held) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) {
            return new Grip(offhand, Grip.LET_GO, speed(type), spin(type));
        }
        VRPose pose = local.getPoseData().getHand(type);
        Quaternionf hand = pose.getRotation().getNormalizedRotation(new Quaternionf());
        HeldGrip grip = held.getOrDefault(HandsOn.GRIP.get(), HeldGrip.byTheRim());
        Vec3 at = pose.getPositionVec3().add(new Vec3(hand.transform(new Vector3f(grip.offset()))));
        return new Grip(offhand, Grip.LET_GO, speed(type), spin(type), Optional.of(at), hand.mul(grip.turn()));
    }

    private Vector3f speed(HandType hand) {
        Deque<Vec3> points = trail.get(hand);
        if (points == null || points.size() < 2) return new Vector3f();
        return points.getLast().subtract(points.getFirst()).scale(1.0 / (points.size() - 1)).toVector3f();
    }

    private Vector3f spin(HandType hand) {
        Deque<Quaternionf> turns = angles.get(hand);
        if (turns == null || turns.size() < 2) return new Vector3f();
        Quaternionf change = new Quaternionf(turns.getLast()).mul(new Quaternionf(turns.getFirst()).conjugate());
        if (change.w < 0) change.set(-change.x, -change.y, -change.z, -change.w);
        Vector3f axis = new Vector3f(change.x, change.y, change.z);
        float length = axis.length();
        if (length < 1.0e-4f) return new Vector3f();
        float angle = 2f * (float) Math.atan2(length, change.w);
        return axis.mul(angle / length / (turns.size() - 1));
    }

    /** What a hand would grab: something it is touching, else what it points at. */
    private Entity target(LocalPlayer player, HandType type) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return null;
        VRPose pose = local.getPoseData().getHand(type);
        Vec3 from = pose.getPositionVec3();
        Vec3 aim = pose.getDirectionVec3().normalize();
        InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        Entity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity item : player.level().getEntities(player, new AABB(from, from).inflate(REACH),
                entity -> entity instanceof Grabbable grabbable && grabbable.canGrab(player, hand))) {
            Vec3 to = item.getBoundingBox().getCenter().subtract(from);
            double distance = to.length();
            double score;
            if (distance <= TOUCH) {
                score = distance;
            } else {
                double along = to.dot(aim);
                double off = to.subtract(aim.scale(along)).length();
                if (along <= 0 || distance > REACH || off > 0.1 + along * 0.1) continue;
                score = 10 + off / along;
            }
            if (score < bestScore) {
                best = item;
                bestScore = score;
            }
        }
        return best;
    }

    private void outline(ClientTickEvent.Post tick) {
        if (waitTicks > 0) {
            waitTicks--;
        } else {
            while (!waiting.isEmpty()) PacketDistributor.sendToServer(waiting.removeFirst());
        }

        outlined.forEach(item -> item.setHighlighted(false));
        outlined.clear();
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        VRStateMode state = VisorAPI.clientState().stateMode();
        if (player == null || local == null || local.getPoseData() == null
            || (state != VRStateMode.ACTIVE && state != VRStateMode.FOCUSED)) {
            trail.clear();
            angles.clear();
            return;
        }
        for (HandType type : HandType.values()) {
            Deque<Vec3> points = trail.computeIfAbsent(type, key -> new ArrayDeque<>());
            points.addLast(local.getPoseData().getHand(type).getPositionVec3());
            if (points.size() > 4) points.removeFirst();
            Deque<Quaternionf> turns = angles.computeIfAbsent(type, key -> new ArrayDeque<>());
            turns.addLast(local.getPoseData().getHand(type).getRotation().getNormalizedRotation(new Quaternionf()));
            if (turns.size() > 4) turns.removeFirst();
            if (target(player, type) instanceof Grabbable item) {
                item.setHighlighted(true);
                outlined.add(item);
            }
        }
    }
}
