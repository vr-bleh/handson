package dev.lumaria.handson;

import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.ObjectShape;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Places that take an object: a thing in the world says "put it here" and "take it from here", and a hand does both by
 * touching. Item frames are the first (any object goes in, any comes out); the jukebox keeps its own slot for now.
 */
public final class Sockets {
    private Sockets() {}

    /** How near a frame an object has to be let go to go in, and how far in front of its face it may be. */
    private static final double NEAR = 0.3, AHEAD = 0.35;

    /** Let go of an object next to an empty frame and it goes in. True if it did (the object is then gone). */
    public static boolean intoFrame(ServerPlayer player, PlacedItem object) {
        ItemStack stack = object.getItem();
        if (stack.isEmpty() || stack.getCount() != 1 || object.isRemoved()) return false;
        Vec3 at = object.position();
        ItemFrame best = null;
        double bestDistance = Double.MAX_VALUE;
        for (ItemFrame frame : object.level().getEntitiesOfClass(ItemFrame.class, new AABB(at, at).inflate(NEAR + 0.3),
                candidate -> candidate.getItem().isEmpty() && !candidate.isRemoved())) {
            Vec3 off = at.subtract(frame.position());
            var facing = frame.getDirection();
            double ahead = off.x * facing.getStepX() + off.y * facing.getStepY() + off.z * facing.getStepZ();
            Vec3 along = off.subtract(facing.getStepX() * ahead, facing.getStepY() * ahead, facing.getStepZ() * ahead);
            if (ahead < -0.15 || ahead > AHEAD || along.length() > NEAR) continue;
            if (off.length() < bestDistance) {
                best = frame;
                bestDistance = off.length();
            }
        }
        if (best == null) return false;
        best.setItem(stack.copy());
        best.playSound(SoundEvents.ITEM_FRAME_ADD_ITEM, 1f, 1f);
        object.discard();
        return true;
    }

    /** A free hand takes what is in a frame as an object. True if it did. */
    public static boolean outOfFrame(ServerPlayer player, InteractionHand hand, ItemFrame frame, HeldGrip grip, float size,
                                     boolean visorGrip) {
        ItemStack stack = frame.getItem();
        if (stack.isEmpty() || !HandsOn.canBeObject(stack) || !player.getItemInHand(hand).isEmpty()
            || dev.lumaria.handson.api.PhysicsEntity.inHand(player, hand) != null
            || frame.distanceToSqr(player.getEyePosition()) > 36) {
            return false;
        }
        HeldGrip taken = grip != null ? grip : HeldGrip.byTheRim(ObjectShape.of(stack));
        ItemStack lifted = stack.copy();
        lifted.setCount(1);
        frame.setItem(ItemStack.EMPTY);
        frame.playSound(SoundEvents.ITEM_FRAME_REMOVE_ITEM, 1f, 1f);
        HandsOn.place(player, lifted, Hands.position(player, hand), placed -> {
            if (size > 0) placed.setVisorSize(size);
            placed.setAtVisorGrip(visorGrip);
            placed.hold(player, hand, taken);
        });
        return true;
    }
}
