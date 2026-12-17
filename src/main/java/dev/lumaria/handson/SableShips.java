package dev.lumaria.handson;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.PhysicsPipeline;
import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.FreeConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.physics.mass.MassData;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.platform.SableEventPlatform;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/** The only class that touches Sable: holding, lifting and shoving ships with VR hands. */
final class SableShips {
    private SableShips() {}

    /** Create's own handle pulls with this much force; strength 5 matches it. */
    private static final double HANDLE_FORCE = 120;
    private static final double HANDLE_STIFFNESS = 240, HANDLE_DAMPING = 30;
    /** At strength 5 a hand shoves a ship this heavy (in blocks of ordinary weight) as fast as it moves. */
    private static final double SHOVE_MASS = 20;
    private static final double HAND_RADIUS = 0.08;
    /** A player weighs as much as this many blocks of ordinary weight. */
    static final double PLAYER_MASS = 2;
    private static final double GRAVITY = 9.81;

    /** Server: the handle each hand of each player holds. */
    private static final Map<UUID, Map<InteractionHand, BlockPos>> HANDLES = new HashMap<>();
    /** Server: for a handle held by the crosshair, how far ahead of the eyes the pull aims. */
    private static final Map<UUID, Float> REACH = new HashMap<>();
    /** Server: joints made for this physics step, removed after it. */
    private static final List<PhysicsConstraintHandle> JOINTS = new ArrayList<>();
    /** Server: where each VR hand was last tick, to know how it moves. */
    private static final Map<UUID, Vec3[]> LAST = new HashMap<>();

    static void register() {
        SableEventPlatform.INSTANCE.onPhysicsTick(SableShips::beforeStep);
        SableEventPlatform.INSTANCE.onPostPhysicsTick((system, step) -> afterStep());
        NeoForge.EVENT_BUS.addListener(SableShips::shove);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            HANDLES.remove(event.getEntity().getUUID());
            REACH.remove(event.getEntity().getUUID());
            LAST.remove(event.getEntity().getUUID());
        });
    }

    static Ships.Anchor find(Level level, Vec3 hand, double radius) {
        Ships.Anchor found = null;
        BoundingBox3d near = new BoundingBox3d(hand.subtract(1, 1, 1), hand.add(1, 1, 1));
        for (SubLevel ship : Sable.HELPER.getAllIntersecting(level, near)) {
            if (ship.isRemoved()) continue;
            Vec3 local = ship.logicalPose().transformPositionInverse(hand);
            Surfaces.Touch touch = Surfaces.touch(level, local, radius);
            if (touch == null) continue;
            found = new Ships.Anchor(local, ship.getUniqueId(), touch.handle());
            if (touch.handle() != null) break;
        }
        return found;
    }

    static Vec3 world(Level level, UUID id, Vec3 local) {
        SubLevel ship = ship(level, id);
        return ship == null ? null : ship.logicalPose().transformPosition(local);
    }

    static Vec3 local(Level level, UUID id, Vec3 world) {
        SubLevel ship = ship(level, id);
        return ship == null ? null : ship.logicalPose().transformPositionInverse(world);
    }

    static UUID shipAt(Level level, BlockPos pos) {
        SubLevel ship = Sable.HELPER.getContaining(level, pos);
        return ship == null ? null : ship.getUniqueId();
    }

    static boolean standingOn(Entity entity, UUID id) {
        SubLevel on = Sable.HELPER.getTrackingSubLevel(entity);
        return on != null && id.equals(on.getUniqueId());
    }

    private static SubLevel ship(Level level, UUID id) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        SubLevel ship = container == null ? null : container.getSubLevel(id);
        return ship == null || ship.isRemoved() ? null : ship;
    }

    /** Server: a hand took hold of a handle, or let go of one (null). */
    static void holdHandle(ServerPlayer player, InteractionHand hand, BlockPos handle, float reach) {
        if (handle != null && reach > 0) REACH.put(player.getUUID(), reach);
        else if (hand == InteractionHand.MAIN_HAND) REACH.remove(player.getUUID());
        // Only one within reach, wherever its ship has got to.
        if (handle != null && Sable.HELPER.projectOutOfSubLevel(player.level(), Vec3.atCenterOf(handle))
            .distanceToSqr(player.getEyePosition()) > 36) {
            handle = null;
        }
        Map<InteractionHand, BlockPos> hands = HANDLES.computeIfAbsent(player.getUUID(), key -> new EnumMap<>(InteractionHand.class));
        if (handle == null) hands.remove(hand);
        else hands.put(hand, handle);
        if (hands.isEmpty()) HANDLES.remove(player.getUUID());
        else sendHeft(player, hands);
    }

    /** Tell the player's game how much of a pull moves them rather than the ship: the ship's share of the weight. */
    private static void sendHeft(ServerPlayer player, Map<InteractionHand, BlockPos> hands) {
        double heaviest = 0;
        for (BlockPos pos : hands.values()) {
            if (!(Sable.HELPER.getContaining(player.level(), pos) instanceof ServerSubLevel ship)) {
                heaviest = Double.POSITIVE_INFINITY;
                break;
            }
            MassData mass = ship.getMassTracker();
            heaviest = Math.max(heaviest, mass == null || mass.isInvalid() ? Double.POSITIVE_INFINITY : mass.getMass());
        }
        float share = Double.isInfinite(heaviest) ? 1f : (float) (heaviest / (heaviest + PLAYER_MASS));
        if (player.connection != null && player.connection.hasChannel(Hold.Heft.TYPE)) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, new Hold.Heft(share));
        }
    }

    /**
     * Before each physics step: one pull, as hard as the player's strength allows, between the hand
     * and the handle. With something under them to push from, the player stays put and only the ship
     * moves. Hanging, they are pulled too (their own game does that, by its share of the weight) and
     * their weight hangs on the ship, so whichever is heavier moves less.
     */
    private static void beforeStep(SubLevelPhysicsSystem system, double step) {
        ServerLevel level = system.getLevel();
        if (HANDLES.isEmpty()) return;
        PhysicsPipeline pipeline = system.getPipeline();
        for (var entry : HANDLES.entrySet()) {
            if (!(level.getPlayerByUUID(entry.getKey()) instanceof ServerPlayer player) || !player.isAlive()) continue;
            boolean hanging = !Ships.braced(player) && !player.getAbilities().flying;
            double force = HANDLE_FORCE * Stats.of(player).strengthScale();
            for (var held : entry.getValue().entrySet()) {
                BlockPos pos = held.getValue();
                if (!level.isLoaded(pos)) continue;
                BlockState state = level.getBlockState(pos);
                if (!state.is(Surfaces.HANDLES)) continue;
                if (!(Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel ship) || ship.isRemoved()) continue;
                if (standingOn(player, ship.getUniqueId())) continue;
                Float reach = held.getKey() == InteractionHand.MAIN_HAND ? REACH.get(player.getUUID()) : null;
                Vec3 hand = reach != null ? Hands.pointedAt(player, reach) : Hands.vrHand(player, held.getKey());
                if (hand == null) continue;
                Vec3 bar = Surfaces.handleCenter(pos, state);
                PhysicsConstraintHandle joint = pipeline.addConstraint(null, ship, new FreeConstraintConfiguration(
                    new Vector3d(hand.x, hand.y, hand.z), new Vector3d(bar.x, bar.y, bar.z), new Quaterniond()));
                if (joint == null) continue;
                for (ConstraintJointAxis axis : ConstraintJointAxis.LINEAR) {
                    joint.setMotor(axis, 0.0, HANDLE_STIFFNESS, HANDLE_DAMPING, true, force);
                }
                for (ConstraintJointAxis axis : ConstraintJointAxis.ANGULAR) {
                    joint.setMotor(axis, 0.0, 0.0, 4.5, true, force);
                }
                JOINTS.add(joint);
                if (hanging) {
                    Vector3d down = ship.logicalPose().transformNormalInverse(new Vector3d(0, -1, 0), new Vector3d());
                    pipeline.applyImpulse(ship, new Vector3d(bar.x, bar.y, bar.z),
                        down.mul(PLAYER_MASS * GRAVITY * step / entry.getValue().size()));
                }
            }
        }
    }

    private static void afterStep() {
        for (PhysicsConstraintHandle joint : JOINTS) joint.remove();
        JOINTS.clear();
    }

    /**
     * A VR hand moving into a ship shoves it at the point it touches, unless the player is standing
     * on that ship. A light ship is pushed along at the hand's speed; a heavier one less.
     */
    private static void shove(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !Hands.isVR(player) || player.isSpectator()) return;
        Vec3[] last = LAST.computeIfAbsent(player.getUUID(), key -> new Vec3[2]);
        ServerLevel level = player.serverLevel();
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        Map<InteractionHand, BlockPos> holding = HANDLES.getOrDefault(player.getUUID(), Map.of());
        if (!holding.isEmpty() && player.tickCount % 10 == 0) sendHeft(player, holding);
        for (InteractionHand hand : InteractionHand.values()) {
            Vec3 now = Hands.vrHand(player, hand);
            Vec3 before = last[hand.ordinal()];
            last[hand.ordinal()] = now;
            if (now == null || before == null || holding.containsKey(hand)) continue;
            Vec3 moved = now.subtract(before);
            double speed = moved.length();
            // Too slow to be a shove, or a jump that is a teleport.
            if (speed < 0.02 || speed > 1.5) continue;
            AABB reach = new AABB(now, now).inflate(HAND_RADIUS);
            for (SubLevel found : Sable.HELPER.getAllIntersecting(level, new BoundingBox3d(reach))) {
                if (!(found instanceof ServerSubLevel ship) || ship.isRemoved()) continue;
                if (standingOn(player, ship.getUniqueId())) continue;
                Vec3 local = ship.logicalPose().transformPositionInverse(now);
                if (Surfaces.touch(level, local, HAND_RADIUS) == null) continue;
                push(container, ship, local, moved.scale(20), Stats.of(player).strengthScale());
                break;
            }
        }
    }

    /** Bring the touched point up to the hand's speed (blocks a second), as far as strength allows. */
    private static void push(SubLevelContainer container, ServerSubLevel ship, Vec3 local, Vec3 handVelocity, double strength) {
        if (!(container instanceof dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer server)) return;
        Vector3d at = new Vector3d(local.x, local.y, local.z);
        Vector3d direction = ship.logicalPose().transformNormalInverse(
            new Vector3d(handVelocity.x, handVelocity.y, handVelocity.z).normalize(), new Vector3d());
        Vector3d pointVelocity = Sable.HELPER.getVelocity(ship.getLevel(), ship, at, new Vector3d());
        Vector3d worldDirection = new Vector3d(handVelocity.x, handVelocity.y, handVelocity.z).normalize();
        // Only the part of the hand's speed the ship does not already have.
        double gap = handVelocity.length() - pointVelocity.dot(worldDirection);
        if (gap <= 0) return;
        MassData mass = ship.getMassTracker();
        if (mass == null || mass.isInvalid()) return;
        double inverse = mass.getInverseNormalMass(at, direction);
        if (!(inverse > 0)) return;
        double heavy = 1 / inverse;
        double most = SHOVE_MASS * strength;
        double impulse = gap * Math.min(heavy, most);
        server.physicsSystem().getPipeline().applyImpulse(ship, at, direction.mul(impulse));
    }
}
