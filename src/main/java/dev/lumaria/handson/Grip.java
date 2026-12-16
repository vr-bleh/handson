package dev.lumaria.handson;

import dev.lumaria.handson.api.Grabbable;
import io.netty.buffer.ByteBuf;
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
 * What a hand's grip did: closed on something, or opened. When it opens, the velocity is how
 * fast the hand was moving, in blocks per tick, and spin how fast it was twisting, in radians per tick.
 */
public record Grip(boolean offhand, int target, Vector3f velocity, Vector3f spin) implements CustomPacketPayload {
    /** Used as the target when the grip opens. */
    public static final int LET_GO = -1;
    private static final double FASTEST_THROW = 1.5;
    private static final float FASTEST_SPIN = 1.2f;

    public static final Type<Grip> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "grip"));
    public static final StreamCodec<ByteBuf, Grip> CODEC = StreamCodec.composite(
        ByteBufCodecs.BOOL, Grip::offhand, ByteBufCodecs.INT, Grip::target, ByteBufCodecs.VECTOR3F, Grip::velocity,
        ByteBufCodecs.VECTOR3F, Grip::spin, Grip::new);

    public Grip(boolean offhand, int target) {
        this(offhand, target, new Vector3f(), new Vector3f());
    }

    @Override
    public Type<Grip> type() {
        return TYPE;
    }

    static void register(RegisterPayloadHandlersEvent event) {
        // Optional, so a server without the mod can still be joined.
        event.registrar("3").optional().playToServer(TYPE, CODEC, (grip, context) -> {
            if (context.player() instanceof ServerPlayer player) grip.apply(player);
        });
    }

    /** Runs on the server, which checks the request before acting on it. */
    public void apply(ServerPlayer player) {
        if (player.isSpectator() || !player.isAlive()) return;
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (target != LET_GO) {
            Entity entity = player.level().getEntity(target);
            if (entity instanceof Grabbable grabbable && grabbable.canGrab(player, hand)
                && entity.distanceToSqr(player.getEyePosition()) <= 36) {
                grabbable.grab(player, hand);
            }
            return;
        }
        // Anything still on its way to this hand stops coming.
        for (Entity entity : player.level().getEntities(player, new AABB(player.blockPosition()).inflate(8))) {
            if (entity instanceof Grabbable grabbable) grabbable.letGo(player, hand);
        }
        ItemStack held = player.getItemInHand(hand);
        if (!held.is(HandsOn.PLACEABLE)) return;
        Vec3 spot = ModList.get().isLoaded("visor") ? VisorHands.handPosition(player, hand) : null;
        // It appears where it was seen in the hand: out in front, held by the rim.
        Quaternionf turned = ModList.get().isLoaded("visor") ? VisorHands.handRotation(player, hand) : null;
        if (spot != null && turned != null) {
            spot = spot.add(new Vec3(turned.transform(new Vector3f(0, 0, -HandsOn.HELD_AT_RIM))));
        }
        PlacedItem placed = HandsOn.place(player, held.split(1), spot != null ? spot : HandsOn.lookedAt(player).add(0, 0.03, 0));
        Vec3 throwing = new Vec3(velocity);
        if (!Double.isFinite(throwing.lengthSqr()) || !spin.isFinite()) return;
        double speed = throwing.length();
        if (speed > FASTEST_THROW) throwing = throwing.scale(FASTEST_THROW / speed);
        placed.setDeltaMovement(throwing);

        // It leaves the hand turned the way the hand is, keeping the hand's twist. A real throw also
        // tumbles forward; a gentle drop does not.
        turned = turned != null ? turned.rotateY((float) (Math.PI / 2)) : placed.getOrientation();
        Vector3f turning = new Vector3f(spin);
        if (speed > 0.25) {
            Vector3f across = new Vector3f(0, 1, 0).cross(throwing.toVector3f());
            if (across.lengthSquared() > 1.0e-6f) turning.add(across.normalize((float) Math.min(speed, 1.0) * 0.6f));
        }
        if (turning.length() > FASTEST_SPIN) turning.normalize(FASTEST_SPIN);
        placed.setTumble(turned, turning);
        placed.standIfNearlyUpright();
    }
}
