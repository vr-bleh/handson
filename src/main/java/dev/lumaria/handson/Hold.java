package dev.lumaria.handson;

import dev.lumaria.handson.api.ShipFrames;

import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * A VR hand took hold of a handle or let go ({@code which} 0 main, 1 off), or the hands started or
 * stopped pushing off surfaces ({@code which} 2). The player's own game moves them; the server keeps
 * them from taking fall damage meanwhile, and pulls on the ship whose handle they hold.
 */
public record Hold(int which, boolean holding, Optional<BlockPos> handle, float reach) implements CustomPacketPayload {
    /** A handle held with the use button, by the crosshair: the "hand" is {@code reach} ahead of the eyes. */
    public static final int LOOKING = 3;

    public Hold(int which, boolean holding, Optional<BlockPos> handle) {
        this(which, holding, handle, 0f);
    }

    /** Server to the holder's game: how much of a pull on a handle moves them rather than its ship. */
    public record Heft(float share) implements CustomPacketPayload {
        public static final Type<Heft> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "heft"));
        public static final StreamCodec<ByteBuf, Heft> CODEC = ByteBufCodecs.FLOAT.map(Heft::new, Heft::share);
        /** As last heard, on the client. */
        public static volatile float mine = 1f;

        @Override
        public Type<Heft> type() {
            return TYPE;
        }
    }

    public static final Type<Hold> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "hold"));
    public static final StreamCodec<ByteBuf, Hold> CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, Hold::which, ByteBufCodecs.BOOL, Hold::holding,
        ByteBufCodecs.optional(BlockPos.STREAM_CODEC), Hold::handle, ByteBufCodecs.FLOAT, Hold::reach, Hold::new);

    /** Server: which hands of each player are holding on. */
    private static final Map<UUID, Set<Integer>> HOLDING = new HashMap<>();

    @Override
    public Type<Hold> type() {
        return TYPE;
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToServer(TYPE, CODEC, (hold, context) -> {
            if (context.player() instanceof ServerPlayer player) hold.apply(player);
        });
        event.registrar("1").optional().playToClient(Heft.TYPE, Heft.CODEC, (heft, context) -> Heft.mine = heft.share());
    }

    static void registerEvents() {
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Post event) -> {
            if (event.getEntity() instanceof ServerPlayer player && HOLDING.containsKey(player.getUUID())) {
                player.resetFallDistance();
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> HOLDING.remove(event.getEntity().getUUID()));
    }

    /** Server: tell a player how much of a pull is theirs; skipped for a game that cannot take it. */
    public static void sendHeft(ServerPlayer player, float share) {
        if (player.connection != null && player.connection.hasChannel(Heft.TYPE)) {
            PacketDistributor.sendToPlayer(player, new Heft(share));
        }
    }

    /** Server: take what a player says their hand is doing. */
    public void apply(ServerPlayer player) {
        if (which < 0 || which > LOOKING) return;
        Set<Integer> hands = HOLDING.computeIfAbsent(player.getUUID(), key -> new java.util.HashSet<>());
        if (holding && player.isAlive() && !player.isSpectator()) hands.add(which);
        else hands.remove(which);
        if (hands.isEmpty()) HOLDING.remove(player.getUUID());

        ShipFrames ships = Ships.frames();
        if (ships == null || which == 2) return; // 2 was "pushing", which is gone; an old game may still send it
        InteractionHand hand = which == 1 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        BlockPos pos = holding ? handle.filter(at -> player.level().isLoaded(at)
            && player.level().getBlockState(at).is(Surfaces.HANDLES)).orElse(null) : null;
        float ahead = which == LOOKING ? Math.max(1f, Math.min(reach, 2.5f)) : 0f;
        ships.holdHandle(player, hand, pos, ahead);
    }
}
