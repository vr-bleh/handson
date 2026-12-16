package dev.lumaria.handson;

import dev.lumaria.handson.api.Grabbable;
import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.PhysicsEntity;
import net.minecraft.nbt.CompoundTag;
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
    }

    @Override
    public void tick() {
        if (!level().isClientSide && getItem().isEmpty()) {
            discard();
            return;
        }
        super.tick();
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
        if (isRemoved() || player.isSpectator()) return;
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
        if (!getItem().isEmpty()) tag.put("Item", getItem().save(registryAccess()));
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        setItem(ItemStack.parseOptional(registryAccess(), tag.getCompound("Item")));
        super.readAdditionalSaveData(tag);
    }
}
