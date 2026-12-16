package dev.lumaria.handson;

import dev.lumaria.handson.api.Grabbable;
import dev.lumaria.handson.api.HeldGrip;
import io.netty.buffer.ByteBuf;
import java.util.Optional;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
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
public record Grip(boolean offhand, int target, Vector3f velocity, Vector3f spin, Optional<Vec3> at, Quaternionf turn)
    implements CustomPacketPayload {
    /** Used as the target when the grip opens. */
    public static final int LET_GO = -1;
    /** Used as the target when this hand takes what the other one is holding. */
    public static final int FROM_OTHER_HAND = -2;
    private static final double FASTEST_THROW = 1.5;
    private static final float FASTEST_SPIN = 1.2f;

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
    }

    private static Grip read(ByteBuf buffer) {
        return new Grip(buffer.readBoolean(), buffer.readInt(), ByteBufCodecs.VECTOR3F.decode(buffer),
            ByteBufCodecs.VECTOR3F.decode(buffer),
            buffer.readBoolean() ? Optional.of(new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble()))
                : Optional.empty(),
            ByteBufCodecs.QUATERNIONF.decode(buffer));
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
        event.registrar("4").optional().playToServer(TYPE, CODEC, (grip, context) -> {
            if (context.player() instanceof ServerPlayer player) grip.apply(player);
        });
    }

    /** Runs on the server, which checks the request before acting on it. */
    public void apply(ServerPlayer player) {
        if (player.isSpectator() || !player.isAlive()) return;
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (target == FROM_OTHER_HAND) {
            passOver(player, hand);
            return;
        }
        if (target != LET_GO) {
            Entity entity = player.level().getEntity(target);
            if (entity instanceof Grabbable grabbable && grabbable.canGrab(player, hand)
                && entity.distanceToSqr(player.getEyePosition()) <= 36) {
                grabbable.grab(player, hand, described());
            }
            return;
        }
        // Anything still on its way to this hand stops coming.
        for (Entity entity : player.level().getEntities(player, new AABB(player.blockPosition()).inflate(8))) {
            if (entity instanceof Grabbable grabbable) grabbable.letGo(player, hand);
        }
        ItemStack held = player.getItemInHand(hand);
        if (!held.is(HandsOn.PLACEABLE)) return;
        HeldGrip grip = held.getOrDefault(HandsOn.GRIP.get(), HeldGrip.byTheRim());

        // Where it appears: where the player saw it, else worked out from the hand here.
        Vec3 spot = null;
        Quaternionf turned = null;
        if (at.isPresent() && turn.isFinite() && at.get().distanceToSqr(player.getEyePosition()) <= 9) {
            spot = at.get();
            turned = new Quaternionf(turn).normalize();
        } else if (ModList.get().isLoaded("visor")) {
            Vec3 tracked = VisorHands.handPosition(player, hand);
            Quaternionf handTurn = VisorHands.handRotation(player, hand);
            if (tracked != null && handTurn != null) {
                spot = tracked.add(new Vec3(handTurn.transform(new Vector3f(grip.offset()))));
                turned = handTurn.mul(grip.turn());
            }
        }
        Vec3 where = spot != null ? spot : HandsOn.lookedAt(player).add(0, 0.03, 0);
        Quaternionf facing = turned;
        HandsOn.place(player, held.split(1), where, placed -> fling(player, placed, facing));
    }

    /** Give a just-released object the angle and motion the hand had. */
    private void fling(ServerPlayer player, PlacedItem placed, Quaternionf turned) {
        placed.justReleasedBy(player);
        Vec3 throwing = new Vec3(velocity);
        if (!Double.isFinite(throwing.lengthSqr()) || !spin.isFinite()) return;
        double speed = throwing.length();
        if (speed > FASTEST_THROW) throwing = throwing.scale(FASTEST_THROW / speed);
        placed.setDeltaMovement(throwing);

        // It keeps the hand's twist. A real throw also tumbles forward; a gentle drop does not.
        Vector3f turning = new Vector3f(spin);
        if (speed > 0.25) {
            Vector3f across = new Vector3f(0, 1, 0).cross(throwing.toVector3f());
            if (across.lengthSquared() > 1.0e-6f) turning.add(across.normalize((float) Math.min(speed, 1.0) * 0.6f));
        }
        if (turning.length() > FASTEST_SPIN) turning.normalize(FASTEST_SPIN);
        placed.setTumble(turned != null ? turned : placed.getOrientation(), turning);
        placed.standIfNearlyUpright();
        // By the time it is seen, the hand has moved on: start it a tick along its way.
        if (speed > 0.25) placed.stepAhead();
    }

    /** The grip the client described, if it is within a hand's reach of the object's middle. */
    private HeldGrip described() {
        return at.filter(offset -> offset.length() < 0.5 && turn.isFinite())
            .map(offset -> new HeldGrip(offset.toVector3f(), new Quaternionf(turn).normalize())).orElse(null);
    }

    private void passOver(ServerPlayer player, InteractionHand taking) {
        InteractionHand other = taking == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack held = player.getItemInHand(other);
        if (!held.is(HandsOn.PLACEABLE) || !player.getItemInHand(taking).isEmpty()) return;
        ItemStack passed = held.copyWithCount(1);
        HeldGrip grip = described();
        if (grip != null) passed.set(HandsOn.GRIP.get(), grip);
        else passed.remove(HandsOn.GRIP.get());
        // Only take it from the first hand once the second really has it.
        if (Hands.give(player, taking, passed)) held.shrink(1);
    }
}
