package dev.lumaria.handson.api;

import dev.lumaria.handson.Hands;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * A small loose object with rigid-body physics ({@link DiscBody}): it can be thrown, and pulled
 * through the air into a hand. The server moves it; clients only follow.
 */
public abstract class PhysicsEntity extends Entity {
    private static final EntityDataAccessor<Boolean> AIRBORNE =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Quaternionf> ORIENTATION =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.QUATERNION);
    /** Ticks of lying still before it stops being simulated. */
    private static final int SETTLE_TICKS = 8;
    private static final int PULL_LIMIT_TICKS = 30;

    private UUID puller;
    private InteractionHand pullHand;
    private int pullTicks;

    private int lerpSteps;
    private int unheard;
    private double lerpX, lerpY, lerpZ;
    private boolean highlighted;

    /** The shape and motion, only simulated on the server. An oval the size of a disc item. */
    private final DiscBody body = DiscBody.disc();
    private int stillTicks;
    private boolean asleep;
    /** Extra things pushing it this tick only. */
    private final List<DiscBody.Ball> touches = new ArrayList<>();
    /** Hands that just let go of it do not knock it for a few ticks. */
    private UUID releasedBy;
    private int releasedTicks;
    /** The blocks it was resting against, to wake up when they change. */
    private final Map<BlockPos, BlockState> restingOn = new HashMap<>();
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
        body.spin.set(turning);
        wake();
    }

    /** Stand it on its rim if it was let go of gently and nearly upright. */
    public void standIfNearlyUpright() {
        body.orientation.set(getOrientation());
        body.velocity.set(getDeltaMovement().x, getDeltaMovement().y, getDeltaMovement().z);
        if (body.standIfNearlyUpright()) {
            entityData.set(ORIENTATION, body.orientation.get(new Quaternionf()));
            setDeltaMovement(Vec3.ZERO);
        }
    }

    /** Shove it with something round for one tick. Players' VR hands do this by themselves. */
    public void touch(DiscBody.Ball ball) {
        touches.add(ball);
    }

    /** Stop this player's hands bumping it for a moment, as when they have just let go. */
    public void justReleasedBy(ServerPlayer player) {
        releasedBy = player.getUUID();
        releasedTicks = 8;
    }

    /** The point of its surface closest to somewhere. */
    public Vec3 nearestPoint(Vec3 to, float partialTick) {
        DiscBody shape = new DiscBody(body.halfWidth, body.halfHeight, body.halfThickness);
        shape.position.set(getX(), getY(), getZ());
        shape.orientation.set(level().isClientSide ? getOrientation(partialTick) : getOrientation()).normalize();
        Vector3d point = shape.nearest(new Vector3d(to.x, to.y, to.z));
        return new Vec3(point.x, point.y, point.z);
    }

    private List<DiscBody.Ball> balls() {
        List<DiscBody.Ball> balls = new ArrayList<>(touches);
        touches.clear();
        if (releasedTicks > 0) releasedTicks--;
        if (puller == null && ModList.get().isLoaded("visor")) {
            balls.addAll(Hands.near((ServerLevel) level(), position(), releasedTicks > 0 ? releasedBy : null));
        }
        return balls;
    }

    private boolean reaches(DiscBody.Ball ball) {
        Vec3 centre = new Vec3(ball.centre().x, ball.centre().y, ball.centre().z);
        return nearestPoint(centre, 1f).distanceTo(centre) < ball.radius() + ball.velocity().length();
    }

    /** Server: move it on one tick now. Used for a throw, before it joins the world. */
    public void stepAhead() {
        simulate(getDeltaMovement(), false, List.of(), false);
    }

    /** Client: where it will be a tick on, unless something is in the way. */
    private Vec3 ahead(double x, double y, double z) {
        Vec3 v = getDeltaMovement();
        if (v.lengthSqr() < 0.0025) return new Vec3(x, y, z);
        Vec3 next = new Vec3(x + v.x, y + v.y, z + v.z);
        return level().noCollision(this, AABB.ofSize(next, 0.1, 0.1, 0.1)) ? next : new Vec3(x, y, z);
    }

    public void wake() {
        asleep = false;
        stillTicks = 0;
    }

    /** Lie flat, facing the current yaw. */
    public void layFlat() {
        setTumble(flat(getYRot()), new Vector3f());
    }

    public static Quaternionf flat(float yaw) {
        return new Quaternionf().rotationY((float) Math.toRadians(-yaw)).rotateX((float) (-Math.PI / 2));
    }

    public Quaternionf getOrientation() {
        return new Quaternionf(entityData.get(ORIENTATION));
    }

    /** Client: the orientation between the last two ticks, for drawing. */
    public Quaternionf getOrientation(float partialTick) {
        // It can be drawn before its first tick, when nothing has been remembered yet.
        if (tickCount == 0) return getOrientation();
        return new Quaternionf(shownBefore).slerp(shown, partialTick);
    }

    /** Start flying towards a hand. {@link #reachedHand} is called when it gets there. */
    public void pullTo(ServerPlayer player, InteractionHand hand) {
        puller = player.getUUID();
        pullHand = hand;
        pullTicks = 0;
        wake();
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
            touches.clear();
            shownBefore.set(shown);
            shown.set(entityData.get(ORIENTATION));
            if (tickCount <= 1) shownBefore.set(shown);
            // What arrives is where it was a tick ago, and the first update of a new entity is never
            // sent. Carry its speed forward so a throw does not hang in the air before it goes.
            if (lerpSteps > 0) {
                setPos(ahead(lerpX, lerpY, lerpZ));
                lerpSteps = 0;
                unheard = 0;
            } else if (isAirborne() && unheard++ < 2) {
                setPos(ahead(getX(), getY(), getZ()));
            }
            return;
        }
        List<DiscBody.Ball> balls = balls();
        boolean touched = balls.stream().anyMatch(this::reaches);
        if (asleep) {
            if (!touched && getDeltaMovement().lengthSqr() == 0 && !supportChanged()) return;
            wake();
        }
        Vec3 velocity = getDeltaMovement();
        boolean pulled = puller != null;
        if (pulled) velocity = pullVelocity(velocity);
        if (isRemoved()) return;
        simulate(velocity, pulled, balls, touched);
    }

    private Vec3 pullVelocity(Vec3 velocity) {
        ServerPlayer player = level().getServer().getPlayerList().getPlayer(puller);
        // Mock players in tests are not in the player list, so fall back to the level.
        if (player == null && level().getPlayerByUUID(puller) instanceof ServerPlayer found) player = found;
        if (player == null || player.level() != level() || !player.isAlive() || ++pullTicks > PULL_LIMIT_TICKS) {
            stopPull();
            return velocity;
        }
        Vec3 to = Hands.position(player, pullHand).subtract(position());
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

    private void simulate(Vec3 velocity, boolean pulled, List<DiscBody.Ball> balls, boolean touched) {
        body.position.set(getX(), getY(), getZ());
        body.velocity.set(velocity.x, velocity.y, velocity.z);
        body.orientation.set(getOrientation()).normalize();
        if (pulled) body.spin.mul(0.8);
        body.step(this::solidAt, pulled ? 0 : DiscBody.GRAVITY, balls);

        setPos(body.position.x, body.position.y, body.position.z);
        setDeltaMovement(body.velocity.x, body.velocity.y, body.velocity.z);
        entityData.set(ORIENTATION, body.orientation.get(new Quaternionf()));
        setOnGround(body.touching());
        entityData.set(AIRBORNE, !body.touching());

        boolean still = !pulled && !touched && body.touching() && body.velocity.length() < 0.008 && body.spin.length() < 0.04;
        stillTicks = still ? stillTicks + 1 : 0;
        if (stillTicks >= SETTLE_TICKS) fallAsleep();
    }

    private void fallAsleep() {
        asleep = true;
        body.spin.zero();
        setDeltaMovement(Vec3.ZERO);
        entityData.set(AIRBORNE, false);
        restingOn.clear();
        AABB around = getBoundingBox().inflate(0.05).expandTowards(0, -0.1, 0);
        BlockPos.betweenClosedStream(around).forEach(pos -> restingOn.put(pos.immutable(), level().getBlockState(pos)));
    }

    private boolean supportChanged() {
        for (Map.Entry<BlockPos, BlockState> entry : restingOn.entrySet()) {
            if (level().getBlockState(entry.getKey()) != entry.getValue()) return true;
        }
        return restingOn.isEmpty();
    }

    /** The collision box containing a point, including tall ones such as fences from the block below. */
    private AABB solidAt(double x, double y, double z) {
        BlockPos pos = BlockPos.containing(x, y, z);
        for (BlockPos check : new BlockPos[] {pos, pos.below()}) {
            for (AABB box : level().getBlockState(check).getCollisionShape(level(), check).toAabbs()) {
                AABB placed = box.move(check);
                if (placed.contains(x, y, z)) return placed;
            }
        }
        return null;
    }

    /** The position is the middle of the object, so it can turn about it. */
    @Override
    protected AABB makeBoundingBox() {
        return AABB.ofSize(position(), 0.4, 0.4, 0.4);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        Quaternionf turned = getOrientation();
        tag.putFloat("TurnX", turned.x);
        tag.putFloat("TurnY", turned.y);
        tag.putFloat("TurnZ", turned.z);
        tag.putFloat("TurnW", turned.w);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        if (tag.contains("TurnW")) {
            entityData.set(ORIENTATION, new Quaternionf(tag.getFloat("TurnX"), tag.getFloat("TurnY"),
                tag.getFloat("TurnZ"), tag.getFloat("TurnW")).normalize());
        } else {
            layFlat();
        }
        wake();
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
