package dev.lumaria.handson.api;

import dev.lumaria.handson.Flight;
import dev.lumaria.handson.Hands;
import dev.lumaria.handson.Profile;
import java.util.ArrayList;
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
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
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

    private static final EntityDataAccessor<Integer> OWNER =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> RESTING =
        SynchedEntityData.defineId(PhysicsEntity.class, EntityDataSerializers.BOOLEAN);

    /** Where an object held on this computer is right now. */
    public record Pose(Vec3 position, Quaternionf turn) {}

    /** Set by the client: the pose of something its own player holds, else null. */
    public static BiFunction<PhysicsEntity, Boolean, Pose> heldHere = (thing, forDrawing) -> null;
    /** Set by the client: its own player's hands as things to bump into, leaving one out. */
    public static Function<InteractionHand, List<DiscBody.Ball>> handsHere = except -> List.of();

    private UUID holder;
    /* Client: our own simulation of one we are in charge of; null when the server is. */
    private DiscBody flight;
    private final Vector3d flightFrom = new Vector3d();
    private final Quaterniond flightFromTurn = new Quaterniond();
    private int flightTicks;
    private boolean confirmed;
    private int quietTicks;

    private UUID puller;
    private InteractionHand pullHand;
    private int pullTicks;

    private int lerpSteps;
    private double lerpX, lerpY, lerpZ;
    private boolean highlighted;
    /** How far a hand carried it in the last tick, so a held object can knock others. */
    private Vec3 carried = Vec3.ZERO;
    /** Server: the player whose game is simulating it, and how long since it last said anything. */
    private UUID owner;
    private int silentTicks;
    private long lastClatter;

    /** The shape and motion, only simulated on the server. An oval the size of a disc item. */
    private DiscBody body = DiscBody.disc();
    private ObjectShape builtFor = ObjectShape.DISC;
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
        builder.define(OWNER, -1);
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
        body().spin.set(turning);
        wake();
    }

    /** Stand it on its rim if it was let go of gently and nearly upright. */
    public void standIfNearlyUpright() {
        body().orientation.set(getOrientation());
        body().velocity.set(getDeltaMovement().x, getDeltaMovement().y, getDeltaMovement().z);
        if (body().standIfNearlyUpright()) {
            entityData.set(ORIENTATION, body().orientation.get(new Quaternionf()));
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
        DiscBody shape = new DiscBody(body().halfWidth, body().halfHeight, body().halfThickness, body().boxy);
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
        body().position.set(getX(), getY(), getZ());
        body().orientation.set(getOrientation()).normalize();
        return body().reachedBy(ball);
    }

    /** Server: which inventory slot holds the real item while this is held, or -1. */
    private int mirrorSlot = -1;
    /** Tests only: players who get the real item in the hand without being in VR. */
    public static final java.util.Set<java.util.UUID> MIRROR_TEST_PLAYERS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The item this is, for the real one that stays in the hand while it is held. */
    protected ItemStack itemForHand() {
        return ItemStack.EMPTY;
    }

    /** It is now this item (used up, damaged...): whatever the real one in the hand became. */
    protected void adoptItem(ItemStack stack) {}

    /** The inventory slot the real item is in while this is held, or -1. */
    protected int mirrorSlotIndex() {
        return mirrorSlot;
    }

    /** Whether the real item is in the hand slot while this is held. */
    public boolean isMirrored() {
        return mirrorSlot >= 0;
    }

    /**
     * While it is held in a hand, the real item sits in that hand too, so the game's own use (swing, eat, place)
     * works at once, and this object is only what is seen and bumped into. Only for a stack of one into an empty slot.
     */
    private void startMirror(ServerPlayer player, InteractionHand hand) {
        if (!(MIRROR_TEST_PLAYERS.contains(player.getUUID()) || Hands.isVR(player))) return;
        ItemStack mine = itemForHand();
        var inventory = player.getInventory();
        // The main hand is the selected hotbar slot. The other is the off hand slot, which in VR Visor keeps in a hotbar
        // slot the player picked; with none picked it throws away what is put there, so that has to be checked.
        int slot = hand == InteractionHand.MAIN_HAND ? inventory.selected : OFFHAND_SLOT;
        if (mine.isEmpty() || mine.getCount() != 1) return;
        if (!inventory.getItem(slot).isEmpty()) {
            if (hand == InteractionHand.OFF_HAND) warnNoSlot(player, "the slot you chose for your left hand is not empty");
            return;
        }
        inventory.setItem(slot, mine.copy());
        if (inventory.getItem(slot).isEmpty()) {
            Profile.note("mirror: " + hand + " has nowhere to keep an item (no off hand slot chosen in Visor?)");
            warnNoSlot(player);
            return;
        }
        mirrorSlot = slot;
        Profile.note("mirror start " + hand + " slot " + slot + " " + mine.getItem());
    }

    /** Temporary: tell the player why the real item did not appear in their left hand. At most every 10 seconds. */
    private static final java.util.Map<UUID, Long> WARNED = new java.util.HashMap<>();

    private void warnNoSlot(ServerPlayer player) {
        warnNoSlot(player, "choose a hotbar slot for your left hand in Visor");
    }

    private void warnNoSlot(ServerPlayer player, String why) {
        long now = player.level().getGameTime();
        Long before = WARNED.get(player.getUUID());
        if (before != null && now - before < 200) return;
        WARNED.put(player.getUUID(), now);
        player.displayClientMessage(net.minecraft.network.chat.Component.literal(
            "Hands On: the item is not in your left hand: " + why), true);
    }

    /** The inventory index of the off hand. */
    private static final int OFFHAND_SLOT = 40;

    /** Let go: the real item leaves the hand and this is that item again (or nothing, if it was used up). */
    private void endMirror() {
        if (mirrorSlot < 0) return;
        int slot = mirrorSlot;
        mirrorSlot = -1;
        Profile.note("mirror end, slot " + slot);
        ServerPlayer player = holder == null ? null : level().getServer().getPlayerList().getPlayer(holder);
        if (player == null) return;
        ItemStack real = player.getInventory().getItem(slot);
        player.getInventory().setItem(slot, ItemStack.EMPTY);
        adoptItem(real);
    }

    /** The item has gone somewhere else (into a jukebox, over the shoulder): take the real one out of the hand. */
    protected void dropMirror() {
        if (mirrorSlot < 0) return;
        int slot = mirrorSlot;
        mirrorSlot = -1;
        Profile.note("mirror dropped, slot " + slot);
        ServerPlayer player = holder == null ? null : level().getServer().getPlayerList().getPlayer(holder);
        if (player != null) player.getInventory().setItem(slot, ItemStack.EMPTY);
    }

    /** The player is gone or cannot hold (logged out, died, moved world): their item stays theirs, this is just gone. */
    private void abandonMirror() {
        if (mirrorSlot < 0) return;
        mirrorSlot = -1;
        Profile.note("mirror abandoned");
        adoptItem(ItemStack.EMPTY);
    }

    /** Keep this the same as the real item: damaged by use, or used up. */
    private void syncMirror(ServerPlayer player) {
        if (mirrorSlot < 0) return;
        ItemStack real = player.getInventory().getItem(mirrorSlot);
        if (real.isEmpty()) {
            // Eaten, placed, thrown away or moved: the item is wherever it went; this has nothing left to be.
            Profile.note("mirror: slot " + mirrorSlot + " went empty");
            mirrorSlot = -1;
            adoptItem(ItemStack.EMPTY);
        } else if (!ItemStack.matches(real, itemForHand())) {
            adoptItem(real.copy());
        }
    }

    /** A mirrored one is never saved: its item is in the player's inventory, and this would be a second copy. */
    @Override
    public boolean shouldBeSaved() {
        return mirrorSlot < 0 && super.shouldBeSaved();
    }

    /** Server: it stays in this hand, at this grip, until {@link #release}. */
    public void hold(ServerPlayer player, InteractionHand hand, HeldGrip grip) {
        Profile.note("hold " + hand + " " + getType().toShortString());
        // Passed from one hand to the other: the real item goes back to being this before it goes into the new hand.
        endMirror();
        stopPull();
        disown();
        holder = player.getUUID();
        entityData.set(HELD_OFFHAND, hand == InteractionHand.OFF_HAND);
        entityData.set(HELD_OFFSET, new Vector3f(grip.offset()));
        entityData.set(HELD_TURN, new Quaternionf(grip.turn()));
        entityData.set(HOLDER, player.getId());
        setDeltaMovement(Vec3.ZERO);
        wake();
        wakeAbove();
        startMirror(player, hand);
        followHand(player);
    }

    /** Server: keep it exactly where it is in the hand from now on (after it was being steered somewhere else). */
    protected void regrip(ServerPlayer player) {
        InteractionHand hand = entityData.get(HELD_OFFHAND) ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        HeldGrip kept = HeldGrip.from(position().subtract(Hands.position(player, hand)).toVector3f(), getOrientation(),
            Hands.rotation(player, hand));
        entityData.set(HELD_OFFSET, new Vector3f(kept.offset()));
        entityData.set(HELD_TURN, new Quaternionf(kept.turn()));
    }

    /** Server: the hand let go. It is loose again, where it is. */
    public void release() {
        Profile.note("release " + getType().toShortString());
        endMirror();
        holder = null;
        entityData.set(HOLDER, -1);
        wake();
    }

    /** Client: the entity id of whoever the server says holds it, or -1. */
    public int holderId() {
        return entityData.get(HOLDER);
    }

    /** Client: whether the server says it is in the off hand. */
    public boolean heldInOffhand() {
        return entityData.get(HELD_OFFHAND);
    }

    /** What it is shaped like. Rebuilt whenever the item, and so the shape, changes. */
    public ObjectShape shape() {
        return ObjectShape.DISC;
    }

    private DiscBody body() {
        ObjectShape wanted = shape();
        if (!wanted.equals(builtFor)) {
            body = wanted.makeBody();
            builtFor = wanted;
        }
        return body;
    }

    /** Whether any hand has it, as far as this computer knows. */
    public boolean isHeld() {
        if (!level().isClientSide) return holder != null;
        if (flight != null) return false;
        return entityData.get(HOLDER) != -1;
    }

    public boolean isHeldBy(Player player, InteractionHand hand) {
        boolean offhand = hand == InteractionHand.OFF_HAND;
        if (!level().isClientSide) {
            return player.getUUID().equals(holder) && entityData.get(HELD_OFFHAND) == offhand;
        }
        if (flight != null) return false;
        return entityData.get(HOLDER) == player.getId() && entityData.get(HELD_OFFHAND) == offhand;
    }

    public HeldGrip heldGrip() {
        return new HeldGrip(new Vector3f(entityData.get(HELD_OFFSET)), new Quaternionf(entityData.get(HELD_TURN)));
    }

    /** What that hand is holding, or null. */
    public static PhysicsEntity inHand(Player player, InteractionHand hand) {
        List<PhysicsEntity> held = player.level().getEntitiesOfClass(PhysicsEntity.class,
            player.getBoundingBox().inflate(8), thing -> !thing.isRemoved() && thing.isHeldBy(player, hand));
        return held.isEmpty() ? null : held.get(0);
    }

    /** Client: our player let go of it, so this computer is in charge of it from here. */
    public void guessReleased(InteractionHand hand, Pose from, Vec3 velocity, Vector3f twist) {
        releasedFrom = hand;
        DiscBody thrown = shape().makeBody();
        thrown.position.set(from.position().x, from.position().y, from.position().z);
        thrown.orientation.set(from.turn()).normalize();
        Vec3 throwing = Throw.velocity(velocity);
        thrown.velocity.set(throwing.x, throwing.y, throwing.z);
        thrown.spin.set(Throw.spin(twist, throwing));
        thrown.standIfNearlyUpright();
        start(thrown);
        setPos(from.position());
    }

    private void start(DiscBody from) {
        flight = from;
        flightFrom.set(from.position);
        flightFromTurn.set(from.orientation);
        flightTicks = 0;
        stillTicks = 0;
        confirmed = false;
        quietTicks = 0;
        PhysicsWorld.ours(this);
    }

    boolean flying() {
        return flight != null;
    }

    /** Client: ready this tick's step, with our hands and any creatures in the way. */
    DiscBody loadFlight() {
        flightFrom.set(flight.position);
        flightFromTurn.set(flight.orientation);
        flight.fixed = false;
        flight.gravity = DiscBody.GRAVITY;
        flight.limbs.clear();
        flight.limbs.addAll(mobs());
        // The hand that just let go is ignored for a moment.
        flight.limbs.addAll(handsHere.apply(flightTicks < 8 ? releasedFrom : null));
        return flight;
    }

    /** Client: after the step, tell the server, and hand it back once it has stopped. */
    void flew(DiscBody moved, Collection<DiscBody> all) {
        flightTicks++;
        setPos(moved.position.x, moved.position.y, moved.position.z);
        shown.set(moved.orientation.get(new Quaternionf()));
        shownBefore.set(shown);
        boolean onHand = moved.limbs.stream().anyMatch(moved::reachedBy);
        boolean still = !onHand && moved.touching()
            && moved.velocity.length() < 0.008 && moved.spin.length() < 0.04;
        stillTicks = still ? stillTicks + 1 : 0;
        boolean resting = stillTicks >= SETTLE_TICKS;
        boolean done = resting || flightTicks > 100 && !onHand;
        PacketDistributor.sendToServer(new Flight(getId(), position(), moved.orientation.get(new Quaternionf()),
            moved.velocity.get(new Vector3f()), moved.spin.get(new Vector3f()), done, resting));
        if (done) stopFlying(resting);
    }

    /** Client: something of ours knocked it. Take charge, unless someone else has it. */
    boolean takeOver(DiscBody knocked) {
        if (isFixture() || isHeld() || entityData.get(OWNER) != -1 || flight != null) return false;
        DiscBody mine = shape().makeBody();
        mine.position.set(knocked.position);
        mine.orientation.set(knocked.orientation);
        mine.velocity.set(knocked.velocity);
        mine.spin.set(knocked.spin);
        releasedFrom = null;
        start(mine);
        flightTicks = 8;
        return true;
    }

    private void stopFlying(boolean atRest) {
        if (atRest) {
            // The server is a tick or two behind our last word: do not be moved by what it says until it catches up.
            quietTicks = 10;
            shown.set(flight.orientation.get(new Quaternionf()));
            shownBefore.set(shown);
        }
        flight = null;
    }

    /** Client: whether the server has taken it back, or never agreed we were in charge. */
    private void checkStillOurs() {
        int me = entityData.get(OWNER);
        boolean ours = me != -1 && level().getEntity(me) instanceof Player player && player.isLocalPlayer();
        confirmed |= ours;
        if (entityData.get(HOLDER) != -1 && confirmed || confirmed && !ours || !confirmed && flightTicks > 20) {
            stopFlying(false);
        }
    }

    /** Server: from now that player's game says where it is. */
    public void own(ServerPlayer player) {
        owner = player.getUUID();
        silentTicks = 0;
        asleep = false;
        entityData.set(RESTING, false);
        entityData.set(OWNER, player.getId());
    }

    boolean isOwned() {
        return owner != null;
    }

    protected void disown() {
        owner = null;
        entityData.set(OWNER, -1);
    }

    /** Server: the player in charge says where it is. A knock of theirs can put them in charge. */
    public void follow(ServerPlayer player, Flight news) {
        if (holder != null) return;
        if (owner == null) {
            if (distanceToSqr(player) > 64) return;
            own(player);
        }
        if (!owner.equals(player.getUUID())) return;
        // Believed, within reason: no leaping across the world.
        if (!(news.at().distanceToSqr(position()) <= 16 && news.at().distanceToSqr(player.position()) <= 4096)) return;
        silentTicks = 0;
        setPos(news.at());
        Vec3 moving = Throw.velocity(new Vec3(news.velocity()));
        clatter(getDeltaMovement(), moving);
        setDeltaMovement(moving);
        body().spin.set(news.spin());
        entityData.set(ORIENTATION, new Quaternionf(news.turn()).normalize());
        entityData.set(AIRBORNE, !news.resting());
        if (news.done()) {
            disown();
            if (news.resting()) {
                body().position.set(getX(), getY(), getZ());
                fallAsleep();
            } else {
                wake();
            }
        }
    }

    /** Where to draw it instead of where the server's updates have it, or null to draw it as usual. */
    public Pose drawnHere(float partialTick) {
        Pose held = heldHere.apply(this, true);
        if (held != null) return held;
        if (flight == null) return null;
        Vector3d at = new Vector3d(flightFrom).lerp(flight.position, partialTick);
        Quaterniond turn = new Quaterniond(flightFromTurn).slerp(flight.orientation, partialTick);
        return new Pose(new Vec3(at.x, at.y, at.z), turn.get(new Quaternionf()));
    }

    /** Server, while held: something may steer it instead of the hand, such as a slot it is being pushed into. */
    protected void guide(ServerPlayer player) {}

    /** Whether it is being steered so, and should not be pinned to the hand. */
    public boolean isGuided() {
        return false;
    }

    /** Whether it sits in such a thing now: others bump into it, but it does not move. */
    /** Frozen in the air where it is: not simulated, an obstacle to others. */
    public boolean isFrozen() {
        return false;
    }

    /** Server: forget what has touched it (a frozen one is not simulated, so nothing else clears this). */
    protected void forgetTouches() {
        touches.clear();
    }

    public boolean isFixture() {
        return false;
    }

    /**
     * Server: become the real item in that hand, so the player can use it (swing, eat, place). False if it cannot,
     * and then nothing has changed. Nothing is lost either way: it only goes once the item is in the hand.
     */
    public boolean intoHand(ServerPlayer player, InteractionHand hand) {
        return false;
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
        if (player == null || !player.isAlive() || player.isSpectator()) {
            abandonMirror();
            release();
        } else if (player.level() != level()) {
            abandonMirror();
            stow(player);
        } else {
            syncMirror(player);
            if (isRemoved()) return;
            followHand(player);
            guide(player);
        }
    }

    /** Client side of a held or just thrown object; false if it should follow the server as usual. */
    private boolean tickGuess() {
        Pose here = heldHere.apply(this, false);
        if (here != null) {
            setPos(here.position());
            shown.set(here.turn());
            shownBefore.set(here.turn());
            lerpSteps = 0;
            flight = null;
            return true;
        }
        if (flight != null) {
            checkStillOurs();
            if (flight != null) {
                lerpSteps = 0;
                return true;
            }
        }
        if (quietTicks > 0) {
            quietTicks--;
            lerpSteps = 0;
            return true;
        }
        return false;
    }

    /** Server: move it on one tick now. Used for a throw, before it joins the world. */
    public void stepAhead() {
        DiscBody moved = load(getDeltaMovement());
        DiscBody.simulate(List.of(moved), solidsOf(level()));
        store(moved, false, false, List.of(moved));
    }

    /** Client: where it will be a tick on, unless something is in the way. */
    private Vec3 ahead(double x, double y, double z) {
        Vec3 v = getDeltaMovement();
        if (v.lengthSqr() < 0.0025) return new Vec3(x, y, z);
        Vec3 next = new Vec3(x + v.x, y + v.y, z + v.z);
        return level().noCollision(this, AABB.ofSize(next, 0.1, 0.1, 0.1)) ? next : new Vec3(x, y, z);
    }

    /** A sharp change of speed is a knock against something: let it be heard. */
    private void clatter(Vec3 before, Vec3 after) {
        double knock = after.subtract(before).length() - DiscBody.GRAVITY;
        long now = level().getGameTime();
        if (knock < 0.07 || now - lastClatter < 4) return;
        lastClatter = now;
        level().playSound(null, getX(), getY(), getZ(), SoundEvents.ITEM_FRAME_PLACE, SoundSource.PLAYERS,
            (float) Math.min(0.8, knock * 2), 1.5f + random.nextFloat() * 0.3f);
    }

    /** Whether it is on the move, as far as this computer can tell. */
    public boolean isMoving() {
        return flight != null || isAirborne() || getDeltaMovement().lengthSqr() > 0.003;
    }

    /** For tests and logs: why it is or is not at rest. */
    public String restState() {
        return String.format("still %d, moving %.4f, spin %.4f, airborne %s, held %s, owned %s, at (%.3f %.3f %.3f)", stillTicks,
            getDeltaMovement().length(), body().spin.length(), isAirborne(), isHeld(), owner != null, getX(), getY(), getZ());
    }

    /** Server: it has come to rest and has not moved since. */
    public boolean isAsleep() {
        return asleep;
    }

    public void wake() {
        boolean was = asleep;
        asleep = false;
        stillTicks = 0;
        restAnchor = null;
        anchoredTicks = 0;
        rockingTicks = 0;
        if (!level().isClientSide) {
            entityData.set(RESTING, false);
            // Whatever rested on it has lost its support.
            if (was) wakeAbove();
        }
    }

    /**
     * Server: wake the sleeping objects lying on this one (over it, touching or just clear). Resting on another object does not keep a thing awake
     * (a pile would never fall asleep and keep the physics running for good), so when what holds them up is moved, taken
     * or gone, they are woken here instead.
     */
    protected void wakeAbove() {
        for (PhysicsEntity other : level().getEntitiesOfClass(PhysicsEntity.class, getBoundingBox().inflate(0.1, 0, 0.1).expandTowards(0, 0.3, 0),
                found -> found != this && found.asleep && !found.isRemoved() && found.getY() > getY() + 0.012
                    && Math.hypot(found.getX() - getX(), found.getZ() - getZ()) < 0.25)) {
            other.wake();
        }
    }

    /** Lie flat, facing the current yaw. */
    public void layFlat() {
        setTumble(flat(getYRot()), new Vector3f());
    }

    public static Quaternionf flat(float yaw) {
        return new Quaternionf().rotationY((float) Math.toRadians(-yaw)).rotateX((float) (-Math.PI / 2));
    }

    /** Server: turn it, for something that places it itself. */
    protected void setOrientation(Quaternionf turn) {
        entityData.set(ORIENTATION, new Quaternionf(turn).normalize());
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
        if (!level().isClientSide && owner != null) {
            touches.clear();
            Player in = level().getPlayerByUUID(owner);
            if (in == null || !in.isAlive() || ++silentTicks > 20) {
                disown();
                wake();
            }
            return;
        }
        if (level().isClientSide) {
            touches.clear();
            shownBefore.set(shown);
            shown.set(entityData.get(ORIENTATION));
            if (tickCount <= 1) shownBefore.set(shown);
            if (lerpSteps > 0) {
                // Only a brand new one is carried forward, so it does not hang before moving.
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
        body().position.set(getX(), getY(), getZ());
        body().velocity.set(velocity.x, velocity.y, velocity.z);
        body().orientation.set(getOrientation()).normalize();
        body().fixed = false;
        body().gravity = DiscBody.GRAVITY;
        // Lying in a shelf's recess it does not slide off at the first knock: the boards and the other books hold it.
        body().drag = dev.lumaria.handson.Sockets.depthInShelf(level(), position()) > 0 ? 0.82 : 0.99;
        body().limbs.clear();
        return body();
    }

    /** For one that is not moving by itself this tick: resting, or carried by a hand. */
    DiscBody loadAsNeighbour() {
        boolean theirs = holder != null || owner != null;
        DiscBody loaded = load(holder != null ? carried : getDeltaMovement());
        // Held, or simulated by someone else, or frozen in place: it can be bumped into but does not give way.
        loaded.fixed = isFixture() || isFrozen()
            || (level().isClientSide ? isHeld() || (flight == null && entityData.get(OWNER) != -1) : theirs);
        return loaded;
    }

    /** Take up where the simulation put it. */
    void store(DiscBody moved, boolean pulled, boolean touched, Collection<DiscBody> all) {
        if (pulled) moved.spin.mul(0.8);
        setPos(moved.position.x, moved.position.y, moved.position.z);
        clatter(getDeltaMovement(), new Vec3(moved.velocity.x, moved.velocity.y, moved.velocity.z));
        setDeltaMovement(moved.velocity.x, moved.velocity.y, moved.velocity.z);
        entityData.set(ORIENTATION, moved.orientation.get(new Quaternionf()));
        setOnGround(moved.touching());
        entityData.set(AIRBORNE, !moved.touching());

        boolean free = !pulled && !touched;
        boolean still = free && moved.touching() && moved.velocity.length() < 0.008 && moved.spin.length() < 0.04;
        // A small shiver (things leaning on each other in a heap) neither counts nor starts the count again; only real movement does.
        // Only in a heap (something else under it): one on its own, rocking on its rim, is left to settle properly.
        boolean heap = leaningOn(all, moved);
        boolean shiver = heap && free && moved.velocity.length() < 0.025 && moved.spin.length() < 0.12;
        if (still) stillTicks++;
        else if (!shiver) stillTicks = 0;
        // However it shivers, something that has stayed within a few centimetres of one place for two seconds is at rest.
        Vec3 here = position();
        if (!free || !heap || restAnchor == null || here.distanceToSqr(restAnchor) > 0.03 * 0.03 || moved.spin.length() > 0.25) {
            restAnchor = here;
            anchoredTicks = 0;
        } else {
            anchoredTicks++;
        }
        // Last resort, for one that keeps rocking or creeping (in a heap, wedged against a wall): ten seconds of nothing more than that and it stops.
        if (free && moved.velocity.length() < 0.05 && moved.spin.length() < 0.3) rockingTicks++;
        else rockingTicks = 0;
        if (stillTicks >= SETTLE_TICKS || anchoredTicks >= 40 || rockingTicks >= 200) fallAsleep();
    }

    /** Server: how long it has done nothing more than rock or creep. */
    private int rockingTicks;

    /** Server: where it has been since, give or take a centimetre, and for how many ticks. */
    private Vec3 restAnchor;
    private int anchoredTicks;

    /** Whether something else is what holds it up. */
    private boolean leaningOn(Collection<DiscBody> near, DiscBody self) {
        for (DiscBody other : near) {
            if (other != self && other.position.y < getY() - 0.008 && other.position.distance(getX(), getY(), getZ()) < 0.3) return true;
        }
        return false;
    }

    private void fallAsleep() {
        asleep = true;
        entityData.set(RESTING, true);
        body().spin.zero();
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

    /**
     * The same as {@link #solidAt} for a whole step of the simulation, remembering each block's boxes: a step asks
     * about the same few blocks hundreds of times, and looking a block up and building its boxes is the costly part.
     * Only for use while the world is not changing, which it is not within one step.
     */
    public static DiscBody.Solids solidsOf(net.minecraft.world.level.Level level) {
        java.util.Map<Long, AABB[]> cache = new java.util.HashMap<>();
        java.util.function.LongFunction<AABB[]> boxesAt = key -> cache.computeIfAbsent(key, k -> {
            BlockPos pos = BlockPos.of(k);
            java.util.List<AABB> found = new java.util.ArrayList<>(2);
            for (BlockPos check : new BlockPos[] {pos, pos.below()}) {
                for (AABB box : Collide.boxes(level, check, level.getBlockState(check))) found.add(box.move(check));
            }
            return found.toArray(AABB[]::new);
        });
        return new DiscBody.Solids() {
            @Override
            public AABB at(double x, double y, double z) {
                for (AABB box : boxesAt.apply(BlockPos.asLong(net.minecraft.util.Mth.floor(x), net.minecraft.util.Mth.floor(y),
                        net.minecraft.util.Mth.floor(z)))) {
                    if (box.contains(x, y, z)) return box;
                }
                return null;
            }

            @Override
            public boolean near(double x, double y, double z, double radius) {
                AABB around = new AABB(x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);
                int x1 = net.minecraft.util.Mth.floor(x + radius), y1 = net.minecraft.util.Mth.floor(y + radius), z1 = net.minecraft.util.Mth.floor(z + radius);
                for (int cx = net.minecraft.util.Mth.floor(x - radius); cx <= x1; cx++) {
                    for (int cy = net.minecraft.util.Mth.floor(y - radius); cy <= y1; cy++) {
                        for (int cz = net.minecraft.util.Mth.floor(z - radius); cz <= z1; cz++) {
                            for (AABB box : boxesAt.apply(BlockPos.asLong(cx, cy, cz))) if (box.intersects(around)) return true;
                        }
                    }
                }
                return false;
            }
        };
    }

    /** The collision box containing a point, including tall ones such as fences from the block below. */
    AABB solidAt(double x, double y, double z) {
        BlockPos pos = BlockPos.containing(x, y, z);
        for (BlockPos check : new BlockPos[] {pos, pos.below()}) {
            for (AABB box : Collide.boxes(level(), check, level().getBlockState(check))) {
                AABB placed = box.move(check);
                if (placed.contains(x, y, z)) return placed;
            }
        }
        return null;
    }

    /** The position is the middle of the object, so it can turn about it. */
    @Override
    protected AABB makeBoundingBox() {
        double size = entityData == null ? 0.4 : shape().bound();
        return AABB.ofSize(position(), size, size, size);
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
        // In a hand it is not in the way of pointing at blocks or other things.
        return !isRemoved() && !isHeld();
    }
}
