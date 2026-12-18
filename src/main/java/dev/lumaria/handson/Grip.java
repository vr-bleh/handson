package dev.lumaria.handson;

import dev.lumaria.handson.api.Grabbable;
import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.PhysicsEntity;
import dev.lumaria.handson.api.Throw;
import io.netty.buffer.ByteBuf;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * What a hand's grip did: closed on something, or opened. Both carry what the player's own
 * screen showed, so nothing jumps. Closing: {@code at} and {@code turn} are the grip, seen from
 * the hand, when it was touching. Opening: they are where the held object was in the world, and
 * velocity (blocks per tick) and spin (radians per tick) are how the hand was moving.
 */
public record Grip(boolean offhand, int target, Vector3f velocity, Vector3f spin, Optional<Vec3> at, Quaternionf turn,
                   float size, boolean visorGrip) implements CustomPacketPayload {
    /** Used as the target when the grip opens. */
    public static final int LET_GO = -1;
    /** Used as the target when a hand squeezes an item from the inventory: it becomes a held object. */
    public static final int TAKE_OUT = -3;
    /** Used as the target when the grip opens over the shoulder: put the object away. */
    public static final int PUT_AWAY = -4;
    /** Used as the target when a hand takes the record from a jukebox that shows none; {@code at} is the jukebox. */
    public static final int FROM_JUKEBOX = -5;
    /** Bring the held object into the hand as the real item, to use it. */
    public static final int PUT_IN_HAND = -6;
    /** A free hand over a lectern's book or a decorated pot takes one out. */
    public static final int FROM_TOP = -8;
    /** Open over a slot of the radial hotbar: the object goes into that slot. The slot is this minus the target. */
    public static final int INTO_SLOT = -100;

    public static final Type<Grip> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "grip"));
    public static final StreamCodec<ByteBuf, Grip> CODEC = StreamCodec.of(Grip::write, Grip::read);

    private static void write(ByteBuf buffer, Grip grip) {
        buffer.writeBoolean(grip.offhand);
        buffer.writeInt(grip.target);
        ByteBufCodecs.VECTOR3F.encode(buffer, grip.velocity);
        ByteBufCodecs.VECTOR3F.encode(buffer, grip.spin);
        buffer.writeBoolean(grip.at.isPresent());
        grip.at.ifPresent(at -> {
            buffer.writeDouble(at.x);
            buffer.writeDouble(at.y);
            buffer.writeDouble(at.z);
        });
        ByteBufCodecs.QUATERNIONF.encode(buffer, grip.turn);
        buffer.writeFloat(grip.size);
        buffer.writeBoolean(grip.visorGrip);
    }

    private static Grip read(ByteBuf buffer) {
        return new Grip(buffer.readBoolean(), buffer.readInt(), ByteBufCodecs.VECTOR3F.decode(buffer),
            ByteBufCodecs.VECTOR3F.decode(buffer),
            buffer.readBoolean() ? Optional.of(new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble()))
                : Optional.empty(),
            ByteBufCodecs.QUATERNIONF.decode(buffer), buffer.readFloat(), buffer.readBoolean());
    }

    /** With a scale, held where the hand touched it rather than the way Visor holds it. */
    public Grip(boolean offhand, int target, Vector3f velocity, Vector3f spin, Optional<Vec3> at, Quaternionf turn,
                float size) {
        this(offhand, target, velocity, spin, at, turn, size, false);
    }

    /** Without a scale: the object is the size it would be by default. */
    public Grip(boolean offhand, int target, Vector3f velocity, Vector3f spin, Optional<Vec3> at, Quaternionf turn) {
        this(offhand, target, velocity, spin, at, turn, 0f, false);
    }

    public Grip(boolean offhand, int target) {
        this(offhand, target, new Vector3f(), new Vector3f());
    }

    public Grip(boolean offhand, int target, Vector3f velocity, Vector3f spin) {
        this(offhand, target, velocity, spin, Optional.empty(), new Quaternionf());
    }

    @Override
    public Type<Grip> type() {
        return TYPE;
    }

    static void register(RegisterPayloadHandlersEvent event) {
        // Optional, so a server without the mod can still be joined.
        event.registrar("8").optional().playToServer(TYPE, CODEC, (grip, context) -> {
            if (context.player() instanceof ServerPlayer player) grip.apply(player);
        });
    }

    /** Runs on the server, which checks the request before acting on it. */
    public void apply(ServerPlayer player) {
        if (player.isSpectator() || !player.isAlive()) return;
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (target == TAKE_OUT) {
            takeOut(player, hand);
            return;
        }
        if (target == PUT_AWAY) {
            PhysicsEntity thing = PhysicsEntity.inHand(player, hand);
            if (thing != null) thing.stow(player);
            return;
        }
        if (target == PUT_IN_HAND) {
            PhysicsEntity thing = PhysicsEntity.inHand(player, hand);
            if (thing != null) thing.intoHand(player, hand);
            return;
        }
        if (target <= INTO_SLOT) {
            PhysicsEntity thing = PhysicsEntity.inHand(player, hand);
            if (thing instanceof PlacedItem object) object.stowInto(player, INTO_SLOT - target, hand);
            else if (thing != null) thing.stow(player);
            return;
        }
        if (target == FROM_TOP) {
            Sockets.outOfTop(player, hand, described(), size, visorGrip);
            return;
        }
        if (target == FROM_JUKEBOX) {
            fromJukebox(player, hand);
            return;
        }
        if (target != LET_GO) {
            Entity entity = player.level().getEntity(target);
            if (entity instanceof net.minecraft.world.entity.decoration.ItemFrame frame) {
                Sockets.outOfFrame(player, hand, frame, described(), size, visorGrip);
                return;
            }
            if (entity instanceof Grabbable grabbable && grabbable.canGrab(player, hand)
                && entity.distanceToSqr(player.getEyePosition()) <= 36) {
                // How Visor draws it in the hand is what it is, from now on.
                if (entity instanceof PlacedItem item) {
                    if (size > 0) item.setVisorSize(size);
                    item.setAtVisorGrip(visorGrip);
                }
                grabbable.grab(player, hand, described());
            } else {
                Profile.note("grab refused: " + entity + ", hand " + hand + ", in hand: " + player.getItemInHand(hand)
                    + ", distance " + (entity == null ? -1 : Math.sqrt(entity.distanceToSqr(player.getEyePosition()))));
            }
            return;
        }
        // Anything still on its way to this hand stops coming.
        for (Entity entity : player.level().getEntities(player, new AABB(player.blockPosition()).inflate(8))) {
            if (entity instanceof Grabbable grabbable) grabbable.letGo(player, hand);
        }
        PhysicsEntity thing = PhysicsEntity.inHand(player, hand);
        if (thing != null) {
            thing.release();
            // Put back into a shelf slot, it is gone from here.
            if (thing.isRemoved()) return;
            // Let go of part way into a slot, it stays there.
            if (thing.isFixture()) return;
            Quaternionf facing = thing.getOrientation();
            if (seen(player)) {
                thing.setPos(at.get());
                facing = new Quaternionf(turn).normalize();
            }
            // Let go next to an empty item frame: it goes in.
            if (thing instanceof PlacedItem object && (Sockets.intoFrame(player, object) || Sockets.intoTop(player, object))) return;
            fling(player, thing, facing);
            // Their game showed it leaving the hand and carries on from there.
            if (seen(player)) thing.own(player);
            return;
        }

        // Still an item: drop one out of the hand.
        ItemStack held = player.getItemInHand(hand);
        if (!HandsOn.canBeObject(held)) return;
        HeldGrip grip = HeldGrip.byTheRim(dev.lumaria.handson.api.ObjectShape.of(held));
        Quaternionf handTurn = Hands.rotation(player, hand);
        Vec3 spot = seen(player) ? at.get() : Hands.isVR(player)
            ? Hands.position(player, hand).add(new Vec3(handTurn.transform(new Vector3f(grip.offset()))))
            : HandsOn.lookedAt(player).add(0, 0.03, 0);
        Quaternionf facing = seen(player) ? new Quaternionf(turn).normalize()
            : Hands.isVR(player) ? handTurn.mul(grip.turn()) : null;
        HandsOn.place(player, held.split(1), spot, placed -> {
            fling(player, placed, facing);
            // By the time it is seen, the hand has moved on: start it a tick along its way.
            if (velocity.length() > 0.25) placed.stepAhead();
        });
    }

    /** Whether the client said where it saw the object, somewhere a hand could be. */
    private boolean seen(ServerPlayer player) {
        return at.isPresent() && turn.isFinite() && at.get().distanceToSqr(player.getEyePosition()) <= 9;
    }

    private void fromJukebox(ServerPlayer player, InteractionHand hand) {
        if (at.isEmpty() || at.get().distanceToSqr(player.getEyePosition()) > 16
            || !player.getItemInHand(hand).isEmpty() || PhysicsEntity.inHand(player, hand) != null) {
            return;
        }
        BlockPos pos = BlockPos.containing(at.get());
        if (!(player.level().getBlockEntity(pos) instanceof JukeboxBlockEntity box)
            || !box.getTheItem().has(net.minecraft.core.component.DataComponents.JUKEBOX_PLAYABLE)) {
            return;
        }
        ItemStack record = box.getTheItem().copy();
        box.setTheItem(ItemStack.EMPTY);
        Eject.stopAgain(player.level(), pos);
        HandsOn.place(player, record, Hands.position(player, hand),
            placed -> placed.hold(player, hand, HeldGrip.byTheRim()));
    }

    private void takeOut(ServerPlayer player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (!HandsOn.canBeObject(held) || PhysicsEntity.inHand(player, hand) != null) return;
        // How Visor holds that item, as the player's game worked it out; else by the rim.
        HeldGrip grip = described() != null ? described() : HeldGrip.byTheRim(dev.lumaria.handson.api.ObjectShape.of(held));
        float scale = size;
        boolean visor = visorGrip;
        HandsOn.place(player, held.split(1), Hands.position(player, hand), placed -> {
            if (scale > 0) placed.setVisorSize(scale);
            placed.setAtVisorGrip(visor);
            placed.hold(player, hand, grip);
        });
    }

    /** Give a just-released object the angle and motion the hand had. */
    private void fling(ServerPlayer player, PhysicsEntity placed, Quaternionf turned) {
        placed.justReleasedBy(player, offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        Vec3 hand = new Vec3(velocity);
        if (!Double.isFinite(hand.lengthSqr()) || !spin.isFinite()) return;
        Vec3 throwing = Throw.velocity(hand);
        placed.setDeltaMovement(throwing);
        Vector3f turning = Throw.spin(spin, throwing);
        placed.setTumble(turned != null ? turned : placed.getOrientation(), turning);
        placed.standIfNearlyUpright();
    }

    /** The grip the client described, if it is within a hand's reach of the object's middle. */
    private HeldGrip described() {
        return at.filter(offset -> offset.length() < 0.9 && turn.isFinite())
            .map(offset -> new HeldGrip(offset.toVector3f(), new Quaternionf(turn).normalize())).orElse(null);
    }

}
