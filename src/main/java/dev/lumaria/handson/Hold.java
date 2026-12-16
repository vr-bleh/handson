package dev.lumaria.handson;

import io.netty.buffer.ByteBuf;
import java.util.EnumSet;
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
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * A VR hand took hold of the world, a ship or a handle, or let go. The player's own game moves them
 * while they climb; the server only keeps them from taking fall damage, and moves a ship whose
 * handle a braced player holds.
 */
public record Hold(boolean offhand, boolean holding, Optional<BlockPos> handle) implements CustomPacketPayload {
    public static final Type<Hold> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "hold"));
    public static final StreamCodec<ByteBuf, Hold> CODEC = StreamCodec.composite(
        ByteBufCodecs.BOOL, Hold::offhand, ByteBufCodecs.BOOL, Hold::holding,
        ByteBufCodecs.optional(BlockPos.STREAM_CODEC), Hold::handle, Hold::new);

    /** Server: which hands of each player are holding on. */
    private static final Map<UUID, Set<InteractionHand>> HOLDING = new HashMap<>();

    @Override
    public Type<Hold> type() {
        return TYPE;
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToServer(TYPE, CODEC, (hold, context) -> {
            if (context.player() instanceof ServerPlayer player) hold.apply(player);
        });
    }

    static void registerEvents() {
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Post event) -> {
            if (event.getEntity() instanceof ServerPlayer player && HOLDING.containsKey(player.getUUID())) {
                player.resetFallDistance();
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> HOLDING.remove(event.getEntity().getUUID()));
        if (Ships.PRESENT) SableShips.register();
    }

    private void apply(ServerPlayer player) {
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        Set<InteractionHand> hands = HOLDING.computeIfAbsent(player.getUUID(), key -> EnumSet.noneOf(InteractionHand.class));
        if (holding && player.isAlive() && !player.isSpectator()) hands.add(hand);
        else hands.remove(hand);
        if (hands.isEmpty()) HOLDING.remove(player.getUUID());

        if (!Ships.PRESENT) return;
        BlockPos pos = holding ? handle.filter(at -> player.level().isLoaded(at)
            && player.level().getBlockState(at).is(Surfaces.HANDLES)).orElse(null) : null;
        SableShips.holdHandle(player, hand, pos);
    }
}
