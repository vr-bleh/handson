package dev.lumaria.handson.api;

import dev.lumaria.handson.Hands;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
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
    private static final EntityDataAccessor<Integer> HOLDER =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> HELD_OFFHAND =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Vector3f> HELD_OFFSET =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Quaternionf> HELD_TURN =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.QUATERNION);

    private static final EntityDataAccessor<Boolean> RESTING =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.BOOLEAN);

    /** Where an object held on this computer is right now. */
    public record Pose(Vec3 position, Quaternionf turn) {}

    /** Set by the client: the pose of something its own player holds, else null. */
    public static BiFunction<PhysicsEntity, Boolean, Pose> heldHere = (thing, forDrawing) -> null;
    /** Set by the client: its own player's hands as things to bump into, leaving one out. */
    public static Function<InteractionHand, List<DiscBody.Ball>> handsHere = except -> List.of();

    private UUID holder;
    /* What this computer's player has just done, until the server says the same. */
    private boolean guessOffhand;
    private HeldGrip guessGrip;
    private int guessHeld;
    /* A throw of this player's, simulated here so it leaves the hand without waiting: null when none. */
    private DiscBody flight;
    private final Vector3d flightFrom = new Vector3d();
    private final Quaterniond flightFromTurn = new Quaterniond();
    private int flightTicks;
    private boolean heardFromServer;

    private UUID puller;
    private InteractionHand pullHand;
    private int pullTicks;

    private int lerpSteps;
    private boolean heardPosition;
    /* What is left of the difference between our throw and the server's, being smoothed away. */
    private static final int EASE_TICKS = 8;
    private int easeTicks;
    private Vec3 easeOffset = Vec3.ZERO;
    private final Quaternionf easeTurn = new Quaternionf();
    /** Where our throw has been lately, to compare the server's (older) news against. */
    private final Deque<Vector3d> trail = new ArrayDeque<>();
    /** How far a hand carried it in the last tick, so a held object can knock others. */
    private Vec3 carried = Vec3.ZERO;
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
    private InteractionHand releasedFrom;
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
        builder.define(HOLDER, -1);
        builder.define(RESTING, false);
        builder.define(HELD_OFFHAND, false);
        builder.define(HELD_OFFSET, new Vector3f());
        builder.define(HELD_TURN, new Quaternionf());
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
    public void justReleasedBy(ServerPlayer player, InteractionHand hand) {
        releasedBy = player.getUUID();
        releasedFrom = hand;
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
        if (puller == null) {
            balls.addAll(mobs());
            if (ModList.get().isLoaded("visor")) {
                balls.addAll(Hands.near((ServerLevel) level(), position(),
                    releasedTicks > 0 ? releasedBy : null, releasedFrom));
            }
        }
        return balls;
    }

    /** Creatures near enough to bump into, each as an upright rounded rod. */
    private List<DiscBody.Ball> mobs() {
        List<DiscBody.Ball> found = new ArrayList<>();
        for (LivingEntity mob : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(0.6),
                living -> !(living instanceof Player) && !living.isSpectator() && living.isAlive())) {
            double radius = mob.getBbWidth() * 0.45;
            double top = Math.max(radius, mob.getBbHeight() - radius);
            Vector3d moved = new Vector3d(mob.getX() - mob.xo, mob.getY() - mob.yo, mob.getZ() - mob.zo);
            if (moved.lengthSquared() > 1) moved.zero();
            found.add(new DiscBody.Ball(new Vector3d(mob.getX(), mob.getY() + radius, mob.getZ()),
                new Vector3d(mob.getX(), mob.getY() + top, mob.getZ()), radius, moved));
        }
        return found;
    }

    private boolean reaches(DiscBody.Ball ball) {
        body.position.set(getX(), getY(), getZ());
        body.orientation.set(getOrientation()).normalize();
        return body.reachedBy(ball);
    }

    /** Server: it stays in this hand, at this grip, until {@link #release}. */
    public void hold(ServerPlayer player, InteractionHand hand, HeldGrip grip) {
        stopPull();
        holder = player.getUUID();
        entityData.set(HELD_OFFHAND, hand == InteractionHand.OFF_HAND);
        entityData.set(HELD_OFFSET, new Vector3f(grip.offset()));
        entityData.set(HELD_TURN, new Quaternionf(grip.turn()));
        entityData.set(HOLDER, player.getId());
        setDeltaMovement(Vec3.ZERO);
        wake();
        followHand(player);
    }

    /** Server: the hand let go. It is loose again, where it is. */
    public void release() {
        holder = null;
        entityData.set(HOLDER, -1);
        wake();
    }

    /** Whether any hand has it, as far as this computer knows. */
    public boolean isHeld() {
        if (!level().isClientSide) return holder != null;
        if (flight != null) return false;
        return guessHeld > 0 || entityData.get(HOLDER) != -1;
    }

    public boolean isHeldBy(Player player, InteractionHand hand) {
        boolean offhand = hand == InteractionHand.OFF_HAND;
        if (!level().isClientSide) {
            return player.getUUID().equals(holder) && entityData.get(HELD_OFFHAND) == offhand;
        }
        if (flight != null) return false;
        if (guessHeld > 0) return player.isLocalPlayer() && guessOffhand == offhand;
        return entityData.get(HOLDER) == player.getId() && entityData.get(HELD_OFFHAND) == offhand;
    }

    public HeldGrip heldGrip() {
        if (level().isClientSide && guessHeld > 0) return guessGrip;
        return new HeldGrip(new Vector3f(entityData.get(HELD_OFFSET)), new Quaternionf(entityData.get(HELD_TURN)));
    }

    /** What that hand is holding, or null. */
    public static PhysicsEntity inHand(Player player, InteractionHand hand) {
        List<PhysicsEntity> held = player.level().getEntitiesOfClass(PhysicsEntity.class,
            player.getBoundingBox().inflate(8), thing -> !thing.isRemoved() && thing.isHeldBy(player, hand));
        return held.isEmpty() ? null : held.get(0);
    }

    /** Client: show it in the hand at once, without waiting to hear back. */
    public void guessHeld(InteractionHand hand, HeldGrip grip) {
        guessOffhand = hand == InteractionHand.OFF_HAND;
        guessGrip = grip;
        guessHeld = 10;
        flight = null;
        easeTicks = 0;
    }

    /** Client: fly off from here at once, simulated here the same way the server will. */
    public void guessReleased(InteractionHand hand, Pose from, Vec3 velocity, Vector3f twist) {
        guessHeld = 0;
        releasedFrom = hand;
        flight = DiscBody.disc();
        flight.position.set(from.position().x, from.position().y, from.position().z);
        flight.orientation.set(from.turn()).normalize();
        Vec3 throwing = Throw.velocity(velocity);
        flight.velocity.set(throwing.x, throwing.y, throwing.z);
        flight.spin.set(Throw.spin(twist, throwing));
        flight.standIfNearlyUpright();
        flightTicks = 0;
        heardFromServer = false;
        easeTicks = 0;
        trail.clear();
        setPos(from.position());
        advanceFlight();
    }

    /** Where to draw it instead of where the server's updates have it, or null to draw it as usual. */
    public Pose drawnHere(float partialTick) {
        Pose held = heldHere.apply(this, true);
        if (held != null) return held;
        if (flight == null) {
            if (easeTicks <= 0) return null;
            // Mostly ours at first, all the server's by the end, gently at both.
            float left = Math.max(0, Math.min(1, (easeTicks - partialTick) / EASE_TICKS));
            left = left * left * (3 - 2 * left);
            Quaternionf server = new Quaternionf(shownBefore).slerp(shown, partialTick);
            return new Pose(getPosition(partialTick).add(easeOffset.scale(left)), server.slerp(easeTurn, left));
        }
        Vector3d at = new Vector3d(flightFrom).lerp(flight.position, partialTick);
        Quaterniond turn = new Quaterniond(flightFromTurn).slerp(flight.orientation, partialTick);
        return new Pose(new Vec3(at.x, at.y, at.z), turn.get(new Quaternionf()));
    }

    /** One tick of the throw, with everything around it in the way, as the server has it. */
    private void advanceFlight() {
        flightFrom.set(flight.position);
        flightFromTurn.set(flight.orientation);
        trail.addLast(new Vector3d(flight.position));
        if (trail.size() > 12) trail.removeFirst();
        flight.gravity = DiscBody.GRAVITY;
        flight.limbs.clear();
        flight.limbs.addAll(mobs());
        flight.limbs.addAll(handsHere.apply(flightTicks < 8 ? releasedFrom : null));
        List<DiscBody> all = new ArrayList<>();
        all.add(flight);
        // Other objects give way as they will on the server; only our own result is kept.
        for (PhysicsEntity other : level().getEntitiesOfClass(PhysicsEntity.class, getBoundingBox().inflate(0.8),
                found -> found != this && !found.isRemoved() && found.flight == null)) {
            all.add(other.loadAsNeighbour());
        }
        DiscBody.simulate(all, this::solidAt);
    }

    /** Client: run the throw on, and hand back to the server's copy once that has come to rest. */
    private boolean tickFlight() {
        flightTicks++;
        int heldBy = entityData.get(HOLDER);
        if (heldBy == -1) heardFromServer = true;
        boolean atRest = heardFromServer && flightTicks > 4 && entityData.get(RESTING);
        boolean caught = heardFromServer && heldBy != -1;
        boolean refused = !heardFromServer && flightTicks > 20;
        boolean lost = flightTicks > 10 && lerpSteps > 0
            && flight.position.distance(lerpX, lerpY, lerpZ) > 2.5;
        if (atRest || caught || refused || lost || flightTicks > 100) {
            handBack();
            return false;
        }
        steerTowardServer();
        setPos(flight.position.x, flight.position.y, flight.position.z);
        shown.set(flight.orientation.get(new Quaternionf()));
        shownBefore.set(shown);
        advanceFlight();
        return true;
    }

    private void handBack() {
        Vec3 ours = new Vec3(flight.position.x, flight.position.y, flight.position.z);
        easeTurn.set(flight.orientation.get(new Quaternionf()));
        flight = null;
        trail.clear();
        Vec3 theirs = heardPosition ? new Vec3(lerpX, lerpY, lerpZ) : ours;
        easeOffset = ours.subtract(theirs);
        // Far apart means something went quite differently; still ease, but never across the room.
        easeTicks = easeOffset.lengthSqr() < 9 ? EASE_TICKS : 0;
        setPos(theirs);
        xo = theirs.x;
        yo = theirs.y;
        zo = theirs.z;
        lerpSteps = 0;
        shown.set(entityData.get(ORIENTATION));
        shownBefore.set(shown);
    }

    /**
     * The server's news is a little old, so compare it with where ours has been, not where it is.
     * If it lies on our path the two agree; if it is off to one side, lean that way.
     */
    private void steerTowardServer() {
        if (lerpSteps <= 0 || flightTicks < 4) return;
        lerpSteps = 0;
        Vector3d nearest = null;
        double best = Double.MAX_VALUE;
        for (Vector3d past : trail) {
            double distance = past.distanceSquared(lerpX, lerpY, lerpZ);
            if (distance < best) {
                best = distance;
                nearest = past;
            }
        }
        if (nearest == null || best < 0.02 * 0.02 || best > 2.25) return;
        Vector3d lean = new Vector3d(lerpX, lerpY, lerpZ).sub(nearest).mul(0.25);
        flight.position.add(lean);
        for (Vector3d past : trail) past.add(lean);
    }

    /** Server: put it away, in that player's inventory. */
    public abstract void stow(ServerPlayer player);

    private void followHand(ServerPlayer player) {
        InteractionHand hand = entityData.get(HELD_OFFHAND) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        Quaternionf turn = Hands.rotation(player, hand);
        Vec3 at = Hands.position(player, hand).add(new Vec3(turn.transform(new Vector3f(entityData.get(HELD_OFFSET)))));
        Vec3 moved = at.subtract(position());
        carried = moved.lengthSqr() < 1 ? moved : Vec3.ZERO;
        setPos(at);
        entityData.set(ORIENTATION, turn.mul(entityData.get(HELD_TURN), new Quaternionf()).normalize());
        entityData.set(AIRBORNE, false);
    }

    private void tickHeld() {
        ServerPlayer player = level().getServer().getPlayerList().getPlayer(holder);
        if (player == null && level().getPlayerByUUID(holder) instanceof ServerPlayer found) player = found;
        touches.clear();
        // Gone or dead: it is dropped where it was. Moved to another world: it goes along.
        if (player == null || !player.isAlive() || player.isSpectator()) release();
        else if (player.level() != level()) stow(player);
        else followHand(player);
    }

    /** Client side of a held or just thrown object; false if it should follow the server as usual. */
    private boolean tickGuess() {
        if (guessHeld > 0) guessHeld--;
        Pose here = heldHere.apply(this, false);
        if (here != null) {
            setPos(here.position());
            shown.set(here.turn());
            shownBefore.set(here.turn());
            lerpSteps = 0;
            return true;
        }
        return flight != null && tickFlight();
    }

    /** Server: move it on one tick now. Used for a throw, before it joins the world. */
    public void stepAhead() {
        DiscBody moved = load(getDeltaMovement());
        DiscBody.simulate(List.of(moved), this::solidAt);
        store(moved, false, false, List.of(moved));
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
        if (!level().isClientSide) entityData.set(RESTING, false);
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
        if (level().isClientSide && tickGuess()) return;
        if (!level().isClientSide && holder != null) {
            tickHeld();
            return;
        }
        if (level().isClientSide) {
            touches.clear();
            shownBefore.set(shown);
            shown.set(entityData.get(ORIENTATION));
            if (tickCount <= 1) shownBefore.set(shown);
            if (easeTicks > 0) easeTicks--;
            if (lerpSteps > 0) {
                // Only a brand new one is carried forward, so it does not hang before moving. Guessing
                // ahead for the rest overshoots where they stop, and they visibly jump back.
                setPos(tickCount <= 3 ? ahead(lerpX, lerpY, lerpZ) : new Vec3(lerpX, lerpY, lerpZ));
                lerpSteps = 0;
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
        PhysicsWorld.queue((ServerLevel) level(), new PhysicsWorld.Move(this, velocity, pulled, balls, touched));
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

    /** Its shape and motion as they are now, ready to be simulated. */
    DiscBody load(Vec3 velocity) {
        body.position.set(getX(), getY(), getZ());
        body.velocity.set(velocity.x, velocity.y, velocity.z);
        body.orientation.set(getOrientation()).normalize();
        body.fixed = false;
        body.gravity = DiscBody.GRAVITY;
        body.limbs.clear();
        return body;
    }

    /** For one that is not moving by itself this tick: resting, or carried by a hand. */
    DiscBody loadAsNeighbour() {
        DiscBody loaded = load(holder != null ? carried : getDeltaMovement());
        loaded.fixed = holder != null;
        return loaded;
    }

    /** Take up where the simulation put it. */
    void store(DiscBody moved, boolean pulled, boolean touched, Collection<DiscBody> all) {
        if (pulled) moved.spin.mul(0.8);
        setPos(moved.position.x, moved.position.y, moved.position.z);
        setDeltaMovement(moved.velocity.x, moved.velocity.y, moved.velocity.z);
        entityData.set(ORIENTATION, moved.orientation.get(new Quaternionf()));
        setOnGround(moved.touching());
        entityData.set(AIRBORNE, !moved.touching());

        boolean still = !pulled && !touched && !leaningOn(all) && moved.touching()
            && moved.velocity.length() < 0.008 && moved.spin.length() < 0.04;
        stillTicks = still ? stillTicks + 1 : 0;
        if (stillTicks >= SETTLE_TICKS) fallAsleep();
    }

    /** Whether something else is what holds it up. */
    private boolean leaningOn(Collection<DiscBody> near) {
        for (DiscBody other : near) {
            if (other != body && other.position.y < getY() - 0.008 && other.position.distance(getX(), getY(), getZ()) < 0.3) return true;
        }
        return false;
    }

    private void fallAsleep() {
        asleep = true;
        entityData.set(RESTING, true);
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
    AABB solidAt(double x, double y, double z) {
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
        heardPosition = true;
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
        // In a hand it is not in the way of pointing at blocks or other things.
        return !isRemoved() && !isHeld();
    }
}
