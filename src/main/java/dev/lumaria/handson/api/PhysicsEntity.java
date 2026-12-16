package dev.lumaria.handson.api;

import dev.lumaria.handson.Hands;
import java.util.UUID;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * A small loose object: it falls, bounces, slides to a stop, can be thrown, and can be pulled
 * through the air into a hand. The server moves it; clients only follow.
 */
public abstract class PhysicsEntity extends Entity {
    private static final EntityDataAccessor<Boolean> AIRBORNE =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Quaternionf> ORIENTATION =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.QUATERNION);
    private static final double GRAVITY = 0.04;
    private static final int PULL_LIMIT_TICKS = 30;

    private UUID puller;
    private InteractionHand pullHand;
    private int pullTicks;

    private int lerpSteps;
    private double lerpX, lerpY, lerpZ;
    private boolean highlighted;

    /** How it is turning: the axis, scaled by radians per tick. */
    private final Vector3f spin = new Vector3f();
    private final Quaternionf shownBefore = new Quaternionf();
    private final Quaternionf shown = new Quaternionf();

    protected PhysicsEntity(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(AIRBORNE, false);
        builder.define(ORIENTATION, new Quaternionf());
    }

    /** True while flying or bouncing, for drawing a tumble. */
    public boolean isAirborne() {
        return entityData.get(AIRBORNE);
    }

    /** Set how it is turned and how it is turning, as when a hand lets go of it. */
    public void setTumble(Quaternionf orientation, Vector3f turning) {
        entityData.set(ORIENTATION, new Quaternionf(orientation).normalize());
        spin.set(turning);
    }

    /** Lie flat, facing the current yaw. */
    public void layFlat() {
        setTumble(flat(getYRot()), new Vector3f());
    }

    public static Quaternionf flat(float yaw) {
        return new Quaternionf().rotationY((float) Math.toRadians(-yaw)).rotateX((float) (Math.PI / 2));
    }

    public Quaternionf getOrientation() {
        return new Quaternionf(entityData.get(ORIENTATION));
    }

    /** Client: the orientation between the last two ticks, for drawing. */
    public Quaternionf getOrientation(float partialTick) {
        return new Quaternionf(shownBefore).slerp(shown, partialTick);
    }

    /** Start flying towards a hand. {@link #reachedHand} is called when it gets there. */
    public void pullTo(ServerPlayer player, InteractionHand hand) {
        puller = player.getUUID();
        pullHand = hand;
        pullTicks = 0;
    }

    public boolean isPulledBy(ServerPlayer player, InteractionHand hand) {
        return player.getUUID().equals(puller) && pullHand == hand;
    }

    /** Stop pulling. It keeps the speed it has and falls. */
    public void stopPull() {
        puller = null;
    }

    /** Server: a pull arrived at the hand. */
    protected abstract void reachedHand(ServerPlayer player, InteractionHand hand);

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            shownBefore.set(shown);
            shown.set(entityData.get(ORIENTATION));
            if (tickCount <= 1) shownBefore.set(shown);
            if (lerpSteps > 0) {
                setPos(getX() + (lerpX - getX()) / lerpSteps, getY() + (lerpY - getY()) / lerpSteps,
                    getZ() + (lerpZ - getZ()) / lerpSteps);
                lerpSteps--;
            }
            return;
        }
        Vec3 velocity = getDeltaMovement();
        if (puller != null) velocity = pullVelocity(velocity);
        if (isRemoved()) return;
        if (puller == null) velocity = velocity.add(0, -GRAVITY, 0);
        step(velocity);
    }

    private Vec3 pullVelocity(Vec3 velocity) {
        ServerPlayer player = level().getServer().getPlayerList().getPlayer(puller);
        // Mock players in tests are not in the player list, so fall back to the level.
        if (player == null && level().getPlayerByUUID(puller) instanceof ServerPlayer found) player = found;
        if (player == null || player.level() != level() || !player.isAlive() || ++pullTicks > PULL_LIMIT_TICKS) {
            stopPull();
            return velocity;
        }
        Vec3 to = Hands.position(player, pullHand).subtract(getBoundingBox().getCenter());
        double distance = to.length();
        if (distance < 0.4) {
            InteractionHand hand = pullHand;
            stopPull();
            reachedHand(player, hand);
            return Vec3.ZERO;
        }
        // Speed up on the way, without overshooting.
        return to.scale(Math.min(distance, 0.15 + pullTicks * 0.06) / distance);
    }

    private void step(Vec3 velocity) {
        Vec3 before = position();
        move(MoverType.SELF, velocity);
        Vec3 moved = position().subtract(before);

        double x = velocity.x, y = velocity.y, z = velocity.z;
        if (Math.abs(moved.x - x) > 1.0e-6) x = -x * 0.4;
        if (Math.abs(moved.z - z) > 1.0e-6) z = -z * 0.4;
        if (Math.abs(moved.y - y) > 1.0e-6) {
            y = y < -0.15 ? -y * 0.35 : 0;
            if (onGround()) {
                x *= 0.6;
                z *= 0.6;
            }
        }
        if (Math.abs(x) < 0.005) x = 0;
        if (Math.abs(z) < 0.005) z = 0;
        boolean airborne = !onGround() || y > 0.01;
        if (!airborne) {
            Vec3 slide = offTheEdge();
            if (slide != null) {
                x = slide.x;
                z = slide.z;
            }
        }
        setDeltaMovement(x * 0.99, y * 0.99, z * 0.99);
        entityData.set(AIRBORNE, airborne);
        if (airborne) turn(); else settle();
    }

    /** If its middle hangs over nothing, the way to slide so it drops off instead of floating. */
    private Vec3 offTheEdge() {
        if (supported(0, 0)) return null;
        Vec3 held = Vec3.ZERO;
        for (int i = -1; i <= 1; i++) {
            for (int k = -1; k <= 1; k++) {
                if (supported(i * 0.19, k * 0.19)) held = held.add(i, 0, k);
            }
        }
        return held.lengthSqr() < 0.1 ? null : held.normalize().scale(-0.06);
    }

    private boolean supported(double dx, double dz) {
        double px = getX() + dx, pz = getZ() + dz;
        return !level().noCollision(this, new AABB(px - 0.01, getY() - 0.1, pz - 0.01, px + 0.01, getY() - 0.001, pz + 0.01));
    }

    private void turn() {
        float angle = spin.length();
        if (angle < 1.0e-4f) return;
        Vector3f axis = new Vector3f(spin).div(angle);
        Quaternionf turned = new Quaternionf().rotationAxis(angle, axis.x, axis.y, axis.z).mul(getOrientation());
        entityData.set(ORIENTATION, turned.normalize());
        spin.mul(0.98f);
    }

    /** Fall flat, keeping the heading it landed with. */
    private void settle() {
        spin.zero();
        Quaternionf now = getOrientation();
        Vector3f face = now.transform(new Vector3f(0, 0, 1));
        Vector3f top = now.transform(new Vector3f(0, 1, 0));
        float side = face.y > 0 ? -1f : 1f;
        float yaw = getYRot();
        if (top.x * top.x + top.z * top.z > 0.04f) {
            yaw = (float) -Math.toDegrees(Math.atan2(side * top.x, side * top.z));
        }
        Quaternionf target = new Quaternionf().rotationY((float) Math.toRadians(-yaw)).rotateX(side * (float) (Math.PI / 2));
        if (Math.abs(now.dot(target)) > 0.9999f) return;
        setYRot(yaw);
        entityData.set(ORIENTATION, now.slerp(target, 0.5f));
    }

    @Override
    public void lerpTo(double x, double y, double z, float yRot, float xRot, int steps) {
        lerpX = x;
        lerpY = y;
        lerpZ = z;
        // Catch up in one tick. Smoothing over several makes a falling object trail behind.
        lerpSteps = 1;
        setRot(yRot, xRot);
    }

    public void setHighlighted(boolean highlighted) {
        this.highlighted = highlighted;
    }

    @Override
    public boolean isCurrentlyGlowing() {
        return highlighted || super.isCurrentlyGlowing();
    }

    @Override
    public boolean isPickable() {
        return !isRemoved();
    }
}
