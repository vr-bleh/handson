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
import net.minecraft.world.phys.Vec3;

/**
 * A small loose object: it falls, bounces, slides to a stop, can be thrown, and can be pulled
 * through the air into a hand. The server moves it; clients only follow.
 */
public abstract class PhysicsEntity extends Entity {
    private static final EntityDataAccessor<Boolean> AIRBORNE =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.BOOLEAN);
    private static final double GRAVITY = 0.04;
    private static final int PULL_LIMIT_TICKS = 30;

    private UUID puller;
    private InteractionHand pullHand;
    private int pullTicks;

    private int lerpSteps;
    private double lerpX, lerpY, lerpZ;
    private boolean highlighted;

    protected PhysicsEntity(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(AIRBORNE, false);
    }

    /** True while flying or bouncing, for drawing a tumble. */
    public boolean isAirborne() {
        return entityData.get(AIRBORNE);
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
        setDeltaMovement(x * 0.99, y * 0.99, z * 0.99);
        entityData.set(AIRBORNE, !onGround() || y > 0.01);
    }

    @Override
    public void lerpTo(double x, double y, double z, float yRot, float xRot, int steps) {
        lerpX = x;
        lerpY = y;
        lerpZ = z;
        lerpSteps = Math.max(1, steps);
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
