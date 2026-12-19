package dev.lumaria.handson;

import dev.lumaria.handson.api.Grabbable;
import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.ObjectShape;
import dev.lumaria.handson.api.PhysicsEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * An item lying in the world. Nobody picks it up by walking over it, and it despawns like a dropped item (5 minutes by default)
 * unless it is marked as decoration.
 */
public class PlacedItem extends PhysicsEntity implements Grabbable {
    private static final EntityDataAccessor<ItemStack> ITEM =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<Boolean> SLOTTED =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.BOOLEAN);
    /** How big Visor draws it in the hand, as the model scale; 0 when it has not been held that way. */
    private static final EntityDataAccessor<Float> VISOR_SIZE =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.FLOAT);
    /** Held exactly where Visor holds the item, so Visor itself can draw the real item in the hand. */
    private static final EntityDataAccessor<Boolean> VISOR_GRIP =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.BOOLEAN);
    /** Which of the six shelf books (their height and bands) this is, for a book; -1 until it has been put in or out of a slot. */
    private static final EntityDataAccessor<Integer> BOOK_TYPE =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.INT);
    /** Marked as decoration: it stays for good, where it is. */
    private static final EntityDataAccessor<Boolean> DECO =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.BOOLEAN);
    /** Frozen where it is: it does not move or fall, and stays for good. */
    private static final EntityDataAccessor<Boolean> FROZEN =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> GUIDED =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.BOOLEAN);
    /** Marks a jukebox whose record was pushed in by hand, so it comes back up by itself. */
    public static final String BY_HAND = "handson_by_hand";
    private static final int RISE_TICKS = 4;
    /** The heading a record went in at, so it comes back the same way round. */
    private static final String HEADING = "handson_yaw";
    private static final int SETTLE_IN_TICKS = 5;
    /** After popping up, pushes are ignored this long, or the same slap drives it straight back in. */
    private static final int POPPED_TICKS = 12;
    /** While guided: the hand's height and the disc's, both above the slot, when they lined up. */
    private static final EntityDataAccessor<Float> HAND_FROM =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DISC_FROM =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.FLOAT);
    private int popped;
    /** Client: how long it has been guided, to leave the server's gentle line-up alone. */
    private int guidedFor;

    /*
     * Server. A record is only ever in one place: in this object while any of it shows, in the jukebox once
     * it is all the way in.
     */
    private BlockPos jukebox;
    /** How high its middle is above the top of that jukebox. */
    private double height;
    private int rising;
    /** The last little way into line, from how the hand had it. */
    private int settling;
    private Vec3 settleFrom = Vec3.ZERO;
    private final Quaternionf settleTurn = new Quaternionf();
    /** While guided: where the hand and the disc were when it lined up. */
    private double handFrom, heightFrom;
    private final Map<UUID, Double> pushers = new HashMap<>();
    /** Just pulled out: it must get clear of the slot before it lines up again. */
    private boolean mustLeaveSlot;

    /** Half the height of the disc, standing. */
    private static double half() {
        return HandsOn.DISC_SIZE * 10 / 32;
    }

    /** Closer than this, a grab takes it at once; further away it flies over. */
    private static final double TOUCHING = 0.6;

    public PlacedItem(EntityType<? extends PlacedItem> type, Level level) {
        super(type, level);
    }

    public ItemStack getItem() {
        return entityData.get(ITEM);
    }

    @Override
    protected ItemStack itemForHand() {
        return getItem();
    }

    @Override
    protected void adoptItem(ItemStack stack) {
        setItem(stack);
    }

    @Override
    public ObjectShape shape() {
        float seen = entityData.get(VISOR_SIZE);
        ObjectShape shape = ObjectShape.of(getItem());
        if (shape.kind() == ObjectShape.Kind.BOOK) return ObjectShape.book(bookType());
        // A book is as big as a book in a shelf, whatever the hand's item would be drawn at.
        return seen > 0 && shape.kind() != ObjectShape.Kind.BOOK ? shape.scaled(seen) : shape;
    }

    /** Which of the six shelf books this is (0 to 5, the slots in order): where it came from, else from its identity. */
    public int bookType() {
        int type = entityData.get(BOOK_TYPE);
        return type >= 0 ? type : Math.floorMod(getUUID().hashCode(), 6);
    }

    public void setBookType(int type) {
        entityData.set(BOOK_TYPE, Math.floorMod(type, 6));
    }

    /** Marked as decoration, so it never despawns. */
    public boolean isDeco() {
        return entityData.get(DECO);
    }

    @Override
    public boolean isFrozen() {
        return entityData.get(FROZEN);
    }

    /** Freeze it where it is (it is then decoration too), or let it fall and move again. */
    public void setFrozen(boolean frozen) {
        entityData.set(FROZEN, frozen);
        if (frozen) {
            setDeltaMovement(Vec3.ZERO);
            entityData.set(DECO, true);
            playSound(SoundEvents.AMETHYST_BLOCK_RESONATE, 0.6f, 1.2f);
        } else {
            wake();
        }
        life = 0;
    }

    /** Taking hold of a frozen one frees it. */
    @Override
    public void hold(ServerPlayer player, InteractionHand hand, HeldGrip grip) {
        entityData.set(FROZEN, false);
        super.hold(player, hand, grip);
    }

    /** Server: mark who keeps it, then as {@link #setDeco}. */
    public void setDecoBy(ServerPlayer player, boolean deco) {
        decoOwner = deco ? player.getUUID() : null;
        setDeco(deco);
    }

    public void setFrozenBy(ServerPlayer player, boolean frozen) {
        if (frozen) decoOwner = player.getUUID();
        setFrozen(frozen);
    }

    public void setDeco(boolean deco) {
        entityData.set(DECO, deco);
        life = 0;
        if (deco) playSound(SoundEvents.AMETHYST_BLOCK_CHIME, 0.6f, 1.4f);
    }

    /** Server: from the loot of a dead player: never decoration. */
    private boolean noDeco;
    /** Server: who marked it as decoration, for the limit. */
    private java.util.UUID decoOwner;

    public void setNoDeco(boolean value) {
        noDeco = value;
    }

    /**
     * Why this player may not keep it as decoration or frozen, or null if they may. Turning it off is always allowed.
     * The limits are there so an important item cannot be made to outlast a death, or a world be filled with things.
     */
    public String decoRefusal(ServerPlayer player) {
        if (noDeco) return "Items dropped when someone dies cannot be kept as decoration.";
        if (getItem().is(HandsOn.NO_DECO)) return "That cannot be kept as decoration here.";
        int mine = 0;
        if (HandsConfig.maxDecoPerPlayer > 0) for (net.minecraft.server.level.ServerLevel level : player.server.getAllLevels()) {
            for (net.minecraft.world.entity.Entity found : level.getAllEntities()) {
                if (found instanceof PlacedItem other && other != this && other.isDeco() && player.getUUID().equals(other.decoOwner)) mine++;
            }
        }
        if (HandsConfig.maxDecoPerPlayer > 0 && mine >= HandsConfig.maxDecoPerPlayer) return "You already keep " + mine + " decorations: take one back first.";
        return null;
    }

    /** Server: ticks since it was last held, for the despawn. */
    private int life;
    /** For tests: its own limit instead of the configured one. */
    private int lifeLimit = -1;

    public void setLifeLimit(int ticks) {
        lifeLimit = ticks;
    }

    /** Server: take it into a player's inventory (the menu's choice). */
    public void pickUp(ServerPlayer player) {
        take(player, InteractionHand.MAIN_HAND);
    }

    /** Server: the chiseled bookshelf this book is resting in, so that its redstone signal can follow. */
    private BlockPos shelvedIn;

    private void trackShelf() {
        BlockPos now = isAsleep() && !isHeld() && !isFixture() && shape().kind() == ObjectShape.Kind.BOOK
            ? Sockets.shelfAround(level(), position()) : null;
        if (java.util.Objects.equals(now, shelvedIn)) return;
        BlockPos before = shelvedIn;
        shelvedIn = now;
        tellShelf(before);
        tellShelf(now);
    }

    private void tellShelf(BlockPos pos) {
        if (pos != null) level().updateNeighbourForOutputSignal(pos, level().getBlockState(pos).getBlock());
    }

    @Override
    public void remove(RemovalReason reason) {
        super.remove(reason);
        if (!level().isClientSide) wakeAbove();
        if (!level().isClientSide && shelvedIn != null) {
            BlockPos was = shelvedIn;
            shelvedIn = null;
            tellShelf(was);
        }
    }

    /** Server: the scale Visor draws this at in the hand, kept as its size from then on. 0 for the default. */
    public void setVisorSize(float size) {
        entityData.set(VISOR_SIZE, Float.isFinite(size) ? Math.max(0f, Math.min(1.5f, size)) : 0f);
    }

    /** Whether it is held the way Visor holds the item (not where the hand happened to touch it). */
    public boolean isAtVisorGrip() {
        return entityData.get(VISOR_GRIP);
    }

    public void setAtVisorGrip(boolean visor) {
        entityData.set(VISOR_GRIP, visor);
    }

    /** Where a pulled one is taken once it arrives: how Visor would have it, if the player said. */
    private HeldGrip pullGrip;

    public void setItem(ItemStack stack) {
        entityData.set(ITEM, stack);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(ITEM, ItemStack.EMPTY);
        builder.define(SLOTTED, false);
        builder.define(GUIDED, false);
        builder.define(VISOR_SIZE, 0f);
        builder.define(VISOR_GRIP, false);
        builder.define(BOOK_TYPE, -1);
        builder.define(DECO, false);
        builder.define(FROZEN, false);
        builder.define(HAND_FROM, 0f);
        builder.define(DISC_FROM, 0f);
    }

    @Override
    public void tick() {
        if (level().isClientSide) guidedFor = entityData.get(GUIDED) ? guidedFor + 1 : 0;
        if (!level().isClientSide && getItem().isEmpty()) {
            discard();
            return;
        }
        if (!level().isClientSide && jukebox != null && entityData.get(SLOTTED)) {
            baseTick();
            sitInSlot();
            return;
        }
        if (!level().isClientSide && isFrozen() && !isHeld()) {
            // Frozen: it stays where it is, whatever bumps it.
            baseTick();
            setDeltaMovement(Vec3.ZERO);
            forgetTouches();
            return;
        }
        super.tick();
        if (!level().isClientSide) {
            trackShelf();
            // Like a dropped item it goes after a while, unless it is decoration, held, or in a slot.
            int limit = lifeLimit >= 0 ? lifeLimit : HandsConfig.despawnTicks;
            if (isHeld() || isDeco() || isFixture() || limit == 0) life = 0;
            else if (++life >= limit) discard();
        }
    }

    @Override
    public boolean isFixture() {
        return entityData.get(SLOTTED);
    }

    @Override
    public boolean isGuided() {
        return entityData.get(GUIDED);
    }

    private static boolean taken(Level level, BlockPos pos, PlacedItem except) {
        return !level.getEntitiesOfClass(PlacedItem.class, new AABB(pos.above()).inflate(0.3),
            other -> other != except && !other.isRemoved() && other.entityData.get(SLOTTED)).isEmpty();
    }

    private void standUpright() {
        setOrientation(new Quaternionf().rotationY((float) Math.toRadians(-getYRot())));
    }

    private void placeInSlot(double above) {
        height = above;
        setPos(jukebox.getX() + 0.5, jukebox.getY() + 1 + above, jukebox.getZ() + 0.5);
        setDeltaMovement(Vec3.ZERO);
        standUpright();
    }

    /** Held over an empty slot it lines up, and goes down only as far as the hand pushes. */
    @Override
    protected void guide(ServerPlayer player) {
        InteractionHand hand = isHeldBy(player, InteractionHand.OFF_HAND)
            ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        // The real controller: the drawn hand stops on top of the jukebox, the push carries on.
        Vec3 real = Hands.tracked(player, hand);
        if (!entityData.get(GUIDED)) {
            Vec3 middle = real.add(new Vec3(Hands.rotation(player, hand)
                .transform(new Vector3f(heldGrip().offset()))));
            BlockPos pos = BlockPos.containing(middle.x, middle.y - half() - 0.05, middle.z);
            double above = middle.y - (pos.getY() + 1);
            boolean over = level().getBlockState(pos).is(Blocks.JUKEBOX)
                && Math.abs(middle.x - pos.getX() - 0.5) < 0.12 && Math.abs(middle.z - pos.getZ() - 0.5) < 0.12
                && above > -0.06 && above < half() + 0.05;
            // The player lines it up: it has to be held upright, on its long edge, or nearly.
            Quaternionf turned = getOrientation();
            boolean lined = Math.abs(turned.transform(new Vector3f(0, 0, 1)).y) < 0.34f
                && Math.abs(turned.transform(new Vector3f(1, 0, 0)).y) < 0.5f;
            if (over && !lined) return;
            if (!over) {
                mustLeaveSlot = false;
                return;
            }
            if (mustLeaveSlot || !getItem().has(DataComponents.JUKEBOX_PLAYABLE)
                || !(level().getBlockEntity(pos) instanceof JukeboxBlockEntity box) || !box.getTheItem().isEmpty()
                || taken(level(), pos, this)) {
                return;
            }
            jukebox = pos;
            handFrom = real.y;
            heightFrom = Math.max(0, Math.min(half() + 0.02, above));
            settling = SETTLE_IN_TICKS;
            entityData.set(HAND_FROM, (float) (real.y - pos.getY() - 1));
            entityData.set(DISC_FROM, (float) heightFrom);
            click(SoundEvents.ITEM_FRAME_ADD_ITEM, 0.6f, 1.6f);
            settleFrom = position();
            settleTurn.set(turned);
            Vector3f face = getOrientation().transform(new Vector3f(0, 0, 1));
            if (face.x * face.x + face.z * face.z > 0.04f) setYRot((float) -Math.toDegrees(Math.atan2(face.x, face.z)));
            entityData.set(GUIDED, true);
        }
        double wanted = heightFrom + real.y - handFrom;
        boolean away = wanted > half() + 0.1
            || Math.hypot(real.x - jukebox.getX() - 0.5, real.z - jukebox.getZ() - 0.5) > 0.5
            || !(level().getBlockEntity(jukebox) instanceof JukeboxBlockEntity box) || !box.getTheItem().isEmpty();
        if (away) {
            entityData.set(GUIDED, false);
            jukebox = null;
            return;
        }
        placeInSlot(Math.max(-half(), Math.min(half() + 0.02, wanted)));
        if (settling > 0) {
            // What little it was off by is taken up gently, not in a jump.
            float done = 1f - --settling / (float) SETTLE_IN_TICKS;
            Quaternionf upright = getOrientation();
            setPos(settleFrom.lerp(position(), done));
            setOrientation(new Quaternionf(settleTurn).slerp(upright, done));
        }
        if (height <= -half() * 0.8) goIn();
    }

    /** Letting go of it part way leaves it standing in the slot. */
    @Override
    public void release() {
        super.release();
        if (entityData.get(GUIDED)) {
            entityData.set(GUIDED, false);
            entityData.set(SLOTTED, true);
            settling = 0;
            placeInSlot(height);
            pushers.clear();
        }
    }

    /** All the way in: the jukebox takes it and plays. */
    private void goIn() {
        if (!(level().getBlockEntity(jukebox) instanceof JukeboxBlockEntity box) || !box.getTheItem().isEmpty()) return;
        box.setTheItem(getItem().copy());
        box.getPersistentData().putBoolean(BY_HAND, true);
        box.getPersistentData().putFloat(HEADING, getYRot());
        box.getPersistentData().putLong(Eject.INSERTED_AT, level().getGameTime());
        click(SoundEvents.WOODEN_BUTTON_CLICK_ON, 1f, 0.8f);
        box.setChanged();
        dropMirror();
        discard();
    }

    /** Standing in the slot, part way out: a hand can push it the rest of the way. */
    private void sitInSlot() {
        if (!(level().getBlockEntity(jukebox) instanceof JukeboxBlockEntity box) || !box.getTheItem().isEmpty()) {
            // The jukebox is gone, or was filled some other way: this one comes loose.
            unslot();
            return;
        }
        if (rising > 0) {
            rising--;
            placeInSlot(-half() * rising / RISE_TICKS);
            return;
        }
        if (popped > 0) popped--;
        double top = jukebox.getY() + 1;
        for (Player near : level().players()) {
            if (!(near instanceof ServerPlayer player) || player.distanceToSqr(position()) > 16) continue;
            for (InteractionHand hand : InteractionHand.values()) {
                if (PhysicsEntity.inHand(player, hand) != null) continue;
                Vec3 real = Hands.tracked(player, hand);
                UUID key = new UUID(player.getUUID().getMostSignificantBits(),
                    player.getUUID().getLeastSignificantBits() + hand.ordinal());
                Double before = pushers.put(key, real.y);
                boolean onIt = Math.hypot(real.x - getX(), real.z - getZ()) < 0.2
                    && real.y < top + height + half() + 0.08 && real.y > top + height - 0.25;
                if (popped == 0 && before != null && onIt && real.y < before) {
                    placeInSlot(Math.max(-half(), height - (before - real.y)));
                    if (height <= -half() * 0.8) {
                        goIn();
                        return;
                    }
                }
            }
        }
    }

    private void unslot() {
        jukebox = null;
        entityData.set(SLOTTED, false);
        entityData.set(GUIDED, false);
        wake();
    }

    /** Take it out of the slot, if it is in one. */
    private void pullOut() {
        if (jukebox == null) return;
        unslot();
        mustLeaveSlot = true;
    }

    /** Bring a jukebox's record back up, half out, to be taken. False if there is none to bring. */
    public static boolean popOut(Level level, BlockPos pos, float yaw) {
        if (level.isClientSide || !(level.getBlockEntity(pos) instanceof JukeboxBlockEntity box)
            || !box.getTheItem().has(net.minecraft.core.component.DataComponents.JUKEBOX_PLAYABLE) || taken(level, pos, null)) {
            return false;
        }
        PlacedItem disc = new PlacedItem(HandsOn.PLACED_ITEM.get(), level);
        disc.setItem(box.getTheItem().copy());
        box.setTheItem(ItemStack.EMPTY);
        box.getPersistentData().remove(BY_HAND);
        Eject.stopAgain(level, pos);
        disc.jukebox = pos.immutable();
        disc.rising = RISE_TICKS;
        disc.setYRot(box.getPersistentData().contains(HEADING) ? box.getPersistentData().getFloat(HEADING) : yaw);
        disc.entityData.set(SLOTTED, true);
        disc.popped = POPPED_TICKS;
        disc.placeInSlot(-half());
        level.addFreshEntity(disc);
        disc.click(SoundEvents.WOODEN_BUTTON_CLICK_OFF, 1f, 1.2f);
        return true;
    }

    private void click(SoundEvent sound, float volume, float pitch) {
        level().playSound(null, getX(), getY(), getZ(), sound, SoundSource.BLOCKS, volume, pitch);
    }

    /** The thrower's own screen: while pushing it in, draw it moving with the hand, not a moment behind. */
    @Override
    public Pose drawnHere(float partialTick) {
        Pose free = super.drawnHere(partialTick);
        if (free != null || !level().isClientSide || !entityData.get(GUIDED) || guidedFor <= SETTLE_IN_TICKS) {
            return free;
        }
        Double hand = handHeight.apply(this);
        if (hand == null) return null;
        // Its middle is never more than half its height from the top of the jukebox, a whole number.
        double top = Math.round(getY());
        double above = entityData.get(DISC_FROM) + hand - top - entityData.get(HAND_FROM);
        above = Math.max(-half(), Math.min(half() + 0.02, above));
        Vec3 at = getPosition(partialTick);
        return new Pose(new Vec3(at.x, top + above, at.z), getOrientation(partialTick));
    }

    /** Set by the client: how high its own player's controller is, if that hand holds this. */
    public static Function<PlacedItem, Double> handHeight = disc -> null;

    @Override
    public boolean canGrab(Player player, InteractionHand hand) {
        if (isRemoved() || player.isSpectator() || !player.getItemInHand(hand).isEmpty()) return false;
        // A free hand may take it from the other one, but not from another player.
        InteractionHand other = hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        return (!isHeld() || isHeldBy(player, other)) && PhysicsEntity.inHand(player, hand) == null;
    }

    @Override
    public void grab(ServerPlayer player, InteractionHand hand) {
        grab(player, hand, null);
    }

    @Override
    public void grab(ServerPlayer player, InteractionHand hand, HeldGrip grip) {
        if (isFixture()) {
            pullOut();
            hold(player, hand, grip != null ? grip : asItIs(player, hand));
            return;
        }
        double distance = position().distanceTo(Hands.position(player, hand));
        if (grip != null && (isHeld() || distance <= 1)) hold(player, hand, grip);
        else if (isHeld() || distance <= TOUCHING) hold(player, hand, HeldGrip.byTheRim(shape()));
        else {
            pullGrip = grip;
            pullTo(player, hand);
        }
    }

    /** A grip that leaves it turned as it is; brought to the hand if the hand is not at it. */
    private HeldGrip asItIs(ServerPlayer player, InteractionHand hand) {
        Quaternionf turn = Hands.rotation(player, hand);
        Vector3f reach = position().subtract(Hands.position(player, hand)).toVector3f();
        if (reach.length() > 0.35f) reach = turn.transform(new Vector3f(0, 0, -shape().rim()));
        return HeldGrip.from(reach, getOrientation(), turn);
    }

    @Override
    public void letGo(ServerPlayer player, InteractionHand hand) {
        if (isPulledBy(player, hand)) stopPull();
    }

    @Override
    protected void reachedHand(ServerPlayer player, InteractionHand hand) {
        // If the hand was filled on the way, it just drops.
        if (canGrab(player, hand)) hold(player, hand, pullGrip != null ? pullGrip : HeldGrip.byTheRim(shape()));
        pullGrip = null;
    }

    @Override
    public boolean intoHand(ServerPlayer player, InteractionHand hand) {
        if (isMirrored() || isFixture() || isGuided() || !isHeldBy(player, hand)) return false;
        if (!Hands.give(player, hand, getItem().copy())) return false;
        discard();
        return true;
    }

    /**
     * Put it away in one particular slot: if that is free it goes in; if it holds something, the two swap, and that comes out
     * into the same hand as an object. A slot that cannot be used puts it away wherever there is room.
     */
    public void stowInto(ServerPlayer player, int slot, InteractionHand hand) {
        var inventory = player.getInventory();
        if (slot < 0 || slot >= 36 || slot == inventory.selected || slot == 0) {
            stow(player);
            return;
        }
        // Out of the hand first (the real item that stayed there), then into the slot.
        dropMirror();
        ItemStack old = inventory.getItem(slot).copy();
        inventory.setItem(slot, getItem().copy());
        playSound(SoundEvents.ITEM_PICKUP, 0.5f, 1f);
        discard();
        if (old.isEmpty()) return;
        if (HandsOn.canBeObject(old)) {
            HeldGrip grip = HeldGrip.byTheRim(dev.lumaria.handson.api.ObjectShape.of(old));
            HandsOn.place(player, old, Hands.position(player, hand), placed -> placed.hold(player, hand, grip));
        } else {
            inventory.placeItemBackInInventory(old);
        }
    }

    public void stowInto(ServerPlayer player, int slot) {
        stowInto(player, slot, InteractionHand.MAIN_HAND);
    }

    @Override
    public void stow(ServerPlayer player) {
        // The real item leaves the hand first: put away while it was still there, a stackable item merged into that very
        // stack, which was then emptied with the hand, and both were lost.
        int hand = mirrorSlotIndex();
        dropMirror();
        ItemStack rest = getItem().copy();
        // Not back into the hand it was just in (that slot is empty now): put away means out of the hand.
        putAwayAvoiding(player.getInventory(), rest, hand);
        if (rest.isEmpty()) {
            playSound(SoundEvents.ITEM_PICKUP, 0.5f, 1f);
            discard();
        } else {
            // No room (for all of it): what did not fit stays an object, let go of where it is.
            setItem(rest);
            release();
        }
    }

    /** Into the main inventory, onto matching stacks first, then into empty slots; never into slot {@code avoid}. */
    private static void putAwayAvoiding(net.minecraft.world.entity.player.Inventory inventory, ItemStack rest, int avoid) {
        for (int i = 0; i < 36 && !rest.isEmpty(); i++) {
            ItemStack there = inventory.getItem(i);
            if (i == avoid || there.isEmpty() || !ItemStack.isSameItemSameComponents(there, rest)) continue;
            int move = Math.min(rest.getCount(), Math.min(there.getMaxStackSize(), inventory.getMaxStackSize(there)) - there.getCount());
            if (move > 0) {
                there.grow(move);
                rest.shrink(move);
            }
        }
        for (int i = 0; i < 36 && !rest.isEmpty(); i++) {
            if (i == avoid || !inventory.getItem(i).isEmpty()) continue;
            inventory.setItem(i, rest.copy());
            rest.setCount(0);
        }
        inventory.setChanged();
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (isHeld() || isFixture() || !player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        // Use with an empty hand: its menu (decoration, or take it).
        if (level().isClientSide) dev.lumaria.handson.Menus.open.accept(this);
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        // Only a player can knock it loose, so explosions and fire leave it alone. In VR the swing of a
        // throw would count as a hit, so there the grip and the use button are the only ways.
        if (!(source.getDirectEntity() instanceof Player player) || isRemoved() || isHeld() || Hands.isVR(player)) return false;
        if (!level().isClientSide) take(player, InteractionHand.MAIN_HAND);
        return true;
    }

    private void take(Player player, InteractionHand hand) {
        if (isRemoved() || player.isSpectator()) return;
        pullOut();
        ItemStack stack = getItem().copy();
        if (!Hands.give(player, hand, stack) && !player.getInventory().add(stack)) return;
        playSound(SoundEvents.ITEM_PICKUP, 0.5f, 1f);
        discard();
    }

    @Override
    public ItemStack getPickResult() {
        return getItem().copy();
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (jukebox != null && entityData.get(SLOTTED)) {
            tag.put("Jukebox", NbtUtils.writeBlockPos(jukebox));
            tag.putDouble("Height", height);
        }
        if (!getItem().isEmpty()) tag.put("Item", getItem().save(registryAccess()));
        if (entityData.get(VISOR_SIZE) > 0) tag.putFloat("VisorSize", entityData.get(VISOR_SIZE));
        tag.putBoolean("Deco", isDeco());
        tag.putBoolean("Frozen", isFrozen());
        tag.putBoolean("NoDeco", noDeco);
        if (decoOwner != null) tag.putUUID("DecoOwner", decoOwner);
        if (entityData.get(BOOK_TYPE) >= 0) tag.putInt("BookType", entityData.get(BOOK_TYPE));
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        setItem(ItemStack.parseOptional(registryAccess(), tag.getCompound("Item")));
        super.readAdditionalSaveData(tag);
        jukebox = NbtUtils.readBlockPos(tag, "Jukebox").orElse(null);
        height = tag.getDouble("Height");
        setVisorSize(tag.getFloat("VisorSize"));
        // One placed before objects could despawn is kept, so nobody loses what they put down.
        entityData.set(DECO, !tag.contains("Deco") || tag.getBoolean("Deco"));
        entityData.set(FROZEN, tag.getBoolean("Frozen"));
        noDeco = tag.getBoolean("NoDeco");
        decoOwner = tag.hasUUID("DecoOwner") ? tag.getUUID("DecoOwner") : null;
        if (tag.contains("BookType")) setBookType(tag.getInt("BookType"));
        entityData.set(SLOTTED, jukebox != null);
    }
}
