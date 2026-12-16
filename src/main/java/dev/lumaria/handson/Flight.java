package dev.lumaria.handson;

import dev.lumaria.handson.api.PhysicsEntity;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Where a thrown or knocked object is, from the player whose game is simulating it. {@code done}
 * hands it back to the server; {@code resting} says it came to a stop.
 */
public record Flight(int target, Vec3 at, Quaternionf turn, Vector3f velocity, Vector3f spin, boolean done,
                     boolean resting) implements CustomPacketPayload {
    public static final Type<Flight> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "flight"));
    public static final StreamCodec<ByteBuf, Flight> CODEC = StreamCodec.of(Flight::write, Flight::read);

    private static void write(ByteBuf buffer, Flight flight) {
        buffer.writeInt(flight.target);
        buffer.writeDouble(flight.at.x);
        buffer.writeDouble(flight.at.y);
        buffer.writeDouble(flight.at.z);
        ByteBufCodecs.QUATERNIONF.encode(buffer, flight.turn);
        ByteBufCodecs.VECTOR3F.encode(buffer, flight.velocity);
        ByteBufCodecs.VECTOR3F.encode(buffer, flight.spin);
        buffer.writeBoolean(flight.done);
        buffer.writeBoolean(flight.resting);
    }

    private static Flight read(ByteBuf buffer) {
        return new Flight(buffer.readInt(), new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble()),
            ByteBufCodecs.QUATERNIONF.decode(buffer), ByteBufCodecs.VECTOR3F.decode(buffer),
            ByteBufCodecs.VECTOR3F.decode(buffer), buffer.readBoolean(), buffer.readBoolean());
    }

    @Override
    public Type<Flight> type() {
        return TYPE;
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToServer(TYPE, CODEC, (flight, context) -> {
            if (context.player() instanceof ServerPlayer player) flight.apply(player);
        });
    }

    /** Runs on the server. The player is trusted with the path, within reason. */
    public void apply(ServerPlayer player) {
        if (player.isSpectator() || !player.isAlive() || !turn.isFinite() || !velocity.isFinite() || !spin.isFinite()) {
            return;
        }
        if (player.level().getEntity(target) instanceof PhysicsEntity thing) thing.follow(player, this);
    }
}
