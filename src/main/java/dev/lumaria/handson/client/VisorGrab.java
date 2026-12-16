package dev.lumaria.handson.client;

import dev.lumaria.handson.Grip;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.api.Grabbable;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.VRStateMode;
import org.vmstudio.visor.api.client.events.input.ActionButtonVREvent;
import org.vmstudio.visor.api.common.HandType;
import org.vmstudio.visor.api.common.addon.VisorAddon;
import org.vmstudio.visor.api.common.eventbus.listener.VREventHandler;
import org.vmstudio.visor.api.common.eventbus.listener.VREventListener;
import org.vmstudio.visor.api.common.player.VRPose;
import org.joml.Quaternionf;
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
                Entity item = target(player, hand);
                if (item == null) return;
                claimed.add(hand);
                event.setCanceled(true);
                PacketDistributor.sendToServer(new Grip(offhand, item.getId()));
            }
        } else if (claimed.remove(hand)) {
            event.setCanceled(true);
            // Opening the grip lets go of whatever we were holding, at the speed the hand had.
            PacketDistributor.sendToServer(new Grip(offhand, Grip.LET_GO, speed(hand), spin(hand)));
        }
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
