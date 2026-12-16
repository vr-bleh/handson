package dev.lumaria.handson;

import dev.lumaria.handson.api.Grabbable;
import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.PhysicsEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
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

/** An item lying in the world. It never despawns and nobody picks it up by walking over it. */
public class PlacedItem extends PhysicsEntity implements Grabbable {
    private static final EntityDataAccessor<ItemStack> ITEM =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<Boolean> SLOTTED =
        SynchedEntityData.defineId(PlacedItem.class, EntityDataSerializers.BOOLEAN);
    private static final int SLIDE_TICKS = 6;
    /** Where the middle sits above the top of the jukebox, so that half of it shows. */
    private static final double STANDS_AT = 0.02;

    /** Server: the jukebox it is in. The jukebox holds the real record; this is what can be seen and grabbed. */
    private BlockPos jukebox;
    private int slideTicks;
    private Vec3 slideFrom = Vec3.ZERO;
    private final Quaternionf turnFrom = new Quaternionf();
    /** Just pulled out: it must get clear of the slot before it can go back in. */
    private boolean mustLeaveSlot;

    /** Closer than this, a grab takes it at once; further away it flies over. */
    private static final double TOUCHING = 0.6;

    public PlacedItem(EntityType<? extends PlacedItem> type, Level level) {
        super(type, level);
    }

    public ItemStack getItem() {
        return entityData.get(ITEM);
    }

    public void setItem(ItemStack stack) {
        entityData.set(ITEM, stack);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(ITEM, ItemStack.EMPTY);
        builder.define(SLOTTED, false);
    }

    @Override
    public void tick() {
        if (!level().isClientSide && getItem().isEmpty()) {
            discard();
            return;
        }
        if (!level().isClientSide && jukebox != null) {
            baseTick();
            stayInSlot();
            return;
        }
        super.tick();
    }

    @Override
    public boolean isFixture() {
        return entityData.get(SLOTTED);
    }

    /** The jukebox whose slot it is at, if that one is empty. */
    private BlockPos slotBelow() {
        BlockPos pos = BlockPos.containing(getX(), getY() - 0.12, getZ());
        BlockState state = level().getBlockState(pos);
        double height = getY() - (pos.getY() + 1);
        boolean over = state.is(Blocks.JUKEBOX) && !state.getValue(JukeboxBlock.HAS_RECORD)
            && Math.abs(getX() - pos.getX() - 0.5) < 0.3 && Math.abs(getZ() - pos.getZ() - 0.5) < 0.3
            && height > -0.1 && height < 0.2;
        return over ? pos : null;
    }

    @Override
    protected boolean tryFixture() {
        BlockPos pos = slotBelow();
        if (pos == null) {
            mustLeaveSlot = false;
            return false;
        }
        if (mustLeaveSlot || !getItem().has(DataComponents.JUKEBOX_PLAYABLE)
            || !(level().getBlockEntity(pos) instanceof JukeboxBlockEntity box) || !box.getTheItem().isEmpty()) {
            return false;
        }
        release();
        disown();
        jukebox = pos;
        slideTicks = 0;
        slideFrom = position();
        turnFrom.set(getOrientation());
        // It keeps the way it was facing, stood upright.
        Vector3f face = getOrientation().transform(new Vector3f(0, 0, 1));
        if (face.x * face.x + face.z * face.z > 0.04f) setYRot((float) -Math.toDegrees(Math.atan2(face.x, face.z)));
        setDeltaMovement(Vec3.ZERO);
        entityData.set(SLOTTED, true);
        box.setTheItem(getItem().copy());
        return true;
    }

    /** Slide down into the slot, and stay for as long as the jukebox still has the record. */
    private void stayInSlot() {
        if (!(level().getBlockEntity(jukebox) instanceof JukeboxBlockEntity box)
            || !ItemStack.isSameItemSameComponents(box.getTheItem(), getItem())) {
            // Taken out some other way, or the jukebox is gone; it has dropped the record itself.
            discard();
            return;
        }
        Vec3 slot = new Vec3(jukebox.getX() + 0.5, jukebox.getY() + 1 + STANDS_AT, jukebox.getZ() + 0.5);
        Quaternionf upright = new Quaternionf().rotationY((float) Math.toRadians(-getYRot()));
        float done = Math.min(1f, ++slideTicks / (float) SLIDE_TICKS);
        setPos(slideFrom.lerp(slot, done));
        setOrientation(new Quaternionf(turnFrom).slerp(upright, done));
    }

    /** Take the record back out of the jukebox. False if it is no longer there. */
    private boolean pullOut() {
        if (jukebox == null) return true;
        if (!(level().getBlockEntity(jukebox) instanceof JukeboxBlockEntity box) || box.getTheItem().isEmpty()) {
            discard();
            return false;
        }
        setItem(box.getTheItem().copy());
        box.setTheItem(ItemStack.EMPTY);
        jukebox = null;
        mustLeaveSlot = true;
        entityData.set(SLOTTED, false);
        wake();
        return true;
    }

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
        if (!pullOut()) return;
        double distance = position().distanceTo(Hands.position(player, hand));
        if (grip != null && (isHeld() || distance <= 1)) hold(player, hand, grip);
        else if (isHeld() || distance <= TOUCHING) hold(player, hand, HeldGrip.byTheRim());
        else pullTo(player, hand);
    }

    @Override
    public void letGo(ServerPlayer player, InteractionHand hand) {
        if (isPulledBy(player, hand)) stopPull();
    }

    @Override
    protected void reachedHand(ServerPlayer player, InteractionHand hand) {
        // If the hand was filled on the way, it just drops.
        if (canGrab(player, hand)) hold(player, hand, HeldGrip.byTheRim());
    }

    @Override
    public void stow(ServerPlayer player) {
        if (player.getInventory().add(getItem().copy())) {
            playSound(SoundEvents.ITEM_PICKUP, 0.5f, 1f);
            discard();
        } else {
            release();
        }
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (isHeld()) return InteractionResult.PASS;
        if (!level().isClientSide) take(player, hand);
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
        if (isRemoved() || player.isSpectator() || !pullOut()) return;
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
        if (jukebox != null) tag.put("Jukebox", NbtUtils.writeBlockPos(jukebox));
        if (!getItem().isEmpty()) tag.put("Item", getItem().save(registryAccess()));
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        setItem(ItemStack.parseOptional(registryAccess(), tag.getCompound("Item")));
        super.readAdditionalSaveData(tag);
        jukebox = NbtUtils.readBlockPos(tag, "Jukebox").orElse(null);
        slideTicks = SLIDE_TICKS;
        if (jukebox != null) {
            slideFrom = position();
            turnFrom.set(getOrientation());
        }
        entityData.set(SLOTTED, jukebox != null);
    }
}
